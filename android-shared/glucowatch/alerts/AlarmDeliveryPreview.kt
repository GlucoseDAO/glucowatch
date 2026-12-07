package glucowatch.alerts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** Explicit, foreground-only preview. Its independent handler owns every pending callback. */
class AlarmDeliveryPreview(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    @Suppress("DEPRECATION")
    private val vibrator = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else context.getSystemService(Vibrator::class.java)
    val hasVibrator get() = vibrator?.hasVibrator() == true
    val hasStrengthControl get() = hasVibrator && vibrator?.hasAmplitudeControl() == true
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var until = 0L
    val isActive get() = until > SystemClock.uptimeMillis()
    private var vibrating = false

    fun start(s: AlarmDeliverySettings, status: (String) -> Unit) = play(s, 5) {status(it.replace("alert","preview").replace("Alert","Preview").replace("Playback","Preview"))}
    fun deliver(s: AlarmDeliverySettings, status: (String) -> Unit) = play(s, s.durationSeconds, status)
    private fun play(s:AlarmDeliverySettings, seconds:Int, status:(String)->Unit) {
        stop()
        if (!s.sound && (!s.vibration || !hasVibrator)) { status("Enable sound or an available vibration motor to preview."); return }
        val duration=seconds.coerceIn(5,120)
        until = SystemClock.uptimeMillis() + duration * 1000L
        status("Starting a $duration-second alert…")
        handler.postDelayed({ stop(); status("Playback finished.") }, duration*1000L)
        if (s.vibration && hasVibrator) {
            val timings = s.pattern.timings
            val amplitude = if (hasStrengthControl) s.strength.amplitude else VibrationEffect.DEFAULT_AMPLITUDE
            val effect = VibrationEffect.createWaveform(timings, IntArray(timings.size) { if (it % 2 == 0) 0 else amplitude }, -1)
            every(s.vibrateEverySeconds) {
                vibrating = true
                if (Build.VERSION.SDK_INT >= 33) vibrator?.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build())
                else { @Suppress("DEPRECATION") vibrator?.vibrate(effect, attributes) }
            }
        }
        if (!s.sound) { status("Vibration · stops after $duration seconds."); return }
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            status("Device alarm volume is muted. ${if (s.vibration && hasVibrator) "Vibration preview is running." else "Raise it in device Settings to hear a preview."}")
            return
        }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener { if (it < 0) { stop(); status("Preview stopped by another sound.") } }.build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            stop(); status("Sound is unavailable right now. Try the preview again."); return
        }
        focus = request
        val active = MediaPlayer()
        player = active
        try {
            active.setAudioAttributes(attributes)
            when (s.tone) {
                AlarmSound.SYSTEM -> active.setDataSource(context, s.systemUri?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                AlarmSound.CUSTOM -> active.setDataSource(context, Uri.parse(requireNotNull(s.customUri)))
                else -> active.setDataSource(wave(s.tone).absolutePath)
            }
            val tune = s.tone == AlarmSound.SYSTEM || s.tone == AlarmSound.CUSTOM
            active.isLooping = tune && s.loopTune
            val volume = s.volume / 100f
            active.setVolume(volume * if (s.fadeSeconds > 0) .2f else 1f, volume * if (s.fadeSeconds > 0) .2f else 1f)
            active.setOnPreparedListener {
                if (player !== active || SystemClock.uptimeMillis() >= until) return@setOnPreparedListener
                if (tune) active.start() else every(s.beepEverySeconds) { active.seekTo(0); active.start() }
                if (s.fadeSeconds > 0) {
                    val started = SystemClock.uptimeMillis()
                    val ramp = object : Runnable {
                        override fun run() {
                            if (player !== active) return
                            val gain = volume * (.2f + .8f * ((SystemClock.uptimeMillis() - started) / (s.fadeSeconds * 1000f)).coerceIn(0f, 1f))
                            active.setVolume(gain, gain)
                            if (SystemClock.uptimeMillis() < until) handler.postDelayed(this, 100)
                        }
                    }
                    handler.post(ramp)
                }
                status("Alert playing · stops after $duration seconds.")
            }
            active.setOnErrorListener { _, _, _ -> stop(); status("Could not play this sound. Choose the tone or audio file again."); true }
            active.prepareAsync()
        } catch (_: Exception) { stop(); status("Could not open this sound. Choose the tone or audio file again.") }
    }

    private fun every(seconds: Int, action: () -> Unit) {
        val tick = object : Runnable {
            override fun run() {
                if (SystemClock.uptimeMillis() >= until) return
                action()
                if (seconds > 0 && SystemClock.uptimeMillis() + seconds * 1000L < until) handler.postDelayed(this, seconds * 1000L)
            }
        }
        tick.run()
    }

    fun stop() {
        until = 0
        handler.removeCallbacksAndMessages(null)
        player?.let { runCatching { it.release() } }; player = null
        if (vibrating) vibrator?.cancel()
        vibrating = false
        focus?.let(audio::abandonAudioFocusRequest); focus = null
    }

    /** Source-generated PCM: no sound asset, SDK or downloaded binary is shipped. */
    internal fun wave(style: AlarmSound): File {
        val file = context.cacheDir.resolve("alarm-preview-${style.name.lowercase()}.wav")
        if (file.isFile) return file
        val rate = 16000
        val duration = when (style) { AlarmSound.DOUBLE_BEEP -> .52; AlarmSound.CHIME -> .85; else -> .20 }
        val count = (duration * rate).toInt()
        val buffer = ByteBuffer.allocate(44 + count * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + count * 2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1.toShort()).putShort(1.toShort()).putInt(rate).putInt(rate * 2)
            .putShort(2.toShort()).putShort(16.toShort()).put("data".toByteArray()).putInt(count * 2)
        repeat(count) { i ->
            val time = i.toDouble() / rate
            val phase = if (style == AlarmSound.DOUBLE_BEEP && time >= .30) time - .30 else time
            val on = style != AlarmSound.DOUBLE_BEEP || time < .20 || time >= .30
            val frequency = if (style == AlarmSound.CHIME) 660.0 else 880.0
            val envelope = if (style == AlarmSound.CHIME) (1 - time / duration) else minOf(1.0, phase / .01, (.20 - phase) / .01).coerceAtLeast(0.0)
            val sample = if (on) sin(2 * PI * frequency * time) * envelope * 14000 else 0.0
            buffer.putShort(sample.toInt().toShort())
        }
        file.writeBytes(buffer.array())
        return file
    }
}
