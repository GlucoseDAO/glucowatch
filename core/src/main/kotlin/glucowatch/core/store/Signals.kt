package glucowatch.core.store

/** How one step of a grid is filled from a track. Every rule looks only at the time up to the step. */
enum class Fill {
    /** The latest sample inside the step. */
    LATEST,
    /** The mean of the samples in the window that ends at the step. */
    MEAN,
    /** The sum of the events in the step, and of each interval's value by the share of it inside the step. */
    SUM,
    /** The latest sample at or before the step, however old, up to the carry limit the reader names. */
    CARRIED,
    /** The share of the step, 0 to 1, that lies inside an interval. */
    SHARE,
    /** Not for a grid: read as stored. */
    AS_STORED,
}

/** How a dense signal's samples are kept: the sensor's whole counts, or decimals. */
enum class DenseValues { COUNTS, DECIMALS }

/**
 * One signal: its id everywhere, its unit, its shape, and the rule a grid uses unless the reader names another.
 * A [dense] signal (many samples a second) is kept in TsFile and read by time, never through a grid.
 */
data class Signal(val id: String, val unit: String, val shape: Shape, val fill: Fill, val dense: DenseValues? = null)

/**
 * The signal registry: the one place for a channel's id, unit and shape, as `GlucosePalette` is for
 * colours. The table is docs/model-contract.md, "Input channels, one by one". A fill here is a default;
 * a reader (a model's manifest) may name its own.
 */
object Signals {
    val all: Map<String, Signal> = listOf(
        Signal("glucose", "mg/dL", Shape.SAMPLE, Fill.LATEST),
        // A model's forecast of glucose: kept whole per forecast and never mixed into the glucose channel.
        Signal("glucose_forecast", "mg/dL", Shape.SAMPLE, Fill.AS_STORED),
        Signal("basal", "U/h", Shape.SAMPLE, Fill.MEAN),
        // A temporary basal as the pump was set (issue #41): from its start to its planned end, the amount as the
        // value and "percent" (of the scheduled rate) or "U/h" as the label. Its real end, and U/h for a percentage,
        // are worked out by glucowatch.core.TempBasal from the events and the schedule, never stored as fact.
        Signal("temp_basal", "setting", Shape.INTERVAL, Fill.AS_STORED),
        // Insulin a pump reports as delivered for basal, in units; times 12 at a five-minute step it is a rate.
        Signal("basal_delivered", "U", Shape.EVENT, Fill.SUM),
        Signal("bolus", "U", Shape.EVENT, Fill.SUM),
        Signal("carbs", "g", Shape.EVENT, Fill.SUM),
        Signal("long_acting", "U", Shape.EVENT, Fill.SUM),
        // A logged meal's other numbers, beside its carbs (D19: kept with the meal, for good).
        Signal("fat", "g", Shape.EVENT, Fill.SUM),
        Signal("protein", "g", Shape.EVENT, Fill.SUM),
        Signal("meal_weight", "g", Shape.EVENT, Fill.SUM),
        Signal("energy", "kcal", Shape.EVENT, Fill.SUM),
        // One row per meal: value 1 when its numbers began as a model's estimate, label the person's note.
        Signal("meal", "estimated", Shape.EVENT, Fill.AS_STORED),
        // The person's own comment on how a meal went, as the label; written for themselves, no model reads it.
        Signal("meal_comment", "text", Shape.EVENT, Fill.AS_STORED),
        // The meal photo's file name in the app's food folder; the picture itself is not in the store.
        Signal("meal_photo", "file", Shape.EVENT, Fill.AS_STORED),
        Signal("heartrate", "bpm", Shape.SAMPLE, Fill.MEAN),
        Signal("steps", "count", Shape.INTERVAL, Fill.SUM),
        // Variability is never averaged: a longer step is not the mean of its bins.
        Signal("hrv_sdnn", "ms", Shape.SAMPLE, Fill.LATEST),
        Signal("hrv_rmssd", "ms", Shape.SAMPLE, Fill.LATEST),
        Signal("beat_interval", "ms", Shape.SAMPLE, Fill.AS_STORED),
        // A night's resting heart rate as a health app worked it out (Health Connect), one sample per night or day.
        Signal("resting_heart_rate", "bpm", Shape.SAMPLE, Fill.LATEST),
        Signal("sleep_stage", "stage", Shape.INTERVAL, Fill.SHARE),
        Signal("exercise", "sport", Shape.INTERVAL, Fill.SHARE),
        Signal("speed", "m/s", Shape.SAMPLE, Fill.MEAN),
        Signal("elevation", "m", Shape.SAMPLE, Fill.LATEST),
        Signal("distance", "m", Shape.SAMPLE, Fill.LATEST),
        Signal("worn", "worn", Shape.INTERVAL, Fill.SHARE),
        // Dense signals (step 7): stored as the sensor gave them, one channel per light colour and per axis,
        // at the sensor's own rate. Filtering, resampling and scaling belong to a model's manifest.
        Signal("ppg_green", "count", Shape.SAMPLE, Fill.AS_STORED, DenseValues.COUNTS),
        Signal("ppg_red", "count", Shape.SAMPLE, Fill.AS_STORED, DenseValues.COUNTS),
        Signal("ppg_infrared", "count", Shape.SAMPLE, Fill.AS_STORED, DenseValues.COUNTS),
        Signal("accel_x", "m/s2", Shape.SAMPLE, Fill.AS_STORED, DenseValues.DECIMALS),
        Signal("accel_y", "m/s2", Shape.SAMPLE, Fill.AS_STORED, DenseValues.DECIMALS),
        Signal("accel_z", "m/s2", Shape.SAMPLE, Fill.AS_STORED, DenseValues.DECIMALS),
        // What a model in Any model returned (D19): a named number with "<model>/<name>" as its label, or an
        // online model's text answer as the label. The unit is the model's own, given in its manifest.
        Signal("model_value", "model", Shape.EVENT, Fill.AS_STORED),
        Signal("model_answer", "text", Shape.EVENT, Fill.AS_STORED),
        Signal("model_result", "json", Shape.EVENT, Fill.AS_STORED),
        // Private trial history, including unscored curves. These are never server send batches.
        Signal("trial_curve", "json", Shape.EVENT, Fill.AS_STORED),
        // A trial's own copy of what it sent or will send (glucowatch.core.trial.TrialArchive): one signal per
        // column, the trial's track (glucose, heart rate) in each row's label, so the unit is that track's.
        Signal("trial_value", "track", Shape.SAMPLE, Fill.AS_STORED),
        Signal("trial_guess", "track", Shape.SAMPLE, Fill.AS_STORED),
        Signal("trial_guess_made", "ms", Shape.SAMPLE, Fill.AS_STORED),
        // The asking an answer is for: the time of day it was due at, or the meal, dose or workout it follows.
        Signal("trial_asked_for", "ms", Shape.SAMPLE, Fill.AS_STORED),
        Signal("trial_truth", "track", Shape.SAMPLE, Fill.AS_STORED),
        Signal("trial_error", "track", Shape.SAMPLE, Fill.AS_STORED),
        Signal("trial_base_error", "track", Shape.SAMPLE, Fill.AS_STORED),
    ).associateBy { it.id }

    operator fun get(id: String): Signal = all[id] ?: throw IllegalArgumentException("No signal named $id in the registry")
}
