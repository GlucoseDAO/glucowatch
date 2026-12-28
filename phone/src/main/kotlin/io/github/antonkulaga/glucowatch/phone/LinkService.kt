package io.github.antonkulaga.glucowatch.phone

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import glucowatch.core.link.PairingKeys
import glucowatch.core.link.PairingSession
import glucowatch.core.link.PairingTiming
import glucowatch.core.link.PhoneLink
import glucowatch.core.link.PhoneLinkHandler
import glucowatch.core.link.PhoneLinkServer
import java.io.IOException
import java.util.Timer
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

/**
 * Pairing is open for three minutes after the user taps "Pair a watch". A watch that pairs in that
 * time is [pending] until the user confirms its code here. [listener] runs on the main thread.
 */
object PairingWindow {
    class Pending(val watchId: ByteArray, val watchName: String, val keys: PairingKeys)

    private val main = Handler(Looper.getMainLooper())
    private val session = PairingSession<Pending>()
    private var timeout: Runnable? = null

    val generation get() = session.generation
    val pending get() = session.pending()
    val isOpen get() = session.isOpen()
    val expired get() = session.expired()

    var listener: (() -> Unit)? = null

    fun open(context: Context) {
        timeout?.let(main::removeCallbacks)
        session.open()
        notifyListener()
        val app = context.applicationContext
        timeout = Runnable {
            notifyListener()
            LinkService.update(app)
        }.also { main.postDelayed(it, PairingTiming.WINDOW_MS + 100) }
    }

    fun close() {
        timeout?.let(main::removeCallbacks)
        session.close()
        notifyListener()
    }

    internal fun isOpen(generation: Long) = session.isOpen(generation)

    internal fun offer(generation: Long, p: Pending) {
        session.offer(generation, p)
        notifyListener()
    }

    internal fun notifyListener() {
        main.post { listener?.invoke() }
    }
}

/**
 * Listens on the RFCOMM service record for the watch and answers one request per connection.
 * Runs as a foreground service while a watch is paired or pairing is open, so Android keeps it.
 */
class LinkService : Service() {
    @Volatile private var running = true
    @Volatile private var server: BluetoothServerSocket? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        val notification = linkNotification(this)
        try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            active = true
            // The glucose takes over this notification; the forecast may take seconds, so not on the main thread.
            if (LockScreenGlucose.enabled(this)) Thread { LockScreenGlucose.update(this, PhoneRepository(this).state()) }.start()
        } catch (e: Exception) {
            // Android 14 and later refuse a connected-device service without the Nearby devices permission.
            Log.w(TAG, "Cannot start the link service", e)
            reportProblem("Could not start watch connection. Allow Nearby devices, then cancel pairing and try again with GlucoPhone open.")
            stopSelf()
            return
        }
        DexcomNotificationService.rebind(this)
        thread(name = "phone-link-server", isDaemon = true) { listen() }
        debugTcpPort()?.let { port -> thread(name = "phone-link-tcp", isDaemon = true) { listenTcp(port) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        running = false
        active = false
        // The foreground notification goes with the service; the glucose comes back as its own notification.
        if (LockScreenGlucose.enabled(this)) Thread { LockScreenGlucose.update(this, PhoneRepository(this).state()) }.start()
        runCatching { server?.close() }
        super.onDestroy()
    }

    /** Accepts connections until the service stops; waits and listens again when Bluetooth is off. */
    /**
     * Debug builds only: the same link on a TCP port, for two emulators whose Bluetooth will not bond (a Wear OS 6
     * image under emulator 37.3, 2026-12-12). `files/link-tcp-port` holds the port; only `adb shell run-as` writes it.
     */
    private fun debugTcpPort(): Int? = if (!BuildConfig.DEBUG) null
        else filesDir.resolve("link-tcp-port").takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()

    private fun listenTcp(port: Int) {
        runCatching {
            java.net.ServerSocket(port).use { server ->
                while (running) {
                    val client = server.accept()
                    val awake = awake()
                    thread(name = "phone-link-tcp-client", isDaemon = true) {
                        try {
                            client.use {
                                it.soTimeout = TIMEOUT_MS.toInt()
                                PhoneLinkServer.serve(it.getInputStream(), it.getOutputStream(), Link(this, "Emulator watch"))
                                runCatching { while (it.getInputStream().read() >= 0) Unit }
                            }
                        } finally { runCatching { awake?.release() } }
                    }
                }
            }
        }.onFailure { Log.w(TAG, "The debug TCP link stopped", it) }
    }

    private fun listen() {
        while (running) {
            try {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null) {
                    reportProblem("This phone has no Bluetooth adapter.")
                    stopSelf()
                    return
                }
                if (!adapter.isEnabled) {
                    reportProblem("Bluetooth is off on this phone. Turn it on; pairing will continue automatically.")
                    Thread.sleep(RETRY_MS)
                    continue
                }
                val socket = adapter.listenUsingRfcommWithServiceRecord(PhoneLink.SERVICE_NAME, PhoneLink.SERVICE_UUID)
                server = socket
                reportProblem(null)
                while (running) {
                    val client = socket.accept()
                    // Held from here, before the thread starts, until the answer is written or the watchdog ends it.
                    val awake = awake()
                    thread(name = "phone-link-client", isDaemon = true) { answer(client, awake) }
                }
            } catch (e: IOException) {
                if (running) {
                    Log.d(TAG, "Listening stopped: ${e.message}; retrying")
                    reportProblem("Bluetooth connection is not ready. Retrying automatically…")
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "No Bluetooth permission", e)
                reportProblem("Allow Nearby devices for GlucoPhone in the phone's app permissions.")
                stopSelf()
                return
            } finally {
                runCatching { server?.close() }
            }
            if (running) Thread.sleep(RETRY_MS)
        }
    }

    /**
     * Keeps the CPU on while one watch is answered, at most [TIMEOUT_MS]. Without it a phone in doze took a watch's
     * request, then slept before answering: in Livia's refresh logs of 24 Dec 2026 the phone began a median 48 s after
     * the watch asked, past the watch's 45 s, in 140 of the watch's 158 "did not answer" failures. The phone answered
     * each of them, into a connection the watch had already closed.
     */
    private fun awake(): PowerManager.WakeLock? = runCatching {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GlucoPhone:watch-request")
            .apply { setReferenceCounted(false); acquire(TIMEOUT_MS) }
    }.onFailure { Log.w(TAG, "No wake lock for the watch's request", it) }.getOrNull()

    private fun answer(socket: BluetoothSocket, awake: PowerManager.WakeLock?) = try { answer(socket) } finally { runCatching { awake?.release() } }

    private fun answer(socket: BluetoothSocket) {
        val name = try { socket.remoteDevice.name } catch (_: SecurityException) { null } ?: "Watch"
        // No socket timeouts on RFCOMM: closing the socket ends a watch that stops talking.
        val watchdog = Timer("phone-link-watchdog", true).apply { schedule(TIMEOUT_MS) { runCatching { socket.close() } } }
        try {
            PhoneLinkServer.serve(socket.inputStream, socket.outputStream, Link(this, name))
            // Closing right after the write can drop an answer still queued in the Bluetooth
            // stack, and the watch then reads end of stream. The watch closes once it has read
            // the answer, so wait for that; the watchdog still ends a watch that stays silent.
            val input = socket.inputStream
            while (input.read() >= 0) Unit
        } catch (e: IOException) {
            Log.d(TAG, "Connection from $name ended: ${e.message}")
        } finally {
            watchdog.cancel()
            runCatching { socket.close() }
        }
    }

    private class Link(context: Context, private val watchName: String) : PhoneLinkHandler {
        private val connectedAt = android.os.SystemClock.elapsedRealtime()
        private val pairingGeneration = PairingWindow.generation
        private val repository = PhoneRepository(context)
        private val watches = PairedWatches(context)
        private val settings = PhoneSettingsStore(context)
        private val adapterName = try {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.name
        } catch (_: SecurityException) { null }

        override val phoneId get() = watches.phoneId
        override val phoneName get() = adapterName ?: Build.MODEL

        override fun pairingOpen() = PairingWindow.isOpen(pairingGeneration)

        override fun offerPairing(watchId: ByteArray, keys: PairingKeys) =
            PairingWindow.offer(pairingGeneration, PairingWindow.Pending(watchId, watchName, keys))

        /** The watch whose key opened this request; set before the request is decrypted. */
        private var asking: String? = null

        override fun keyFor(watchId: ByteArray) = watches.keyFor(watchId).also { if (it != null) asking = watchId.toHex() }

        override fun snapshot(horizonMinutes: Int) = repository.snapshot(horizonMinutes, connectedAt, earlier = true)

        // Runs only once the request opened with that watch's key and its answer was written, so neither a
        // stranger nor a watch that hung up before the answer turns the Watch light green.
        override fun synced() { asking?.let(watches::synced) }

        override fun account() = settings.load().toLink()

        override fun handOverCareLink() = repository.handOverCareLink()

        // The full build's extras offer files (the watch packages of a newer release); the free build has none.
        private val appContext = context.applicationContext

        override fun files(watchId: ByteArray, installed: Map<String, Long>): List<glucowatch.core.link.LinkFile> {
            // A full watch app before 0.1.35 says what it runs only here, as version codes. Kept unless the same
            // codes are already there (a newer watch also sends them with their names, in its own request).
            val id = watchId.toHex()
            if (watches.versions(id)?.installed?.mapValues { it.value.code } != installed) {
                watches.reported(id, installed.mapValues { glucowatch.core.update.WatchVersions.Installed(it.value) })
                PairingWindow.notifyListener()
            }
            return io.github.antonkulaga.glucowatch.extras.PhoneExtras.all.flatMap { extra ->
                runCatching { extra.linkFiles(appContext, installed) }
                    .onFailure { Log.w(TAG, "${extra.label} could not list its files for the watch", it) }.getOrDefault(emptyList())
            }
        }

        // Reached only once the request opened with that watch's key. Never passed to the extras: a report asks for nothing.
        override fun versions(watchId: ByteArray, installed: Map<String, glucowatch.core.update.WatchVersions.Installed>) {
            watches.reported(watchId.toHex(), installed)
            PairingWindow.notifyListener()
        }

        /**
         * The night's beat intervals the watch recorded (D43), kept as `beat_interval` body rows of the source "watch",
         * where the morning card reads them. One member per watch and batch, so a batch sent again (its answer lost)
         * is kept once; the input is the batch's own content, not the time it came.
         */
        override fun sensor(watchId: ByteArray, batch: glucowatch.core.link.SensorBatch) {
            if (batch.kind != glucowatch.core.link.SensorBatch.KIND_BEATS) throw glucowatch.core.link.LinkException("This phone app does not keep ${batch.kind} yet. Update it.")
            val now = System.currentTimeMillis()
            val rows = batch.beats.map { glucowatch.core.store.TrackRow(it.tMs, now, it.ibiMs.toDouble()) }
            val input = glucowatch.core.Workout.digest((batch.kind + (if (batch.measured) ":measured:" else ":estimated:") +
                batch.beats.joinToString(";") { "${it.tMs},${it.ibiMs}" }).toByteArray(Charsets.UTF_8))
            PhoneTracks(appContext).keepBodyRows(WATCH_SOURCE, "beats-${watchId.toHex().take(16)}-${batch.id}", input,
                listOf(glucowatch.core.store.ImportedTrack("beat_interval", rows)))
            Log.i(TAG, "Kept ${batch.beats.size} beats from ${watchName}, batch ${batch.id}")
        }

        /** Lines of the watch's refresh log, kept for Troubleshooting's Share logs ([PhoneFetchLog]). */
        override fun log(watchId: ByteArray, lines: List<String>) {
            PhoneFetchLog.keepWatchLines(appContext, lines)
            appContext.getSharedPreferences("fetch_log", Context.MODE_PRIVATE).edit().putLong("watch_at", System.currentTimeMillis()).putString("watch_name", watchName).apply()
            Log.i(TAG, "Kept ${lines.size} refresh-log lines from ${watchName}")
        }

        override fun fileChunk(name: String, versionCode: Long, offset: Long, length: Int): ByteArray =
            io.github.antonkulaga.glucowatch.extras.PhoneExtras.all.firstNotNullOfOrNull { it.linkFileChunk(appContext, name, versionCode, offset, length) }
                ?: throw glucowatch.core.link.LinkException("This phone does not offer $name $versionCode")
    }

    companion object {
        private const val TAG = "GlucoLink"
        /** The store's source of what a paired watch recorded itself (D43). */
        const val WATCH_SOURCE = "watch"
        private const val CHANNEL = "link"
        const val NOTIFICATION_ID = 1
        /** True while the service holds its foreground notification, which then carries the lock-screen glucose. */
        @Volatile var active = false
            private set

        /** The link's own notification, hidden from the lock screen (minimum importance). */
        fun linkNotification(context: Context): Notification {
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_link), NotificationManager.IMPORTANCE_MIN))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Sharing glucose with your watch")
                .setContentText("Over Bluetooth, only with watches you paired")
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        }
        private const val RETRY_MS = 2_000L
        private const val TIMEOUT_MS = 60_000L
        @Volatile var problem: String? = null
            private set

        private fun reportProblem(message: String?) {
            problem = message
            PairingWindow.notifyListener()
        }

        fun hasPermission(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        /** Starts the service if the watch could need it; stops it when no watch is paired and pairing is closed. */
        fun update(context: Context) {
            val intent = Intent(context, LinkService::class.java)
            val needed = PairedWatches(context).all().isNotEmpty() || PairingWindow.isOpen || PairingWindow.pending != null
            if (!needed || !hasPermission(context)) {
                context.stopService(intent)
                return
            }
            // Android can refuse a foreground service started from the background; the next app start retries.
            runCatching { context.startForegroundService(intent) }.onFailure {
                Log.w(TAG, "Cannot start the link service", it)
                reportProblem("Open GlucoPhone, cancel pairing and tap Pair a watch again to start the Bluetooth connection.")
            }
        }
    }
}
