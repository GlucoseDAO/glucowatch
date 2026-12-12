package glucowatch.core.food

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One food model a meal can be shown to: its name as the person knows it, and where it runs. [host] is empty
 * for a model on this phone, else the service the photos travel to. [model] is the name the service knows it by.
 */
data class FoodSource(val name: String, val host: String = "", val model: String = "") {
    val onPhone: Boolean get() = host.isEmpty()

    /** "Qwen · online" or "Food DINOv3 · phone", as the comparison lists it. */
    val title: String get() = "$name · ${if (onPhone) "phone" else "online"}"

    /**
     * What this model gets of the meal, said before anything is sent (RM28): a phone model reads one photo
     * and nothing leaves the phone; an online one gets every photo and the person's words.
     */
    fun route(photos: Int, words: Boolean): String = when {
        onPhone -> "$name reads ${if (photos > 1) "the first photo" else "the photo"} on this phone. Nothing is sent."
        else -> "$name: ${if (photos > 1) "the $photos photos" else "the photo"}${if (words) " and your note" else ""} ${if (photos > 1 || words) "go" else "goes"} to $host."
    }

    companion object {
        /**
         * Which of the phone's food models the source at [index] is: its place among the phone sources of
         * [sources], which are listed in the phone's own order. Two models may share a name, so the name does not
         * say which one to run. Null for an online source.
         */
        fun phonePlace(sources: List<FoodSource>, index: Int): Int? =
            sources.getOrNull(index)?.takeIf { it.onPhone }?.let { sources.take(index).count { before -> before.onPhone } }

        /** The short name of an online model: "qwen4-35b-a3b" for "qwen/qwen4-35b-a3b:free". */
        fun online(host: String, model: String) = FoodSource(model.substringAfterLast('/').substringBefore(':'), host, model)
    }
}

/**
 * What one model answered about one meal, kept with the meal as it came (RM28: every raw answer is kept).
 * [failure] says why there are no numbers. [counted] is the person's tick: whether it goes into the average.
 */
data class FoodAnswer(
    val source: FoodSource,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val proteinG: Double? = null,
    val massG: Double? = null,
    val kcal: Double? = null,
    val label: String = "",
    val note: String = "",
    val failure: String = "",
    val counted: Boolean = false,
) {
    val usable: Boolean get() = carbsG != null

    companion object {
        fun of(source: FoodSource, estimate: FoodEstimate) = FoodAnswer(source, estimate.carbsG, estimate.fatG, estimate.proteinG, estimate.massG,
            estimate.kcal, estimate.summary.take(80), estimate.note, if (estimate.carbsG == null) "gave no carbohydrates" else "", estimate.carbsG != null)

        fun failed(source: FoodSource, why: String) = FoodAnswer(source, failure = why.ifBlank { "no answer" }.take(200))
    }
}

/**
 * Several models' answers about the same meal, and which of them the person lets count. [ownMass] is a weight
 * the person typed. It stays on the phone: no model is told it, and each answer's amounts are scaled from the
 * weight that model saw to the person's. [used] says the average was taken as the meal's
 * numbers, so it is shown again when the meal is reopened. [given] is the weight the answers themselves gave
 * the meal when their average was last taken with no weight of the person's: it says whose the meal's saved
 * weight is, and stays through later ticks, which end [used] but do not make that weight the person's.
 */
data class FoodComparison(val answers: List<FoodAnswer>, val ownMass: Double? = null, val used: Boolean = false, val given: Double? = null) {
    val counted: List<FoodAnswer> get() = answers.filter { it.counted && it.usable }

    /** True when [answer]'s amounts are marked as scaled to the person's weight: by more than a twentieth, as the meal dialog says it. */
    fun scaled(answer: FoodAnswer): Boolean = Math.abs(factor(answer) - 1.0) > 0.05

    /** Exactly the person's weight over the weight the model saw, as MealAmounts.estimate scales a single estimate. */
    private fun factor(answer: FoodAnswer): Double {
        val own = ownMass?.takeIf { it > 0 } ?: return 1.0
        val seen = answer.massG?.takeIf { it > 0 } ?: return 1.0
        return own / seen
    }

    /**
     * These answers for the meal as the person weighs it. [weight] is the person's own weight for the meal, or
     * null when the weight in its field is not theirs ([ownWeight] tells, for a saved one). Their weight is
     * always carried as [ownMass], also when it happens to be the weight the answers give: every answer is
     * scaled to it from its raw numbers, here and for whatever is ticked later, so what the screen shows, what
     * Use applies and what a later reading computes are one number. A weight that is new ends [used]: an
     * average taken at another weight is not this meal's number.
     */
    fun at(weight: Double?): FoodComparison {
        val now = weight?.takeIf { it.isFinite() && it > 0 }
        return when {
            now == null -> if (ownMass == null) this else copy(ownMass = null, used = false)
            ownMass != null && Math.abs(now - ownMass) <= SAME_WEIGHT -> this
            else -> copy(ownMass = now, used = false)
        }
    }

    /**
     * The models were asked again and gave [fresh] answers. Whose the meal's weight is does not change by
     * asking: the person's own weight stays, and so does the weight a taken average gave ([given]), until the
     * person takes a new average or edits the weight.
     */
    fun asked(fresh: List<FoodAnswer>): FoodComparison = copy(answers = fresh, used = false)

    /** The person took this average as the meal's numbers. With no weight of theirs, the meal's weight is the answers' ([given]). */
    fun taken(): FoodComparison = copy(used = true, given = if (ownMass == null) mass else null)

    /**
     * Whether [saved], the weight a meal was saved with, is the person's own. It is not when [saved] is the weight
     * a taken average gave with no weight typed ([given]): then the weight belongs to the answers, and follows
     * them when a tick changes (a reopened meal of 20 g at 100 g and 80 g at 200 g, with the second unticked, is
     * 20 g at 100 g, not 20 g scaled to the 150 g of the old average). Ticks made since, with or without Use, do
     * not change whose that weight is. A comparison kept before [given] was written says it by [used] and [mass].
     */
    fun ownWeight(saved: Double?): Boolean {
        val weight = saved?.takeIf { it.isFinite() && it > 0 } ?: return false
        if (ownMass != null) return true
        val theirs = given ?: mass.takeIf { used }
        return theirs?.let { Math.abs(weight - it) > SAME_WEIGHT } ?: true
    }

    /** The answer's carbohydrates as they count: its own, or scaled to the person's weight. */
    fun carbs(answer: FoodAnswer): Double? = answer.carbsG?.let { it * factor(answer) }

    private fun average(pick: (FoodAnswer) -> Double?, scale: Boolean = true): Double? =
        counted.mapNotNull { a -> pick(a)?.let { if (scale) it * factor(a) else it } }.takeIf { it.isNotEmpty() }?.average()

    val carbs: Double? get() = average({ it.carbsG })
    val fat: Double? get() = average({ it.fatG })
    val protein: Double? get() = average({ it.proteinG })
    val kcal: Double? get() = average({ it.kcal })
    /** The weight the averaged amounts belong to: the person's own when they gave one. */
    val mass: Double? get() = ownMass?.takeIf { it > 0 } ?: average({ it.massG }, scale = false)

    /** What the counted models called the meal: the longest description among them. */
    val label: String get() = counted.map { it.label }.maxByOrNull { it.length }.orEmpty()

    /** The person ticked or unticked the answer at [index]. One without carbohydrates cannot count. */
    fun tick(index: Int, on: Boolean): FoodComparison =
        copy(answers = answers.mapIndexed { i, a -> if (i == index) a.copy(counted = on && a.usable) else a }, used = false)

    /** "Average of 2", or what stands in its place when nothing is ticked. */
    val title: String get() = when (counted.size) { 0 -> "Tick at least one estimate"; 1 -> "Only ${counted[0].source.name}"; else -> "Average of ${counted.size}" }

    /** One line for the reopened meal: "Average of 2: Food DINOv3 27 g, Qwen 30 g. Not counted: Kimi 36 g." */
    fun words(): String {
        fun one(a: FoodAnswer) = "${a.source.name} ${carbs(a)?.let(::grams) ?: "no answer"}"
        val out = answers.filter { it !in counted }
        // One model alone is not named twice: "Only Qwen: 30 g."
        val made = if (counted.size == 1) carbs(counted[0])?.let(::grams).orEmpty() else counted.joinToString(", ", transform = ::one)
        return (if (counted.isEmpty()) "" else "$title: $made.") +
            (if (out.isEmpty()) "" else "${if (counted.isEmpty()) "" else " "}Not counted: ${out.joinToString(", ", transform = ::one)}.")
    }

    fun encode(): String = buildJsonObject {
        put("v", 1)
        ownMass?.let { put("own_mass_g", it) }
        given?.let { put("given_mass_g", it) }
        put("used", used)
        put("answers", buildJsonArray {
            for (a in answers) add(buildJsonObject {
                put("name", a.source.name); put("host", a.source.host); put("model", a.source.model)
                a.carbsG?.let { put("carbs_g", it) }; a.fatG?.let { put("fat_g", it) }; a.proteinG?.let { put("protein_g", it) }
                a.massG?.let { put("mass_g", it) }; a.kcal?.let { put("kcal", it) }
                if (a.label.isNotEmpty()) put("label", a.label)
                if (a.note.isNotEmpty()) put("note", a.note)
                if (a.failure.isNotEmpty()) put("failure", a.failure)
                put("counted", a.counted)
            })
        })
    }.toString()

    companion object {
        /**
         * Two weights this close are the same weight: the weight field shows whole grams, so an average of
         * 167.5 g comes back from it as 168 g, and that is still the average's own weight.
         */
        const val SAME_WEIGHT = 0.5

        /** "28.5 g", or "28 g" for a whole number. */
        fun grams(value: Double): String {
            val tenths = Math.round(value * 10)
            return if (tenths % 10 == 0L) "${tenths / 10} g" else "${tenths / 10}.${tenths % 10} g"
        }

        /** Reads what [encode] wrote. Null for an empty or foreign text, never a failure: the meal still opens. */
        fun decode(text: String): FoodComparison? {
            if (text.isBlank()) return null
            val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            fun JsonObject.word(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
            fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.content == "true"
            val answers = (root["answers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
                val name = o.word("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val answer = FoodAnswer(FoodSource(name, o.word("host"), o.word("model")), o.number("carbs_g"), o.number("fat_g"), o.number("protein_g"),
                    o.number("mass_g"), o.number("kcal"), o.word("label"), o.word("note"), o.word("failure"))
                answer.copy(counted = o.flag("counted") && answer.usable)
            }
            val read = FoodComparison(answers, root.number("own_mass_g"), root.flag("used"), root.number("given_mass_g")?.takeIf { it > 0 })
            // A row kept before the given weight was written: a taken average with no weight of the person's gave
            // the meal its weight. Said once here, so the first tick does not lose it with `used`.
            val whole = if (read.given == null && read.used && read.ownMass == null) read.copy(given = read.mass) else read
            return whole.takeIf { answers.isNotEmpty() }
        }

        private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()
    }
}
