package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.net.Uri
import glucowatch.core.HuggingFaceModel
import glucowatch.core.GlucosePredictor
import glucowatch.core.GlucoseDaoContract
import glucowatch.core.DebugDefaults
import glucowatch.core.ChoiceClock
import glucowatch.core.LargeImportGate
import glucowatch.core.ModelProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URL
import io.github.antonkulaga.glucowatch.phone.HuggingFaceDownload.read
import io.github.antonkulaga.glucowatch.phone.HuggingFaceDownload.download
import io.github.antonkulaga.glucowatch.phone.HuggingFaceDownload.copyBounded

/**
 * Where a model import stands, for whichever screen is open: an import started on the Model tab, and the
 * default model's own download in the background. [current] is null when nothing is being imported.
 */
internal object ModelImportProgress {
    @Volatile var current: ModelProgress? = null
        private set
    @Volatile var listener: ((ModelProgress?) -> Unit)? = null

    /** Whose report [current] is, when the reporter said: so one import never takes back another's. */
    @Volatile private var owner: Any? = null

    fun report(progress: ModelProgress?, by: Any? = null) {
        owner = by.takeIf { progress != null }
        current = progress
        listener?.invoke(progress)
    }

    /** Ends the progress [by] reported, if it is still the one shown; another import's is left alone. */
    fun release(by: Any) {
        if (owner == by) report(null)
    }
}

/** Private user imports, validated locally before replacing the selected model. */
class PhoneModelStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("model", Context.MODE_PRIVATE)
    private val folder get() = app.filesDir.resolve("forecast-model")
    private val file get() = folder.resolve("model.onnx").takeIf(File::isFile) ?: app.filesDir.resolve("glucose-predictor.onnx")
    data class Listing(val model: HuggingFaceModel, val files: List<String>)
    val origin: String? get() = prefs.getString("origin", null)?.takeIf { available }
    val available: Boolean get() = file.isFile
    val defaultProblem: String? get() = prefs.getString("defaultProblem", null)
    val loading: Boolean get() = loadingVersion != null
    val loadProblem: String? get() = lastLoadProblem
    fun contentRevision():String?=synchronized(PhoneModelStore::class.java){
        if(!available)return@synchronized null
        val stamp=version()
        revisionCache?.takeIf {it.first==stamp}?.let {return@synchronized it.second}
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        listOf(file,folder.resolve("history.onnx"),folder.resolve("onnx_meta.json"),folder.resolve("scalers.json")).filter {it.isFile}.forEach {part->
            digest.update(part.name.toByteArray(Charsets.UTF_8));part.inputStream().use {stream->val buffer=ByteArray(65536);while(true){val n=stream.read(buffer);if(n<0)break;digest.update(buffer,0,n)}}
        }
        val revision="sha256:"+digest.digest().joinToString(""){"%02x".format(it)}
        revisionCache=stamp to revision;revision
    }
    /** The SHA-256 of the imported model's graph file alone, in lowercase hex: what a trial's `x-models` names it by. */
    fun modelFileSha256(): String? = synchronized(PhoneModelStore::class.java) {
        if (!available) return@synchronized null
        val stamp = version()
        fileHashCache?.takeIf { it.first == stamp }?.let { return@synchronized it.second }
        HuggingFaceDownload.sha256(file).lowercase().also { fileHashCache = stamp to it }
    }
    private fun version() = listOf(file, folder.resolve("history.onnx"), folder.resolve("onnx_meta.json"), folder.resolve("scalers.json"))
        .joinToString { "${it.absolutePath}:${it.lastModified()}:${it.length()}" }

    fun predictor(): GlucosePredictor? = synchronized(PhoneModelStore::class.java) {
        if (!available) return null
        val version = version()
        cached?.takeIf { it.first == version }?.let { return it.second }
        if (loadingVersion != version && failedVersion != version) {
            loadingVersion = version
            val graph = file
            defaultScope.launch {
                val loaded = runCatching { PhoneModelRuntime.load(graph, folder.resolve("onnx_meta.json"), folder.resolve("scalers.json")) }.getOrNull()
                synchronized(PhoneModelStore::class.java) {
                    if (available && version() == version) {
                        if (loaded != null) {
                            (cached?.second as? AutoCloseable)?.close()
                            cached = version to loaded
                            failedVersion = null; lastLoadProblem = null
                        } else {
                            failedVersion = version
                            lastLoadProblem = "Could not load the imported model. Reimport it on the Model tab."
                        }
                    } else (loaded as? AutoCloseable)?.close()
                    if (loadingVersion == version) loadingVersion = null
                }
            }
        }
        null
    }

    /**
     * Asked before a model above [PhoneModelRuntime.ASK_ABOVE_BYTES] is copied in, with its size in bytes and
     * whether that is its stated size (false: only the bytes read so far, the total is not known); false
     * leaves everything as it was. The screen sets it; with none set a large model is imported unasked.
     */
    @Volatile var confirmLarge: ((Long, Boolean) -> Boolean)? = null

    private fun largeGate(ask: Boolean = true) = LargeImportGate(PhoneModelRuntime.ASK_ABOVE_BYTES, confirmLarge.takeIf { ask })

    /** The size a document says it has, or -1. */
    private fun sizeOf(uri: Uri): Long = runCatching {
        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
    }.getOrDefault(-1L)

    suspend fun importFile(uri: Uri): String = withContext(Dispatchers.IO) {
        val size = sizeOf(uri)
        val gate = largeGate()
        val stream = app.contentResolver.openInputStream(uri) ?: error("Could not open model file")
        try {
            stream.use { input -> install(uri.lastPathSegment?.substringAfterLast('/') ?: "local .onnx file") { temp ->
                copyBounded(input, temp.resolve("model.onnx"), "the file", size.takeIf { it > 0 }, gate = gate, report = ModelImportProgress::report)
            } }
        } finally { ModelImportProgress.report(null) }
    }

    suspend fun listHuggingFace(input: String, token: String = ""): Listing = withContext(Dispatchers.IO) {
        val model = HuggingFaceModel.parse(input)
        model.file?.let { return@withContext Listing(model, listOf(it)) }
        val body = read(URL(model.listingUrl), token).toString(Charsets.UTF_8)
        val listed = model.filesInDirectory(HuggingFaceModel.parseFileList(body))
        // A stream is one import: decode plus its adjacent history graph, never two models.
        val files = listed.filterNot { it.substringAfterLast('/') == "history.onnx" && it.substringBeforeLast('/', "").let { dir ->
            (if (dir.isEmpty()) "decode.onnx" else "$dir/decode.onnx") in listed } }
        require(files.isNotEmpty()) { "${model.label} has no .onnx file. Check its files at ${model.pageUrl}" }
        Listing(model, files)
    }

    suspend fun searchHuggingFace(query: String, token: String = ""): List<HuggingFaceModel> = withContext(Dispatchers.IO) {
        HuggingFaceModel.parseSearchResults(read(URL(HuggingFaceModel.searchUrl(query)), token).toString(Charsets.UTF_8))
    }

    suspend fun listOrganization(owner: String, token: String = ""): List<HuggingFaceModel> = withContext(Dispatchers.IO) {
        HuggingFaceModel.parseOrganization(read(URL(HuggingFaceModel.organizationUrl(owner)), token).toString(Charsets.UTF_8))
    }

    /** [ask] false for the app's own default model, which is installed without a question whatever its size. */
    suspend fun importHuggingFace(model: HuggingFaceModel, file: String, token: String = "",
        ask: Boolean = true, eligible: (() -> Boolean)? = null): String = withContext(Dispatchers.IO) {
        val gate = largeGate(ask)
        try {
        ModelImportProgress.report(ModelProgress(ModelProgress.Stage.LISTING))
        // Pin model and preprocessing files to one commit, even if main moves during the download.
        val info = read(URL(model.listingUrl), token).toString(Charsets.UTF_8)
        val revision = HuggingFaceDownload.commit(info)
        val pinned = model.copy(revision = revision)
        val artifacts = HuggingFaceModel.parseFileList(info)
        val directory = file.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        fun sidecar(name: String): ByteArray? = if (PhoneModelRuntime.supportsBundles && directory + name in artifacts)
            read(URL(pinned.artifactUrl(directory + name)), token, 1024L * 1024) else null
        val metadata = sidecar("onnx_meta.json")
        val scalers = sidecar("scalers.json")
        val contract = metadata?.let { GlucoseDaoContract.parse(it.toString(Charsets.UTF_8), scalers?.toString(Charsets.UTF_8)) }
        if (contract?.stream != null) {
            require(file == directory + "decode.onnx" || file == directory + "history.onnx") { "Choose the streamed decode graph" }
            require(directory + "history.onnx" in artifacts && directory + "decode.onnx" in artifacts) { "The streamed model needs both graphs" }
        }
        val graph = if (contract?.stream != null) directory + "decode.onnx" else file
        install("${model.repo} · $graph · ${revision.take(8)}", eligible) { temp ->
            metadata?.let { temp.resolve("onnx_meta.json").writeBytes(it) }
            scalers?.let { temp.resolve("scalers.json").writeBytes(it) }
            HuggingFaceDownload.model(URL(pinned.downloadUrl(graph)), token) { stream, length ->
                copyBounded(stream, temp.resolve("model.onnx"), graph.substringAfterLast('/'), length, gate = gate, more = contract?.stream != null, report = ModelImportProgress::report)
            }
            if (contract?.stream != null) HuggingFaceDownload.model(URL(pinned.downloadUrl(directory + "history.onnx")), token) { stream, length ->
                copyBounded(stream, temp.resolve("history.onnx"), "history.onnx", length, gate = gate, report = ModelImportProgress::report)
            }
        }
        } finally { ModelImportProgress.report(null) }
    }

    /** A supplied organization key enables the default once; explicit choices always win.
     * Failed access/downloads retain the working predictor and are retried at most hourly. */
    fun prepareDefault() = synchronized(PhoneModelStore::class.java) {
        // Graph resolution must never delay glucose refreshes, warnings or a watch sync.
        if (defaultJob?.isActive != true) defaultJob = defaultScope.launch { ensureDefault() }
    }

    suspend fun ensureDefault(): Boolean = defaultLock.withLock {
        fun eligible(): Boolean = PhoneSettingsStore(app).load().let { settings ->
            settings.automaticModel && settings.huggingFaceToken.isNotBlank() && !available &&
                settings.modelAddress.let { it.isBlank() || it == HuggingFaceModel.DEFAULT_GLUCOSE_DAO }
        }
        if (!eligible()) return@withLock false
        val settings = PhoneSettingsStore(app).load()
        val now = System.currentTimeMillis()
        val fingerprint = DebugDefaults.fingerprint(settings.huggingFaceToken)
        if (prefs.getString("defaultKey", null) == fingerprint && now - prefs.getLong("defaultAttempt", 0) < 3_600_000) return@withLock false
        prefs.edit().putString("defaultKey", fingerprint).putLong("defaultAttempt", now).apply()
        try {
            importHuggingFace(HuggingFaceModel(HuggingFaceModel.DEFAULT_GLUCOSE_DAO), "decode.onnx", settings.huggingFaceToken, ask = false) {
                eligible() && PhoneSettingsStore(app).load().huggingFaceToken == settings.huggingFaceToken
            }
            prefs.edit().remove("defaultProblem").apply()
            val current = PhoneSettingsStore(app).load()
            if (current.automaticModel) PhoneSettingsStore(app).save(current.copy(predictorId = glucowatch.core.OnnxPredictor.ID,
                modelAddress = HuggingFaceModel.DEFAULT_GLUCOSE_DAO, automaticModel = false))
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {
            prefs.edit().putString("defaultProblem", "KronLSTM setup failed. Check model access/token or choose a model on the Model tab.").apply()
            false
        }
    }

    // ------------------------------------------------------------ our own model, set up in one tap

    /** Where a download of our own model keeps what it has fetched, so a stopped one goes on from there. */
    private val staging get() = app.filesDir.resolve("default-download")
    private val stagedGraphs get() = listOf("decode.onnx" to "model.onnx", "history.onnx" to "history.onnx")

    /** Whether the model on this phone is our own default, whichever forecast is selected. */
    val defaultInstalled: Boolean get() = origin?.startsWith(HuggingFaceModel.DEFAULT_GLUCOSE_DAO + " ·") == true

    /** Whether the one-tap setup is under way: started, and neither stopped nor overtaken by another choice. */
    val defaultRunning: Boolean get() = runningTicket?.let(choices::current) == true

    /** The bytes a stopped setup left here; above 0, the next start goes on from them. */
    val defaultStagedBytes: Long get() = stagedGraphs.sumOf { staging.resolve(it.second).length() }

    /** Why the last one-tap setup failed, until the next one starts. */
    val defaultSetupProblem: String? get() = setupProblem

    /** The person put the offer on Today aside; the Model tab still makes it. */
    var defaultOfferLater: Boolean
        get() = prefs.getBoolean("defaultOfferLater", false)
        set(value) { prefs.edit().putBoolean("defaultOfferLater", value).apply() }

    /**
     * The person chooses a forecast model in [block] (picks one, starts an import of their own, removes one): a
     * one-tap setup still running is outdated by it and will change nothing, and [block] runs where that setup's
     * last step cannot fall into the middle of it.
     */
    fun <T> choosing(block: () -> T): T {
        var displaced: Int? = null
        val result = synchronized(PhoneModelStore::class.java) {
            displaced = runningTicket
            choices.moved(); block()
        }
        // The displaced setup's progress goes with it; it reports nothing more.
        displaced?.let(ModelImportProgress::release)
        return result
    }

    /**
     * Stops the one-tap setup. What it fetched stays, for [startDefault] to go on from. The person said no to the
     * model for now, so the automatic setup a saved Hub token would run stands down too, one already under way
     * included: it installs only while [PhoneSettings.automaticModel] holds.
     */
    fun stopDefault() = choosing {
        PhoneSettingsStore(app).load().let { if (it.automaticModel) PhoneSettingsStore(app).save(it.copy(automaticModel = false)) }
    }

    /**
     * The one-tap setup: downloads our model (the Hub token only if one is saved and the Hub accepts it; the model
     * is public), checks it, and makes it the forecast. It runs apart from any screen, reports through
     * [ModelImportProgress], and ends with a report of null. A stopped or failed download is continued.
     */
    fun startDefault() {
        val ticket = synchronized(PhoneModelStore::class.java) {
            setupProblem = null
            choices.moved().also { runningTicket = it }
        }
        ModelImportProgress.report(ModelProgress(ModelProgress.Stage.LISTING), ticket)
        defaultScope.launch {
            try { defaultLock.withLock { setUpDefault(ticket) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) {
                if (choices.current(ticket)) setupProblem = when (e) {
                    is OutOfMemoryError -> "The phone ran out of memory checking the model."
                    is java.io.IOException -> "The download stopped: ${e.message ?: "no connection"}. What was fetched is kept."
                    else -> e.message ?: e.javaClass.simpleName
                }
            } finally {
                synchronized(PhoneModelStore::class.java) { if (runningTicket == ticket) runningTicket = null }
                ModelImportProgress.release(ticket)
            }
        }
    }

    private fun setUpDefault(ticket: Int) {
        fun live() = choices.current(ticket)
        fun use() = PhoneSettingsStore(app).load().let { PhoneSettingsStore(app).save(it.copy(
            predictorId = glucowatch.core.OnnxPredictor.ID, modelAddress = HuggingFaceModel.DEFAULT_GLUCOSE_DAO, automaticModel = false)) }
        if (!live()) return
        if (defaultInstalled) { synchronized(PhoneModelStore::class.java) { if (live()) use() }; return }
        val model = HuggingFaceModel(HuggingFaceModel.DEFAULT_GLUCOSE_DAO)
        // The model is public. A saved token is used when the Hub takes it; one it refuses is left out.
        var token = PhoneSettingsStore(app).load().huggingFaceToken
        val info = try { read(URL(model.blobsUrl), token) } catch (e: IllegalArgumentException) {
            if (token.isBlank()) throw e
            token = ""; read(URL(model.blobsUrl), token)
        }.toString(Charsets.UTF_8)
        val revision = HuggingFaceDownload.commit(info)
        val pinned = model.copy(revision = revision)
        val blobs = HuggingFaceModel.parseBlobs(info)
        val sizes = stagedGraphs.map { (remote, _) -> requireNotNull(blobs[remote]) { "The model's files are not listed. Try again later." } }
        // What is staged belongs to one commit of the model; another commit starts again.
        val mark = staging.resolve("revision")
        if (mark.takeIf(File::isFile)?.readText() != revision) { staging.deleteRecursively(); staging.mkdirs(); mark.writeText(revision) }
        val metadata = read(URL(pinned.artifactUrl("onnx_meta.json")), token, 1024L * 1024)
        val scalers = read(URL(pinned.artifactUrl("scalers.json")), token, 1024L * 1024)
        val total = sizes.sumOf { it.size }
        // Development: a marker file slows the download, so a check script can stop it part-way.
        val slow = BuildConfig.DEBUG && app.filesDir.resolve("debug-slow-download").isFile
        var reported = -1L
        stagedGraphs.forEachIndexed { index, (remote, local) ->
            val part = staging.resolve(local)
            val before = stagedGraphs.take(index).sumOf { staging.resolve(it.second).length() }
            HuggingFaceDownload.resume(URL(pinned.downloadUrl(remote)), token, part, sizes[index].size, ::live) { bytes ->
                val all = before + bytes
                if (slow) Thread.sleep(40)
                if (live() && (all - reported >= 256 * 1024 || all == total)) {
                    reported = all
                    ModelImportProgress.report(ModelProgress(ModelProgress.Stage.DOWNLOADING, HuggingFaceModel.DEFAULT_GLUCOSE_DAO_NAME, all, total), ticket)
                }
            }
            sizes[index].sha256?.let { stated ->
                if (HuggingFaceDownload.sha256(part) != stated) { part.delete(); error("The download was damaged on its way. Try again.") }
            }
        }
        if (!live()) throw DownloadStopped()
        install("${model.repo} · decode.onnx · ${revision.take(8)}", ::live, { use() }, ticket) { temp ->
            temp.resolve("onnx_meta.json").writeBytes(metadata)
            temp.resolve("scalers.json").writeBytes(scalers)
            // Copies, so a check the person stops leaves the download to go on from.
            stagedGraphs.forEach { (_, local) -> staging.resolve(local).copyTo(temp.resolve(local)) }
        }
        staging.deleteRecursively()
    }

    /** A private bundle supplied by screenshot automation, using the same validation/install path. */
    fun importDebugBundle(): String {
        require(PhoneModelRuntime.supportsBundles) { "Development bundle imports are disabled" }
        val input = app.filesDir.resolve("debug-model")
        try {
            return install("private emulator bundle") { temp ->
                listOf("model.onnx", "history.onnx", "onnx_meta.json", "scalers.json").forEach { name ->
                    val source = input.resolve(name).takeIf(File::isFile) ?: return@forEach
                    source.inputStream().use { copyBounded(it, temp.resolve(name), name, source.length(), report = ModelImportProgress::report) }
                }
            }
        } finally { ModelImportProgress.report(null) }
    }

    /** [chosen] runs with the swap, under the same lock, once the model is in place. */
    private fun install(source: String, eligible: (() -> Boolean)? = null, chosen: (() -> Unit)? = null, reporter: Any? = null,
        write: (File) -> Unit): String {
        val temp = File.createTempFile("forecast-", "", app.filesDir).apply { delete(); mkdir() }
        var checked: GlucosePredictor? = null
        try {
            write(temp)
            listOf("onnx_meta.json", "scalers.json").forEach { require(temp.resolve(it).length() <= 1024 * 1024) }
            // The size goes with it: the screen paces its estimate of a check it cannot measure by the model's size.
            // An import that was stopped or overtaken meanwhile says nothing more: no one would take its report back.
            require(eligible?.invoke() != false) { "Model selection changed during download" }
            ModelImportProgress.report(ModelProgress(ModelProgress.Stage.CHECKING,
                bytes = temp.resolve("model.onnx").length() + temp.resolve("history.onnx").length()), reporter)
            // The check can take minutes on a small phone. At background priority (which the runtime's own threads
            // inherit) it yields the processor to the screen, so the tabs answer meanwhile.
            val priority = android.os.Process.getThreadPriority(0)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            checked = try { PhoneModelRuntime.load(temp.resolve("model.onnx"), temp.resolve("onnx_meta.json"), temp.resolve("scalers.json")) }
                catch (e: OutOfMemoryError) {
                    // A model too large for this phone's memory is a refusal like any other, never a crash.
                    val megabytes = (temp.resolve("model.onnx").length() + temp.resolve("history.onnx").length()) / (1024 * 1024)
                    throw IllegalStateException("The phone ran out of memory reading this model ($megabytes MB). The model you had is unchanged.")
                }
                finally { android.os.Process.setThreadPriority(priority) }
            // Validation may resolve a large graph. Only the final swap takes the store lock,
            // so the UI can continue using the old model (or no model) during an import.
            synchronized(PhoneModelStore::class.java) {
                require(eligible?.invoke() != false) { "Model selection changed during download" }
                val backup = app.filesDir.resolve("forecast-backup")
                backup.deleteRecursively()
                if (folder.exists()) require(folder.renameTo(backup)) { "Could not preserve previous model" }
                if (!temp.renameTo(folder)) { backup.renameTo(folder); error("Could not save model") }
                (cached?.second as? AutoCloseable)?.close()
                cached = version() to requireNotNull(checked)
                failedVersion = null; lastLoadProblem = null
                checked = null // The installed cache now owns the validated sessions.
                app.filesDir.resolve("glucose-predictor.onnx").delete()
                backup.deleteRecursively()
                prefs.edit().putString("origin", source).apply()
                chosen?.invoke()
                // Another model took the place: a half-fetched copy of ours is of no use now.
                if (chosen == null) staging.deleteRecursively()
            }
        } finally { (checked as? AutoCloseable)?.close(); temp.deleteRecursively() }
        return source
    }

    fun remove() = synchronized(PhoneModelStore::class.java) {
        (cached?.second as? AutoCloseable)?.close(); cached = null
        folder.deleteRecursively(); app.filesDir.resolve("glucose-predictor.onnx").delete()
        prefs.edit().clear().apply()
    }

    private companion object {
        private var revisionCache:Pair<String,String>?=null
        private var fileHashCache: Pair<String, String>? = null
        private var cached: Pair<String, GlucosePredictor>? = null
        private val defaultLock = Mutex()
        private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var defaultJob: Job? = null
        private val choices = ChoiceClock()
        /** The ticket of the one-tap setup that was started last, until it ends. */
        @Volatile private var runningTicket: Int? = null
        @Volatile private var setupProblem: String? = null
        @Volatile private var loadingVersion: String? = null
        private var failedVersion: String? = null
        @Volatile private var lastLoadProblem: String? = null
    }
}
