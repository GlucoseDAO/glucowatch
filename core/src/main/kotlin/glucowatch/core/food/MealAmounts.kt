package glucowatch.core.food

/**
 * The numbers of the meal dialog, kept as amounts per gram of the meal (issue #40).
 *
 * A total (carbohydrates, fat, protein, energy) belongs to a weight. What is kept between edits is the
 * amount per gram, so a later weight carries every total with it, whether the total came from a photo
 * estimate or was typed. A typed total, or a typed value per 100 g, replaces the amount per gram.
 *
 * A total entered while no weight is known has no amount per gram yet. It gets one from the first
 * finished weight ([settle]): while that first weight is still being typed ("3", "30", "300") the
 * total must stay as it is.
 */
class MealAmounts {
    enum class Nutrient { CARBS, FAT, PROTEIN, KCAL }

    private class Amount(var total: Double? = null, var perGram: Double? = null)

    private val amounts = Nutrient.values().associateWith { Amount() }

    /** The weight of the meal in grams, when one is known. */
    var mass: Double? = null
        private set

    /** The last weight that was whole: the one the totals go back to when a weight edit ends with an empty field. */
    private var whole: Double? = null

    fun total(nutrient: Nutrient): Double? = amounts.getValue(nutrient).total

    /** The amount per 100 g: the kept one, or the one the total and the weight give. */
    fun per100(nutrient: Nutrient): Double? {
        val amount = amounts.getValue(nutrient)
        val perGram = amount.perGram ?: mass?.let { weight -> amount.total?.let { it / weight } }
        return perGram?.let { it * 100.0 }
    }

    /** A saved meal, or a photo estimate: these totals belong to this weight. A null leaves what was there. */
    fun set(mass: Double?, carbs: Double?, fat: Double?, protein: Double?, kcal: Double?) {
        usable(mass)?.let { this.mass = it }
        val given = mapOf(Nutrient.CARBS to carbs, Nutrient.FAT to fat, Nutrient.PROTEIN to protein, Nutrient.KCAL to kcal)
        for ((nutrient, value) in given) if (value != null && value.isFinite() && value >= 0) amounts.getValue(nutrient).total = value
        // The whole estimate is one reading of one plate: every total is tied to its weight anew.
        amounts.values.forEach { it.perGram = null }
        settle()
    }

    /**
     * A photo estimate: the model saw a plate of [seen] grams with these totals. A weight the person typed
     * ([own]) stays, and the totals the model gave are scaled from the weight it saw to theirs. A total the
     * model left out stays as it stands: it already belongs to the weight in the field, so it is not scaled
     * again (an estimate repeated with the fat left out once halved a fat that had been scaled already).
     * Returns true when the given totals were scaled by more than a twentieth.
     */
    fun estimate(seen: Double?, carbs: Double?, fat: Double?, protein: Double?, kcal: Double?, own: Double?): Boolean {
        val modelMass = usable(seen)
        val kept = usable(own)
        val factor = if (kept != null && modelMass != null) kept / modelMass else 1.0
        val given = mapOf(Nutrient.CARBS to carbs, Nutrient.FAT to fat, Nutrient.PROTEIN to protein, Nutrient.KCAL to kcal)
        for ((nutrient, value) in given) if (value != null && value.isFinite() && value >= 0) amounts.getValue(nutrient).total = value * factor
        (kept ?: modelMass)?.let { mass = it }
        amounts.values.forEach { it.perGram = null }
        settle()
        return Math.abs(factor - 1.0) > 0.05
    }

    /** The person typed a total; an empty field (null) forgets the nutrient. */
    fun typeTotal(nutrient: Nutrient, value: Double?) {
        val amount = amounts.getValue(nutrient)
        amount.total = value?.takeIf { it.isFinite() && it >= 0 }
        amount.perGram = null
        settle()
    }

    /**
     * The person typed a value per 100 g, as a label gives it. The total follows the weight; with no
     * weight yet it waits for one. An empty field leaves the total and unties nothing else.
     */
    fun typePer100(nutrient: Nutrient, value: Double?) {
        val amount = amounts.getValue(nutrient)
        val per100 = value?.takeIf { it.isFinite() && it >= 0 }
        if (per100 == null) { amount.perGram = null; settle(); return }
        amount.perGram = per100 / 100.0
        amount.total = mass?.let { it * per100 / 100.0 }
        settle(except = nutrient)
    }

    /**
     * The weight as it stands in its field, on every keystroke. A weight that is no positive number
     * (an empty field, a zero) is no weight: the totals go back to what they were at the last whole
     * weight, so a weight deleted digit by digit ("50", "5", "") leaves no total of a keystroke on the way,
     * and the amounts per gram wait for the next weight. Where no weight was ever whole, a total that only a
     * value per 100 g gave goes back to nothing: it waits for its first weight again. A total typed by itself
     * has no amount per gram yet and stays.
     */
    fun typeMass(value: Double?) {
        val weight = usable(value)
        mass = weight
        val scale = weight ?: whole
        if (scale == null) { amounts.values.forEach { amount -> if (amount.perGram != null) amount.total = null }; return }
        amounts.values.forEach { amount -> amount.perGram?.let { amount.total = it * scale } }
    }

    /**
     * Ties every total that has no amount per gram to the weight as it stands. Called when the weight
     * field is left, and by every other edit.
     */
    fun settle() = settle(except = null)

    private fun settle(except: Nutrient?) {
        val weight = mass ?: return
        whole = weight
        for ((nutrient, amount) in amounts) {
            if (nutrient == except || amount.perGram != null) continue
            amount.total?.let { amount.perGram = it / weight }
        }
    }

    private fun usable(value: Double?) = value?.takeIf { it.isFinite() && it > 0 }
}
