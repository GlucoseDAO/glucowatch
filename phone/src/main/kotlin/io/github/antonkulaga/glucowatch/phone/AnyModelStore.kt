package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.HuggingFaceModel
import glucowatch.core.ModelProgress
import glucowatch.core.anymodel.AnyInput
import glucowatch.core.food.FoodChoice
import glucowatch.core.food.FoodHub
import glucowatch.core.food.HubFoodModel
import glucowatch.core.anymodel.AnyManifest
import glucowatch.core.anymodel.AnyModel
import glucowatch.core.anymodel.AnyModelLink
import glucowatch.core.anymodel.AnyPlace
import glucowatch.core.anymodel.HubCatalog
import glucowatch.core.anymodel.HubEntry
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
            // A Hub commit (40 hex digits), or the graph's own SHA-256 for a model from a plain link (64).
            require(hub == model.hub && revision.matches(Regex("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}")))
            val manifest = AnyManifest.parse(location.resolve(MANIFEST).readText())
            val graph = location.resolve("$revision.onnx")
            require(graph.isFile && graph.length() in 1..manifest.maxBytes)
            AnyPhoneModel(graph, manifest)
        }.getOrNull()
    }

    /**
     * Takes in a newer card of a downloaded photo model when it differs only in the camera it asks for (issue 50):
     * the face models gained "front" after people had downloaded them. Reads the card at the repository's latest
     * commit, as a download does; the graph and its pinned revision stay. True when the card was replaced.
     */
    internal suspend fun refreshCamera(model: AnyModel): Boolean {
        // One look per model at a time: a second opening, or a photo tapped meanwhile, waits on the same one.
        val (look, mine) = synchronized(cardLooks) {
            cardLooks[model.id]?.let { it to false } ?: (kotlinx.coroutines.CompletableDeferred<Boolean>().also { cardLooks[model.id] = it } to true)
        }
        if (!mine) return look.await()
        val done = runCatching { lookAtCard(model) }.getOrDefault(false)
        synchronized(cardLooks) { cardLooks.remove(model.id) }
        look.complete(done)
        return done
    }

    /** A look at a photo model's card that is still on its way, if one is. */
    internal fun cardPending(id: String): kotlinx.coroutines.Deferred<Boolean>? = synchronized(cardLooks) { cardLooks[id] }

    private suspend fun lookAtCard(model: AnyModel): Boolean = withContext(Dispatchers.IO) {
        val installed = installed(model) ?: return@withContext false
        if (installed.manifest.input !is AnyManifest.ImageInput) return@withContext false
        // Once per model while the app runs: a second opening of its page fetches nothing. Only a settled answer
        // (the card has no camera-only change, or it was written) keeps the model marked; anything else lets the next
        // opening try again.
        if (!synchronized(cardsChecked) { cardsChecked.add(model.id) }) return@withContext false
        var settled = false
        try {
            val repo = model.phoneRepository() ?: return@withContext false
            val token = PhoneSettingsStore(app).load().otherModelToken
            val newer = runCatching {
                val revision = HuggingFaceDownload.commit(HuggingFaceDownload.read(URL(repo.listingUrl), token, MANIFEST_LIMIT).toString(Charsets.UTF_8))
                val text = HuggingFaceDownload.read(URL(repo.copy(revision = revision).artifactUrl(MANIFEST)), token, MANIFEST_LIMIT).toString(Charsets.UTF_8)
                text to AnyManifest.parse(text)
            }.getOrNull() ?: return@withContext false
            if (!installed.manifest.onlyCameraChanged(newer.second)) { settled = true; return@withContext false }
            synchronized(lock) {
                // The model may have been removed, moved to another repository or downloaded again while the card was
                // fetched: the card is written only over the very installation it was compared with.
                val entry = all().firstOrNull { it.id == model.id } ?: return@withContext false
                val now = installed(entry) ?: return@withContext false
                if (entry.hub != model.hub || now.graphFile != installed.graphFile || now.manifest != installed.manifest) return@withContext false
                val location = modelFolder(model.id) ?: return@withContext false
                val next = location.resolve("$MANIFEST.next")
                settled = runCatching {
                    next.writeText(newer.first)
                    check(next.renameTo(location.resolve(MANIFEST)))
                }.onFailure { next.delete() }.isSuccess
                settled
            }
        } finally {
            if (!settled) synchronized(cardsChecked) { cardsChecked.remove(model.id) }
        }
    }

    internal fun foodModel(): AnyPhoneModel? = foodModelNamed()?.second

    /** The food model on this phone with the name the person knows it by. */
    internal fun foodModelNamed(): Pair<String, AnyPhoneModel>? = foodModelsNamed().firstOrNull()

    /** Every food model on this phone, in the library's order: the meal dialog can compare them (RM28). */
    internal fun foodModelsNamed(): List<Pair<String, AnyPhoneModel>> = all().mapNotNull { model ->
        installed(model)?.takeIf { FoodHub.problem(it.manifest) == null }?.let { model.name to it }
    }

    /** The food models on this phone as "Estimates from" lists them, each with the repository it came from. */
    internal fun foodOnPhone(): List<FoodChoice.OnPhone> = all().mapNotNull { model ->
        installed(model)?.takeIf { FoodHub.problem(it.manifest) == null }?.let { FoodChoice.OnPhone(model.id, model.name, model.phoneRepository()?.repo.orEmpty()) }
    }

    /** The food model with this entry id, when it is on the phone. */
    internal fun foodModel(id: String): Pair<String, AnyPhoneModel>? = all().firstOrNull { it.id == id }
        ?.let { model -> installed(model)?.takeIf { FoodHub.problem(it.manifest) == null }?.let { model.name to it } }

    /** Which line of "Estimates from" the person chose last ([FoodChoice.key]); empty until they chose. */
    var foodChoice: String
        get() = prefs.getString("foodChoice", "")!!
        set(value) = prefs.edit().putString("foodChoice", value).apply()

    /** GlucoseDao's food models as the Hub listed them last, kept so the list stands at once and without a network. */
    internal fun hubFoodKept(): List<HubFoodModel> = FoodHub.decode(prefs.getString("hubFood", "[]")!!)

    /**
     * Asks the Hub for GlucoseDao's food models, each with its size and licence, and keeps the answer. The
     * catalogue is public and is read as anyone would read it: no token goes along. Called only once the person
     * opens a list of food models, never at launch.
     */
    internal suspend fun hubFood(): List<HubFoodModel> = withContext(Dispatchers.IO) {
        val token = ""
        val listed = FoodHub.parseList(HuggingFaceDownload.read(URL(FoodHub.listUrl()), token, MANIFEST_LIMIT).toString(Charsets.UTF_8))
        val models = listed.map { model ->
            ensureActive()
            runCatching {
                FoodHub.withDetails(model, HuggingFaceDownload.read(URL(HuggingFaceModel(model.repo).blobsUrl), token, MANIFEST_LIMIT).toString(Charsets.UTF_8))
            }.getOrDefault(model)
        }
        prefs.edit().putString("hubFood", FoodHub.encode(models)).apply()
        models
    }

    /** GlucoseDao's models as Any model's catalogue listed them last: shown at once, and without a network. */
    internal fun hubCatalogKept(): List<HubEntry> = HubCatalog.decode(prefs.getString("hubCatalog", "[]")!!)

    /**
     * Asks the Hub for every GlucoseDao model with `anymodel.json`, reads each one's page and manifest (at the commit
     * the page names), and keeps the answer. Public, so no token goes along. Called when Any model's first page opens.
     * A repository whose page or manifest cannot be read is listed greyed with that reason.
     */
    internal suspend fun hubCatalog(): List<HubEntry> = withContext(Dispatchers.IO) {
        fun page(address: String) = HuggingFaceDownload.read(URL(address), "", MANIFEST_LIMIT).toString(Charsets.UTF_8)
        val entries = HubCatalog.candidates(page(HubCatalog.listingUrl())).take(40).map { repo ->
            ensureActive()
            // A lookup that fails is listed with what went wrong, never dropped without a word.
            runCatching {
                val detail = page(HubCatalog.detailUrl(repo))
                val manifest = HubCatalog.manifestUrl(detail)?.let { runCatching { page(it) }.getOrNull() }
                HubCatalog.entry(repo, detail, manifest)
            }.getOrElse { HubEntry(repo, "", null, "Could not be read from huggingface.co: ${it.message ?: it.javaClass.simpleName}") }
        }
        HubCatalog.sorted(entries).also { prefs.edit().putString("hubCatalog", HubCatalog.encode(it)).apply() }
    }

    /** The entry for a catalogue model: the one already added for its repository, or a new one under the repository's name. */
    internal fun entryFor(catalogue: HubEntry): AnyModel =
        all().firstOrNull { it.place == AnyPlace.PHONE && it.phoneRepository()?.repo == catalogue.repo }
            ?: AnyModel(newId(), catalogue.name, catalogue.summary, setOf(AnyInput.PHOTO), AnyPlace.PHONE, hub = catalogue.repo).also(::save)

    /**
     * Downloads a published food model in one step (RM28): its entry is made here, under the repository's own
     * name, so there is no trip to Any model. A download that fails, is stopped, or brings a model that is no
     * food model ([FoodHub.problem]) leaves no entry and no files behind, unless the entry was there before.
     */
    internal suspend fun addFromHub(repo: String, report: (ModelProgress) -> Unit): AnyModel {
        val address = HuggingFaceModel.parse(repo).repo
        val known = all().firstOrNull { it.place == AnyPlace.PHONE && it.phoneRepository()?.repo == address }
        val entry = known ?: AnyModel(newId(), address.substringAfter('/'), "A food model from ${address.substringBefore('/')}, run on this phone.",
            setOf(AnyInput.PHOTO), AnyPlace.PHONE, hub = address).also(::save)
        try {
            download(entry, report)
            val arrived = checkNotNull(installed(entry)) { "The model did not arrive whole" }
            // A repository tagged as a food model must be one: its task, a photo in, carbohydrates out.
            FoodHub.problem(arrived.manifest)?.let { error(it) }
        } catch (e: Throwable) {
            if (known == null) remove(entry.id)
            throw e
        }
        return entry
    }

    /** Stage both files together, so leaving the screen or losing a connection cannot leave half an install. */
    internal suspend fun download(model: AnyModel, report: (ModelProgress) -> Unit) = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            require(model.place == AnyPlace.PHONE) { "Choose an on-phone model" }
            val location = requireNotNull(modelFolder(model.id)) { "The model has an invalid ID" }
            if (installed(model) != null) return@withLock
            model.phoneLink()?.let { link -> return@withLock downloadLink(model, location, link, report) }
            val repo = requireNotNull(model.phoneRepository()) { "Give a Hugging Face repository, or an https:// link to an anymodel.json" }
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
                // Development: a marker file slows the download, so a check script can see it part-way.
                val slow = BuildConfig.DEBUG && app.filesDir.resolve("debug-slow-download").isFile
                HuggingFaceDownload.download(URL(pinned.downloadUrl(manifest.file)), token, manifest.maxBytes) { stream, length ->
                    HuggingFaceDownload.copyBounded(stream, graph, manifest.file, length, manifest.maxBytes) {
                        ensureActive()
                        if (slow) Thread.sleep(150)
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

    /**
     * A model from a plain HTTPS link to its manifest, on any host: the manifest, then the graph it names in the
     * same folder. No Hugging Face token goes there. With no commit to pin, the graph is pinned by its SHA-256.
     */
    private suspend fun downloadLink(model: AnyModel, location: File, link: java.net.URI, report: (ModelProgress) -> Unit) {
        val context = kotlin.coroutines.coroutineContext
        val stage = folder.resolve(".download-${model.id}")
        stage.deleteRecursively()
        report(ModelProgress(ModelProgress.Stage.DOWNLOADING, MANIFEST))
        val text = HuggingFaceDownload.read(link.toURL(), "", MANIFEST_LIMIT).toString(Charsets.UTF_8)
        val manifest = AnyManifest.parse(text)
        context.ensureActive()
        require(stage.mkdirs()) { "Could not make room for the model" }
        try {
            val download = stage.resolve("graph.onnx")
            HuggingFaceDownload.download(AnyModelLink.fileUrl(link, manifest.file).toURL(), "", manifest.maxBytes) { stream, length ->
                HuggingFaceDownload.copyBounded(stream, download, manifest.file, length, manifest.maxBytes) {
                    context.ensureActive()
                    report(it)
                }
            }
            val sha = java.security.MessageDigest.getInstance("SHA-256").let { digest ->
                download.inputStream().use { input -> val chunk = ByteArray(1 shl 16); while (true) { val n = input.read(chunk); if (n < 0) break; digest.update(chunk, 0, n) } }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
            val graph = stage.resolve("$sha.onnx")
            require(download.renameTo(graph)) { "Could not save the model" }
            report(ModelProgress(ModelProgress.Stage.CHECKING))
            AnyPhoneModel(graph, manifest).check()
            stage.resolve(MANIFEST).writeText(text)
            stage.resolve("origin").writeText("${model.hub}\n$sha")
            synchronized(lock) {
                require(all().any { it.id == model.id && it.place == model.place && it.hub == model.hub }) { "The model changed during download" }
                require(location.deleteRecursively() && stage.renameTo(location)) { "Could not save the model" }
            }
        } finally { stage.deleteRecursively() }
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
        /** The models whose card was looked at for a camera change while the app runs. */
        val cardsChecked = mutableSetOf<String>()
        /** The looks at a card on their way, by model. */
        val cardLooks = mutableMapOf<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()
        const val MANIFEST = "anymodel.json"
        const val MANIFEST_LIMIT = 1024L * 1024
        val lock = Any()
        val downloadLock = Mutex()
    }
}
