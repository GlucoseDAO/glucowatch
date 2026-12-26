package glucowatch.core

/**
 * Compact text form of the cached data, for the watch's SharedPreferences.
 * Rows that do not parse are skipped, so an old or damaged cache just starts empty.
 */
object CacheFormat {
    fun encodeReadings(list: List<GlucoseReading>): String =
        list.joinToString(";") { "${it.timeMillis},${it.mgdl},${it.trend.name}" }

    fun decodeReadings(text: String): List<GlucoseReading> =
        text.split(';').mapNotNull { row ->
            val p = row.split(',')
            if (p.size != 3) return@mapNotNull null
            GlucoseReading(p[0].toLongOrNull() ?: return@mapNotNull null, p[1].toIntOrNull() ?: return@mapNotNull null, Trend.parse(p[2]))
        }

    fun encodeTreatments(list: List<Treatment>): String =
        list.joinToString(";") {
            val fields = mutableListOf<Any?>(it.timeMillis, it.insulin, it.carbs, if (it.automatic) 1 else 0,
                it.insulinKind.name, it.basalRate, it.basalPercent, it.durationMinutes)
            // Only a pump percent-of-profile adds a field; other rows retain the eight-field cache form.
            if (it.percentOfProfile) fields += 1
            // The plan of an extended bolus stands in the same ninth field: a version before it on the other end of the phone
            // link takes nine fields and reads only "1" there, so it shows the dose and skips the plan.
            // One of unknown length has words of its own there, which such a version skips as well: "run:" for what was set
            // while it runs, and what is known of its length once it is over.
            else it.plan?.let { plan -> fields += if (plan.minutes != null) "of:${plan.units}:${plan.minutes}" else "run:${plan.units}:${plan.direct}" }
                ?: it.length?.let { length -> fields += length.name }
            fields.joinToString(",") { field -> field?.toString().orEmpty() }
        }

    fun decodeTreatments(text: String): List<Treatment> =
        text.split(';').mapNotNull { row ->
            val p = row.split(',')
            // Pre-basal caches contain four fields; those entries were all boluses/carbs.
            if (p.size != 4 && p.size != 8 && p.size != 9) return@mapNotNull null
            Treatment(
                timeMillis = p[0].toLongOrNull() ?: return@mapNotNull null,
                insulin = p[1].toDoubleOrNull() ?: return@mapNotNull null,
                carbs = p[2].toDoubleOrNull() ?: return@mapNotNull null,
                automatic = p[3] == "1",
                insulinKind = if (p.size == 4) InsulinKind.BOLUS else
                    InsulinKind.entries.firstOrNull { it.name == p[4] } ?: return@mapNotNull null,
                basalRate = p.getOrNull(5)?.toDoubleOrNull(),
                basalPercent = p.getOrNull(6)?.toDoubleOrNull(),
                durationMinutes = p.getOrNull(7)?.toDoubleOrNull(),
                percentOfProfile = p.size == 9 && p[8] == "1",
                plan = p.getOrNull(8)?.split(':')?.takeIf { it.size == 3 && it[0] in setOf("of", "run") }?.let {
                    val units = it[1].toDoubleOrNull() ?: return@let null
                    val second = it[2].toDoubleOrNull() ?: return@let null
                    if (it[0] == "of") ExtendedPlan(units, second) else ExtendedPlan(units, null, second)
                },
                length = ExtendedLength.entries.firstOrNull { it.name == p.getOrNull(8) },
            )
        }

    /**
     * `time,iob,cob,eventual,name|t:v;t:v…` with empty fields for missing values. A value older than the report
     * adds its own time after the points, `iob:t`, `cob:t` or `eventual:t`: a version before 0.1.46 on the other
     * end of the phone link skips what is not a point, so the layout and `PhoneLink.VERSION` stay.
     */
    fun encodeLoop(status: LoopStatus?): String {
        if (status == null) return ""
        val head = listOf(status.timeMillis, status.iob, status.cob, status.eventualMgdl, status.forecastName)
            .joinToString(",") { it?.toString().orEmpty() }
        val own = listOf("iob" to status.iobMillis, "cob" to status.cobMillis, "eventual" to status.eventualMillis)
            .filter { it.second != status.timeMillis }.map { (name, at) -> "$name:$at" }
        return head + "|" + (status.forecast.map { "${it.timeMillis}:${it.mgdl}" } + own).joinToString(";")
    }

    /** `model|t:v:lower:upper;…`, with empty bounds when the model gives none. */
    fun encodePrediction(prediction: Prediction?): String {
        if (prediction == null) return ""
        return prediction.modelId + "|" + prediction.points.joinToString(";") {
            "${it.timeMillis}:${it.mgdl}:${it.lower?.toString().orEmpty()}:${it.upper?.toString().orEmpty()}"
        }
    }

    fun decodePrediction(text: String): Prediction? {
        if ('|' !in text) return null
        val points = text.substringAfter('|').split(';').mapNotNull { point ->
            val p = point.split(':')
            if (p.size != 4) return@mapNotNull null
            PredictedPoint(
                timeMillis = p[0].toLongOrNull() ?: return@mapNotNull null,
                mgdl = p[1].toDoubleOrNull() ?: return@mapNotNull null,
                lower = p[2].toDoubleOrNull(),
                upper = p[3].toDoubleOrNull(),
            )
        }
        return Prediction(text.substringBefore('|'), points)
    }

    fun decodeLoop(text: String): LoopStatus? {
        val head = text.substringBefore('|').split(',')
        if (head.size != 5) return null
        val time = head[0].toLongOrNull() ?: return null
        val parts = text.substringAfter('|', "").split(';')
        fun own(name: String) = parts.firstOrNull { it.startsWith("$name:") }?.substringAfter(':')?.toLongOrNull() ?: time
        val forecast = parts.mapNotNull { point ->
            val t = point.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            val v = point.substringAfter(':').toDoubleOrNull() ?: return@mapNotNull null
            PredictedPoint(t, v)
        }
        return LoopStatus(
            timeMillis = time,
            iob = head[1].toDoubleOrNull(),
            cob = head[2].toDoubleOrNull(),
            eventualMgdl = head[3].toDoubleOrNull(),
            forecast = forecast,
            forecastName = head[4].ifEmpty { null },
            iobMillis = own("iob"),
            cobMillis = own("cob"),
            eventualMillis = own("eventual"),
        )
    }
}
