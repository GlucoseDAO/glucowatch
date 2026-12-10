package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.net.Uri
import glucowatch.core.HuggingFaceModel
import glucowatch.core.HuggingFaceAuth
import glucowatch.core.GlucosePredictor
import glucowatch.core.GlucoseDaoContract
import glucowatch.core.DebugDefaults
import glucowatch.core.DownloadMeter
import glucowatch.core.ModelProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Where a model import stands, for whichever screen is open: an import started on the Model tab, and the
 * default model's own download in the background. [current] is null when nothing is being imported.
 */
internal object ModelImportProgress {
    @Volatile var current: ModelProgress? = null
        private set
    @Volatile var listener: ((ModelProgress?) -> Unit)? = null

    fun report(progress: ModelProgress?) {
        current = progress
        listener?.invoke(progress)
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

    suspend fun importFile(uri: Uri): String = withContext(Dispatchers.IO) {
        val stream = app.contentResolver.openInputStream(uri) ?: error("Could not open model file")
        try {
            stream.use { input -> install(uri.lastPathSegment?.substringAfterLast('/') ?: "local .onnx file") { temp ->
                copyBounded(input, temp.resolve("model.onnx"), "the file", null)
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

    suspend fun importHuggingFace(model: HuggingFaceModel, file: String, token: String = "",
        eligible: (() -> Boolean)? = null): String = withContext(Dispatchers.IO) {
        try {
        ModelImportProgress.report(ModelProgress(ModelProgress.Stage.LISTING))
        // Pin model and preprocessing files to one commit, even if main moves during the download.
        val info = read(URL(model.listingUrl), token).toString(Charsets.UTF_8)
        val revision = JSONObject(info).optString("sha").takeIf { it.isNotEmpty() }
        require(revision != null && revision.matches(Regex("[a-fA-F0-9]{40}"))) { "Hugging Face returned no model revision" }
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
            download(URL(pinned.downloadUrl(graph)), token) { stream, length ->
                copyBounded(stream, temp.resolve("model.onnx"), graph.substringAfterLast('/'), length)
            }
            if (contract?.stream != null) download(URL(pinned.downloadUrl(directory + "history.onnx")), token) { stream, length ->
                copyBounded(stream, temp.resolve("history.onnx"), "history.onnx", length)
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
            importHuggingFace(HuggingFaceModel(HuggingFaceModel.DEFAULT_GLUCOSE_DAO), "decode.onnx", settings.huggingFaceToken) {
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

    /** A private bundle supplied by screenshot automation, using the same validation/install path. */
    fun importDebugBundle(): String {
        require(PhoneModelRuntime.supportsBundles) { "Development bundle imports are disabled" }
        val input = app.filesDir.resolve("debug-model")
        try {
            return install("private emulator bundle") { temp ->
                listOf("model.onnx", "history.onnx", "onnx_meta.json", "scalers.json").forEach { name ->
                    val source = input.resolve(name).takeIf(File::isFile) ?: return@forEach
                    source.inputStream().use { copyBounded(it, temp.resolve(name), name, source.length()) }
                }
            }
        } finally { ModelImportProgress.report(null) }
    }

    private fun read(start: URL, token: String, limit: Long = PhoneModelRuntime.MAX_BYTES): ByteArray =
        download(start, token, limit) { stream, _ -> readBounded(stream, limit) }

    /** [consume] gets the body and its length as the server stated it, or -1 when it did not. */
    private fun <T> download(start: URL, token: String, limit: Long = PhoneModelRuntime.MAX_BYTES, consume: (InputStream, Long) -> T): T {
        var url = start
        var redirects = 0
        while (true) {
            require(url.protocol.equals("https", true)) { "Model downloads must use HTTPS" }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000; readTimeout = 90_000
                setRequestProperty("Accept", "application/octet-stream, application/json")
                setRequestProperty("User-Agent", "glucowatch")
                HuggingFaceAuth.authorization(url.toString(), token)?.let { setRequestProperty("Authorization", it) }
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    require(++redirects <= 5) { "Too many Hugging Face redirects" }
                    url = URL(url, connection.getHeaderField("Location") ?: error("Missing redirect URL"))
                    continue
                }
                require(status != 401 && status != 403) { "Hugging Face denied access. Check your token and model access." }
                require(status != 404) { "Hugging Face has no such repo, revision or file" }
                require(status == 200) { "Hugging Face returned HTTP $status" }
                require(connection.contentLengthLong <= limit) { "Model exceeds the import size limit" }
                val length = connection.contentLengthLong
                return connection.inputStream.use { consume(it, length) }
            } finally { connection.disconnect() }
        }
    }

    private fun readBounded(stream: InputStream, limit: Long): ByteArray {
        val bytes = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = stream.read(chunk)
            if (count < 0) break
            require(bytes.size().toLong() + count <= limit) { "Model exceeds the import size limit" }
            bytes.write(chunk, 0, count)
        }
        return bytes.toByteArray()
    }

    /** Copies a model file to [target], reporting how far it is as [part]; [total] is its size when known. */
    private fun copyBounded(stream: InputStream, target: File, part: String, total: Long?) {
        val meter = DownloadMeter(part, total, report = ModelImportProgress::report)
        target.outputStream().use { output ->
            val chunk = ByteArray(8192)
            var bytes = 0L
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) break
                bytes += count
                require(bytes <= PhoneModelRuntime.MAX_BYTES) { "Model exceeds the import size limit" }
                output.write(chunk, 0, count)
                meter.add(count)
            }
        }
        meter.done()
    }

    private fun install(source: String, eligible: (() -> Boolean)? = null, write: (File) -> Unit): String {
        val temp = File.createTempFile("forecast-", "", app.filesDir).apply { delete(); mkdir() }
        var checked: GlucosePredictor? = null
        try {
            write(temp)
            require(temp.resolve("model.onnx").length() + temp.resolve("history.onnx").length() <= PhoneModelRuntime.MAX_BYTES) { "Model bundle exceeds the import size limit" }
            listOf("onnx_meta.json", "scalers.json").forEach { require(temp.resolve(it).length() <= 1024 * 1024) }
            ModelImportProgress.report(ModelProgress(ModelProgress.Stage.CHECKING))
            checked = PhoneModelRuntime.load(temp.resolve("model.onnx"), temp.resolve("onnx_meta.json"), temp.resolve("scalers.json"))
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
        private var cached: Pair<String, GlucosePredictor>? = null
        private val defaultLock = Mutex()
        private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var defaultJob: Job? = null
        @Volatile private var loadingVersion: String? = null
        private var failedVersion: String? = null
        @Volatile private var lastLoadProblem: String? = null
    }
}
