package glucowatch.core.food

import glucowatch.core.HuggingFaceModel
import glucowatch.core.anymodel.AnyManifest
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A food model an organisation published on Hugging Face for the phone (RM28): a repository tagged
 * [FoodHub.TAG] with an `anymodel.json` and an ONNX graph. [bytes] is the size of its graph, once the Hub was
 * asked for it; [licence] is what its card states.
 */
data class HubFoodModel(val repo: String, val bytes: Long? = null, val licence: String = "") {
    /** The name on a screen: the repository's own, without its owner. Nothing is renamed here. */
    val name: String get() = repo.substringAfter('/')

    /** The app runs no on-phone model above [AnyManifest.MAX_BYTES]; said before a download, not after one. */
    val tooLarge: Boolean get() = bytes != null && bytes > AnyManifest.MAX_BYTES

    /** "84 MB", or nothing while the size is not known. */
    val size: String get() = bytes?.let { "${(it + 524_288) / 1_048_576} MB" }.orEmpty()
}

/** GlucoseDao's food models as the Hub lists them. The answers are untrusted text: only repository ids are taken. */
object FoodHub {
    const val TASK = "food-estimate"

    /**
     * Why a model with this manifest cannot estimate a meal from its photo, or null when it can: its task is the
     * food estimate, it reads a picture, and among the values it returns is `carbs_g`. A repository tagged as a
     * food model whose manifest says otherwise is not installed as one.
     */
    fun problem(manifest: AnyManifest): String? = when {
        manifest.task != TASK -> "This is not a food model: its task is \"${manifest.task}\"."
        manifest.input !is AnyManifest.ImageInput -> "This food model does not read a photo."
        (manifest.output as? AnyManifest.ValuesOutput)?.values?.none { it.name == "carbs_g" } ?: true -> "This food model returns no carbohydrates."
        else -> null
    }

    const val OWNER = "GlucoseDao"
    const val TAG = "food-from-photo"

    /** One owner's repositories with the food tag. A token, when sent, goes to huggingface.co only. */
    fun listUrl(owner: String = OWNER): String {
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}").matches(owner)) { "'$owner' is not a Hugging Face owner" }
        return "${HuggingFaceModel.HOST}/api/models?author=${URLEncoder.encode(owner, "UTF-8")}&filter=$TAG&limit=100&full=true"
    }

    /**
     * The food models of a [listUrl] answer, in the order of their names. A repository counts only when the
     * answer itself shows the tag, an `anymodel.json` and an ONNX graph, and its id is that owner's: the
     * filter in the address is a request, not a proof.
     */
    fun parseList(json: String, owner: String = OWNER): List<HubFoodModel> {
        val entries = runCatching { Json.parseToJsonElement(json).jsonArray }
            .getOrElse { throw IllegalArgumentException("Hugging Face returned an unexpected model list") }
        return entries.mapNotNull { entry ->
            val obj = runCatching { entry.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = obj.word("id") ?: return@mapNotNull null
            if (id.substringBefore('/') != owner || id.count { it == '/' } != 1) return@mapNotNull null
            val repo = runCatching { HuggingFaceModel.parse(id).repo }.getOrNull() ?: return@mapNotNull null
            val files = obj.words("siblings") { (it as? JsonObject)?.word("rfilename") }
            val tags = obj.words("tags") { (it as? JsonPrimitive)?.contentOrNull }
            if (TAG !in tags || "anymodel.json" !in files || files.none { HuggingFaceModel.isOnnx(it) }) return@mapNotNull null
            HubFoodModel(repo)
        }.distinctBy { it.repo }.sortedBy { it.name.lowercase() }.take(20)
    }

    /**
     * [model] with what its own page says ([HuggingFaceModel.blobsUrl]): the size of its ONNX graphs together
     * and the licence of its card. An answer without them leaves the model as it was.
     */
    fun withDetails(model: HubFoodModel, json: String): HubFoodModel {
        val graphs = runCatching { HuggingFaceModel.parseBlobs(json) }.getOrDefault(emptyMap()).filterKeys { HuggingFaceModel.isOnnx(it) }
        val licence = runCatching { Json.parseToJsonElement(json).jsonObject["cardData"]?.jsonObject?.word("license") }.getOrNull()
            ?.takeIf { it.length <= 40 && it.all { c -> c.isLetterOrDigit() || c in "-._ +" } }.orEmpty()
        return model.copy(bytes = graphs.values.sumOf { it.size }.takeIf { graphs.isNotEmpty() } ?: model.bytes, licence = licence.ifEmpty { model.licence })
    }

    /** The list as the phone keeps it between visits, so the rows stand at once and without a network. */
    fun encode(models: List<HubFoodModel>): String = buildJsonArray {
        models.forEach { add(buildJsonObject { put("repo", it.repo); it.bytes?.let { b -> put("bytes", b) }; put("licence", it.licence) }) }
    }.toString()

    fun decode(text: String): List<HubFoodModel> =
        (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonArray).orEmpty().mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val repo = obj.word("repo")?.let { runCatching { HuggingFaceModel.parse(it).repo }.getOrNull() } ?: return@mapNotNull null
            HubFoodModel(repo, obj.word("bytes")?.toLongOrNull()?.takeIf { it >= 0 }, obj.word("licence").orEmpty())
        }

    private fun JsonObject.word(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.words(key: String, read: (kotlinx.serialization.json.JsonElement) -> String?): List<String> =
        (this[key] as? JsonArray).orEmpty().mapNotNull(read)
    private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()
}

/**
 * One line of "Estimates from": a food model the meal can be shown to, or one that could be downloaded.
 * [key] names it for the remembered choice: `phone:<id>` for a model on this phone, `online` for the
 * service, `hub:<repo>` for one not yet downloaded.
 */
data class FoodChoice(val key: String, val name: String, val detail: String, val state: State, val repo: String = "") {
    enum class State {
        /** On this phone, ready to estimate. */ PHONE,
        /** The online service, with its key in. */ ONLINE,
        /** Published by GlucoseDao, not on this phone: a tap downloads it. */ DOWNLOAD,
        /** Published, and larger than the app runs. */ TOO_LARGE,
    }

    val usable: Boolean get() = state == State.PHONE || state == State.ONLINE

    /** A model on the phone as the list needs it: the entry's id, the person's name for it, its repository. */
    data class OnPhone(val id: String, val name: String, val repo: String = "")

    companion object {
        const val ONLINE = "online"

        /**
         * The lines in their order: the models on this phone, the online service when its key is in, then
         * GlucoseDao's models that are not on the phone. A published model already on the phone is listed once,
         * as on the phone.
         */
        fun rows(phone: List<OnPhone>, hub: List<HubFoodModel>, online: FoodSource?): List<FoodChoice> {
            val have = phone.map { it.repo }.filter { it.isNotEmpty() }.toSet()
            return phone.map { FoodChoice("phone:${it.id}", it.name, "on this phone", State.PHONE, it.repo) } +
                listOfNotNull(online?.let { FoodChoice(ONLINE, it.name, "online, ${it.host}", State.ONLINE) }) +
                hub.filter { it.repo !in have }.map { model ->
                    val facts = listOf(model.size, model.licence).filter { it.isNotEmpty() }
                    if (model.tooLarge) FoodChoice("hub:${model.repo}", model.name,
                        (facts + "too large for this app, ${AnyManifest.MAX_BYTES / 1_048_576} MB at most").joinToString(" · "), State.TOO_LARGE, model.repo)
                    else FoodChoice("hub:${model.repo}", model.name, (facts + "tap to download").joinToString(" · "), State.DOWNLOAD, model.repo)
                }
        }

        /**
         * Which line estimates when the person did not choose in this dialog: the one they chose last, while
         * it can still estimate; else a model on this phone; else the online service. So with no key in, a
         * downloaded model is the default, and nothing is sent anywhere by a default the person did not set.
         */
        fun default(rows: List<FoodChoice>, remembered: String): String? =
            rows.firstOrNull { it.usable && it.key == remembered }?.key
                ?: rows.firstOrNull { it.state == State.PHONE }?.key
                ?: rows.firstOrNull { it.state == State.ONLINE }?.key
    }
}
