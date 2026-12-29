package glucowatch.core

import glucowatch.core.food.FoodComparison
import kotlin.math.abs

/** Where the carbohydrates of a meal logged on the phone come from, in the words the PDF and the CSV print. */
enum class MealOrigin(val words: String) {
    TYPED("typed by hand"),
    PHOTO("matches a photo estimate"),
    PHOTO_CORRECTED("differs from photo estimates"),
    /** The meal did not keep the models' answers, so nothing tells whether a person changed the number. */
    PHOTO_UNKNOWN("photo estimate, no answer kept to compare");

    companion object {
        /** [estimated] says the numbers began as a model's; [answers] are those models' own numbers, where the meal kept them. */
        fun of(estimated: Boolean, carbs: Double, answers: String): MealOrigin {
            if (!estimated) return TYPED
            val seen = FoodComparison.decode(answers) ?: return PHOTO_UNKNOWN
            // An average, or any one answer, that is the saved number matches it: within half a gram, which says nothing of what was edited in between. The meal screen shows whole grams.
            val offered = listOfNotNull(seen.carbs) + seen.answers.mapNotNull(seen::carbs)
            return if (offered.isEmpty()) PHOTO_UNKNOWN else if (offered.any { abs(it - carbs) <= .5 }) PHOTO else PHOTO_CORRECTED
        }
    }
}

/** What the phone knows of one logged meal beyond its grams. [photos] are files on the phone, the first one is printed. */
data class ReportMealDetail(val timeMillis: Long, val carbs: Double, val origin: MealOrigin, val name: String = "", val note: String = "",
                            val fat: Double? = null, val protein: Double? = null, val kcal: Double? = null, val mass: Double? = null,
                            val photos: List<java.io.File> = emptyList(), /** What each food model said of the photo, before any correction. */ val estimate: String = "")

/** Heart rate by the minute and the meals logged on the phone, for the days of a report. */
data class ReportBody(val heart: List<HeartSample> = emptyList(), val meals: List<ReportMealDetail> = emptyList(), /** Steps, HRV and resting heart rate ([BodyRows]), for the CSV. */ val body: List<ExportRow> = emptyList()) {
    /** Meals of the log as rows: one without carbohydrates is no treatment, but it was eaten, so the file has it too. */
    fun mealRows(rows: List<ExportRow>): List<ExportRow> {
        val byTime = meals.associateBy { it.timeMillis }
        val present = rows.filter { it.source == PHONE_LOG && it.kind == ExportRow.KIND_MEAL }.map { it.timeMillis }.toSet()
        return rows.map { row -> if (row.source == PHONE_LOG && row.kind == ExportRow.KIND_MEAL) row.copy(meal = byTime[row.timeMillis]) else row } +
            meals.filter { it.timeMillis !in present }.map { ExportRow(it.timeMillis, PHONE_LOG, ExportRow.KIND_MEAL, carbsG = it.carbs.takeIf { g -> g > 0 }, detail = "Entered on this phone", meal = it) } + body
    }
    companion object {
        const val PHONE_LOG = "phone_log"
        /** The phone's own meals and heart rate are in a combined report only: a sensor or a pump report holds that device's data. */
        fun belongsIn(content: ExportContent) = content == ExportContent.SENSOR_AND_PUMP
        /** [load] is not called where they do not belong. */
        fun of(content: ExportContent, load: () -> ReportBody): ReportBody = if (belongsIn(content)) load() else ReportBody()
    }
}
