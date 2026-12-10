package glucowatch.core.anymodel

import glucowatch.core.HuggingFaceModel
import glucowatch.core.HttpRequest
import glucowatch.core.HttpTransport
import glucowatch.core.UrlConnectionTransport
import java.io.IOException
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a person can hand a model. [built] is false for a kind the app names but cannot feed a model yet. */
enum class AnyInput(val label: String, val built: Boolean = true) {
    PHOTO("Photo"), TEXT("Text"),
    AUDIO("Sound", false), GLUCOSE("Glucose readings", false), HEART_RATE("Heart rate", false),
}

/** Where a model runs. */
enum class AnyPlace(val label: String) {
    /** At a service that speaks the OpenAI chat API: what the person gives is sent there. */
    SERVICE("At an online service"),
    /** On the phone, as an ONNX file from Hugging Face: nothing leaves the phone. */
    PHONE("On this phone"),
}

/**
 * A model the person added to try on anything: a photo of a dish for a recipe, a label to read, a question.
 * It is described by what it takes ([inputs]), where it runs ([place]), and for a service the address and
 * the model's name there. [instruction] tells a chat model what to do with what it is given, so one service
 * model can be added several times for several uses. [hub] is the Hugging Face repository of an on-phone
 * model, optionally with its revision. The key stays in the app's private storage, per service.
 */
data class AnyModel(
    val id: String,
    val name: String,
    val about: String = "",
    val inputs: Set<AnyInput> = setOf(AnyInput.PHOTO, AnyInput.TEXT),
    val place: AnyPlace = AnyPlace.SERVICE,
    val url: String = DEFAULT_URL,
    val model: String = DEFAULT_MODEL,
    val instruction: String = "",
    val hub: String = "",
    /** What the send button says for this model ("Make a recipe"); empty for plain "Send". */
    val action: String = "",
) {
    /** The host what the person gives is sent to, as the app names it before sending. Empty for an on-phone model. */
    val host: String get() = if (place == AnyPlace.SERVICE) url.substringAfter("://").substringBefore('/').substringBefore(':') else ""

    /** One line for a list: "Photo or text in, text out · openrouter.ai". */
    val line: String
        get() = if (place == AnyPlace.PHONE) "Photo in, numbers out · on this phone" else
            inputs.sortedBy { it.ordinal }.joinToString(" or ") { it.label.lowercase() }.replaceFirstChar { it.uppercase() } +
                " in, text out · $host"

    /** An on-phone model given as a plain HTTPS link to its `anymodel.json` on any server ([AnyModelLink]). */
    fun phoneLink(): java.net.URI? = AnyModelLink.parse(hub)

    /** The whole repository is needed because the app reads the manifest before choosing a graph. */
    fun phoneRepository(): HuggingFaceModel? = runCatching { HuggingFaceModel.parse(hub) }.getOrNull()
        ?.takeIf { it.file == null && it.directory == null }

    /** What is wrong with this description, in words for the person, or null. */
    fun problem(): String? = when {
        name.isBlank() -> "Give the model a name"
        place == AnyPlace.SERVICE && inputs.none { it.built } -> "Tick what you give the model: a photo, text, or both"
        place == AnyPlace.SERVICE && !url.startsWith("https://") && !url.startsWith("http://") -> "The service address starts with https://"
        place == AnyPlace.SERVICE && model.isBlank() -> "Say which model at the service, by the name the service uses"
        place == AnyPlace.PHONE && phoneRepository() == null && phoneLink() == null ->
            "Give the Hugging Face repository as owner/name, or an https:// link to the model's anymodel.json"
        else -> null
    }

    fun toJson(): JsonObject = buildJsonObject {
        put("id", id); put("name", name); put("about", about)
        put("inputs", buildJsonArray { inputs.sortedBy { it.ordinal }.forEach { add(it.name) } })
        put("place", place.name); put("url", url); put("model", model); put("instruction", instruction); put("hub", hub); put("action", action)
    }

    companion object {
        const val DEFAULT_URL = "https://openrouter.ai/api/v1"
        const val DEFAULT_MODEL = "qwen/qwen4-35b-a3b"

        fun fromJson(o: JsonObject): AnyModel? {
            fun text(key: String) = (o[key] as? JsonPrimitive)?.content.orEmpty()
            val id = text("id").takeIf { it.isNotBlank() } ?: return null
            val inputs = (o["inputs"] as? JsonArray).orEmpty().mapNotNull { item -> AnyInput.entries.firstOrNull { it.name == (item as? JsonPrimitive)?.content } }.toSet()
            return AnyModel(id, text("name"), text("about"), inputs, AnyPlace.entries.firstOrNull { it.name == text("place") } ?: AnyPlace.SERVICE,
                text("url").ifBlank { DEFAULT_URL }, text("model"), text("instruction"), text("hub"), text("action"))
        }

        fun listToJson(models: List<AnyModel>): String = buildJsonArray { models.forEach { add(it.toJson()) } }.toString()
        fun listFromJson(text: String): List<AnyModel> =
            (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::fromJson) }

        private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()

        /**
         * Ready-made uses of the default service model, added with one tap. They differ only in what the
         * model is told to do; a person edits a copy to make their own.
         */
        val examples: List<AnyModel> = listOf(
            AnyModel("example-ask", "Ask about a photo", "Show it a photo and ask anything: what is this, what does this label say, is this ripe.",
                instruction = "You help a person with what they show or ask you. Answer in plain words, briefly, and say when you are not sure."),
            AnyModel("example-recipe", "Recipe from a photo", "A photo of a dish, or of what is in the fridge, becomes a recipe.", setOf(AnyInput.PHOTO, AnyInput.TEXT),
                instruction = "The person shows you a dish or ingredients. Write a recipe for it: a short list of ingredients with amounts, then numbered steps. " +
                    "If the photo shows ingredients and no dish, suggest one dish that uses them. Plain words, no preface.", action = "Make a recipe"),
            AnyModel("example-label", "Read a food label", "A photo of a nutrition label becomes the numbers per portion.", setOf(AnyInput.PHOTO),
                instruction = "The person shows you a food package or its nutrition label. Give carbohydrates, sugars, fat, protein and energy per 100 g and per portion " +
                    "as the label states them, as a short list. Copy the label's numbers; do not estimate. Say what you could not read.", action = "Read the label"),
            AnyModel("example-chat", "Chat", "A plain chat with the model, text only.", setOf(AnyInput.TEXT),
                instruction = "You are a helpful assistant. Answer in plain words and briefly."),
        )
    }
}

/** One thing said in a conversation with a model: by the person (with or without a photo) or by the model. */
data class AnyTurn(val mine: Boolean, val text: String, val jpeg: ByteArray? = null)

/** The service refused, could not be reached, or gave no answer. The message is for the person. */
class AnyModelFailure(message: String) : IOException(message)

/**
 * Talks to a model at a service, as OpenAI chat completions: the model's instruction, then the conversation
 * so far, photos inside the request. Only what the person put into the conversation is sent, to the address
 * of that model, with that service's key.
 */
class AnyModelChat(private val model: AnyModel, private val key: String, private val transport: HttpTransport = UrlConnectionTransport(15_000, 120_000)) {

    fun request(turns: List<AnyTurn>): HttpRequest {
        val body = buildJsonObject {
            put("model", model.model.trim())
            // Room for a model that thinks before it answers; see the food estimator.
            put("max_tokens", MAX_TOKENS)
            put("messages", buildJsonArray {
                if (model.instruction.isNotBlank()) add(buildJsonObject { put("role", "system"); put("content", model.instruction.trim()) })
                turns.forEach { turn ->
                    add(buildJsonObject {
                        put("role", if (turn.mine) "user" else "assistant")
                        if (turn.jpeg == null) put("content", turn.text) else put("content", buildJsonArray {
                            // A photo sent with no words still needs some: several services refuse a turn without text.
                            add(buildJsonObject { put("type", "text"); put("text", turn.text.ifBlank { "Here is the photo." }) })
                            add(buildJsonObject {
                                put("type", "image_url")
                                put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(turn.jpeg)) })
                            })
                        })
                    })
                }
            })
        }
        return HttpRequest("POST", model.url.trim().trimEnd('/') + "/chat/completions",
            mapOf("Content-Type" to "application/json", "Authorization" to "Bearer ${key.trim()}"), body.toString())
    }

    /**
     * Asks the service whether it takes the key and knows the model, with two words; with [jpeg] (any small
     * picture) also whether the model takes a photo. Null when it does, else why not.
     */
    fun check(jpeg: ByteArray? = null): String? = runCatching { ask(listOf(AnyTurn(true, "Say OK.", jpeg))) }.fold({ null }, { it.message ?: "The test failed" })

    /** Sends the conversation and returns the model's next words. */
    fun ask(turns: List<AnyTurn>): String {
        if (model.place != AnyPlace.SERVICE) throw AnyModelFailure("This model runs on the phone, not at a service")
        if (key.isBlank()) throw AnyModelFailure("Put in a key for ${model.host} first")
        if (turns.none { it.mine }) throw AnyModelFailure("There is nothing to send yet")
        val response = try {
            transport.execute(request(turns))
        } catch (e: IOException) {
            throw AnyModelFailure("${model.host} could not be reached: ${e.message ?: e.javaClass.simpleName}")
        }
        when (response.status) {
            in 200..299 -> Unit
            401, 403 -> throw AnyModelFailure("${model.host} refused the key")
            402 -> throw AnyModelFailure("${model.host} says the account has no credit left")
            404 -> throw AnyModelFailure("${model.host} does not know the model ${model.model}, or it cannot take a photo")
            429 -> throw AnyModelFailure("${model.host} is busy or the key's limit is reached; try again in a moment")
            else -> throw AnyModelFailure("${model.host} answered ${response.status}" + errorWords(response.body))
        }
        return answer(response.body)?.takeIf { it.isNotBlank() } ?: throw AnyModelFailure("${model.host} answered with no text. Try again.")
    }

    companion object {
        const val MAX_TOKENS = 4000

        /** The model's words out of a chat-completions answer; a content given in parts is joined. */
        fun answer(body: String): String? {
            val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
            val message = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject ?: return null
            return when (val content = message["content"]) {
                is JsonPrimitive -> content.takeIf { it.isString }?.content
                is JsonArray -> content.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content }.joinToString("")
                else -> null
            }?.trim()
        }

        private fun errorWords(body: String): String {
            val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            val message = ((root?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.content
            return message?.let { ": " + it.take(160) }.orEmpty()
        }
    }
}
