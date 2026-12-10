package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.ModelProgress
import glucowatch.core.anymodel.AnyManifest
import glucowatch.core.anymodel.AnyModel
import glucowatch.core.anymodel.AnyPlace
import java.io.File
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The models a person added to the "Any model" screen, and the keys of the services they run at. Both stay
 * in the app's private storage. A key is kept per service host, not per model, so one key serves every model
 * at that service; for the host the food estimates use, the key set there is used when none is set here.
 */
class AnyModelStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("anymodels", Context.MODE_PRIVATE)
    private val folder get() = app.filesDir.resolve("any-models")

    fun all(): List<AnyModel> = AnyModel.listFromJson(prefs.getString("models", "[]")!!)

    fun save(model: AnyModel) = synchronized(lock) {
        val models = all()
        val old = models.firstOrNull { it.id == model.id }
        if (old?.place == AnyPlace.PHONE && (model.place != old.place || model.hub != old.hub)) {
            modelFolder(model.id)?.deleteRecursively()
        }
        prefs.edit().putString("models", AnyModel.listToJson(models.filter { it.id != model.id } + model)).apply()
    }

    fun remove(id: String) = synchronized(lock) {
        modelFolder(id)?.deleteRecursively()
        prefs.edit().putString("models", AnyModel.listToJson(all().filter { it.id != id })).apply()
    }

    /** Only a completed download for the repository this entry still names is available offline. */
    internal fun installed(model: AnyModel): AnyPhoneModel? = synchronized(lock) {
        if (model.place != AnyPlace.PHONE) return null
        val location = modelFolder(model.id) ?: return null
        val origin = location.resolve("origin")
        if (!origin.isFile) return null
        runCatching {
            val (hub, revision) = origin.readLines()
            require(hub == model.hub && revision.matches(Regex("[a-fA-F0-9]{40}")))
            val manifest = AnyManifest.parse(location.resolve(MANIFEST).readText())
            val graph = location.resolve("$revision.onnx")
            require(graph.isFile && graph.length() in 1..manifest.maxBytes)
            AnyPhoneModel(graph, manifest)
        }.getOrNull()
    }

    internal fun foodModel(): AnyPhoneModel? = all().firstNotNullOfOrNull { model ->
        installed(model)?.takeIf { it.manifest.task == "food-estimate" }
    }

    /** Stage both files together, so leaving the screen or losing a connection cannot leave half an install. */
    internal suspend fun download(model: AnyModel, report: (ModelProgress) -> Unit) = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            require(model.place == AnyPlace.PHONE) { "Choose an on-phone model" }
            val location = requireNotNull(modelFolder(model.id)) { "The model has an invalid ID" }
            val repo = requireNotNull(model.phoneRepository()) { "Give a Hugging Face repository" }
            if (installed(model) != null) return@withLock
            val stage = folder.resolve(".download-${model.id}")
            stage.deleteRecursively()
            val token = PhoneSettingsStore(app).load().otherModelToken
            report(ModelProgress(ModelProgress.Stage.LISTING))
            val info = HuggingFaceDownload.read(URL(repo.listingUrl), token, MANIFEST_LIMIT).toString(Charsets.UTF_8)
            val revision = HuggingFaceDownload.commit(info)
            val pinned = repo.copy(revision = revision)
            report(ModelProgress(ModelProgress.Stage.DOWNLOADING, MANIFEST))
            val text = HuggingFaceDownload.read(URL(pinned.artifactUrl(MANIFEST)), token, MANIFEST_LIMIT).toString(Charsets.UTF_8)
            val manifest = AnyManifest.parse(text)
            ensureActive()
            require(stage.mkdirs()) { "Could not make room for the model" }
            try {
                val graph = stage.resolve("$revision.onnx")
                HuggingFaceDownload.download(URL(pinned.downloadUrl(manifest.file)), token, manifest.maxBytes) { stream, length ->
                    HuggingFaceDownload.copyBounded(stream, graph, manifest.file, length, manifest.maxBytes) {
                        ensureActive()
                        report(it)
                    }
                }
                report(ModelProgress(ModelProgress.Stage.CHECKING))
                AnyPhoneModel(graph, manifest).check()
                stage.resolve(MANIFEST).writeText(text)
                stage.resolve("origin").writeText("${model.hub}\n$revision")
                synchronized(lock) {
                    ensureActive()
                    require(all().any { it.id == model.id && it.place == model.place && it.hub == model.hub }) {
                        "The repository changed during download"
                    }
                    require(location.deleteRecursively() && stage.renameTo(location)) { "Could not save the model" }
                }
            } finally { stage.deleteRecursively() }
        }
    }

    private fun modelFolder(id: String): File? =
        id.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }?.let(folder::resolve)

    fun key(host: String): String {
        prefs.getString("key.$host", "")!!.takeIf { it.isNotBlank() }?.let { return it }
        val food = PhoneSettingsStore(app).load().foodService
        return if (food.host == host) food.key else ""
    }

    fun setKey(host: String, key: String) = prefs.edit().putString("key.$host", key.trim()).apply()

    /** Whether the person agreed to send what they give a model to this host. Asked once per host. */
    fun agreed(host: String) = host in prefs.getStringSet("agreed", emptySet())!!
    fun agree(host: String) = prefs.edit().putStringSet("agreed", prefs.getStringSet("agreed", emptySet())!! + host).apply()

    fun newId() = "m" + System.currentTimeMillis().toString(36)

    private companion object {
        const val MANIFEST = "anymodel.json"
        const val MANIFEST_LIMIT = 1024L * 1024
        val lock = Any()
        val downloadLock = Mutex()
    }
}
