package io.github.antonkulaga.glucowatch.phone

import glucowatch.core.*
import glucowatch.core.food.FoodAnswer
import glucowatch.core.food.FoodComparison
import glucowatch.core.food.FoodSource
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.exp
import kotlin.math.sin

/** One invented day with glucose, heart rate, meals with photos, boluses, basal and the pump's ISF and ICR. */
internal object ReportSampleData {
    class Sample(val report: GlucoseReport, val body: ReportBody)
    fun build(photos: List<File>): Sample {
        val day = LocalDate.of(2026, 12, 27); val zero = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        fun at(h: Int, m: Int = 0) = zero + (h * 60L + m) * 60_000L
        fun answers(vararg a: Pair<String, Double>) = FoodComparison(a.map { (n, g) -> FoodAnswer(FoodSource(n), carbsG = g, counted = true) }, used = true).encode()
        class Meal(val t: Long, val grams: Double, val units: Double, val rise: Double)
        val eaten = listOf(Meal(at(7, 40), 42.0, 4.2, 62.0), Meal(at(13, 5), 65.0, 5.4, 85.0), Meal(at(19, 20), 50.0, 4.2, 70.0), Meal(at(10, 30), 12.0, 1.0, 14.0), Meal(at(16, 50), 15.0, 1.2, 18.0))
        val readings = (0 until 288).map { i -> val t = zero + i * 300_000L
            val v = 112 + 9 * sin(i / 21.0) + 3 * sin(i / 3.1) + eaten.sumOf { m -> val h = (t - m.t) / 3_600_000.0; if (h <= 0) 0.0 else m.rise * h * 1.35 * exp(1 - h * 1.35) }
            GlucoseReading(t, v.toInt(), Trend.Flat) }
        val rows = mutableListOf<ExportRow>()
        for ((h, rate) in listOf(0 to .8, 4 to .95, 9 to .75, 17 to .9, 22 to .8)) rows += ExportRow(at(h), ExportRow.SOURCE_CARELINK, ExportRow.KIND_REPORTED_BASAL, basalRateUPerH = rate)
        rows += ExportRow(at(16), ExportRow.SOURCE_CARELINK, ExportRow.KIND_TEMP_BASAL, basalPercent = 60.0, durationMin = 90.0, percentOfProfile = true)
        eaten.forEachIndexed { i, m ->
            rows += ExportRow(m.t - 600_000, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = m.units, insulinKind = "BOLUS", automatic = false, bolusType = "FAST",
                programmedFastU = m.units, deliveredFastU = m.units, bolusId = "${100 + i}")
            // As a CareLink file has them: the pump's settings are rows of their own.
            rows += ExportRow(m.t - 600_000, ExportRow.SOURCE_CARELINK, "pump_therapy_settings", pumpIsfMgdlPerU = if (i == 1) 45.0 else 40.0, pumpIcrGPerU = if (i == 0 || i == 3) 10.0 else 12.0)
            rows += ExportRow(m.t, ReportBody.PHONE_LOG, ExportRow.KIND_MEAL, carbsG = m.grams, detail = "Entered on this phone")
        }
        rows += ExportRow(at(23, 0), ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = .6, insulinKind = "BOLUS", automatic = false, bolusType = "FAST", programmedFastU = .6, deliveredFastU = .6)
        rows += ExportRow(at(23, 59), ExportRow.SOURCE_CARELINK, ExportRow.KIND_REPORTED_BASAL, basalRateUPerH = .8)
        rows += readings.map { ExportRow(it.timeMillis, ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.KIND_GLUCOSE, glucoseMgdl = it.mgdl) }
        val names = listOf("Toast with jam, apple, chicken", "Burgers and fried chicken", "Lasagna and steak", "Yoghurt", "Burger, second half")
        val meals = eaten.mapIndexed { i, m ->
            val said = when (i) { 0 -> answers("Model on the phone" to 38.0, "Online model" to 46.0); 1 -> answers("Model on the phone" to 82.0, "Online model" to 88.0); else -> "" }; val photo = if (i == 4) 1 else i
            ReportMealDetail(m.t, m.grams, MealOrigin.of(i < 2 || i == 4, m.grams, said), names[i], listOf("", "left a quarter of it", "weighed on the scale", "", "")[i],
                listOf(12.0, 21.0, 14.0, null, 9.0)[i], listOf(14.0, 28.0, 31.0, 6.0, 8.0)[i], listOf(335.0, 560.0, 450.0, null, 175.0)[i], listOf(260.0, 410.0, 380.0, 150.0, null)[i], listOfNotNull(photos.getOrNull(photo)), FoodComparison.decode(said)?.words().orEmpty())
        }
        val heart = DemoData.heartRate(at(23, 59), 24).filter { it.timeMillis !in at(3, 10)..at(3, 50) && it.timeMillis !in at(12, 0)..at(12, 6) }.map { if (it.timeMillis in at(16, 5)..at(16, 50)) it.copy(bpm = it.bpm + 48) else it }
        val treatments = rows.filter { it.kind == ExportRow.KIND_BOLUS }.map { Treatment(it.timeMillis, insulin = it.insulinU ?: 0.0) } + eaten.map { Treatment(it.t, carbs = it.grams) }
        val window = ExportWindow(LatestDevice.MINIMED_PUMP, day, day, day, day, allowIncomplete = true)
        return Sample(GlucoseReport.build(readings, treatments, "Dexcom Clarity", ZoneOffset.UTC, at(23, 59) + 59_000, window, rows), ReportBody(heart, meals))
    }

    /** Eight such days, for the pages that need more than one: the last goes over 300 and has six meals, three of them within minutes. */
    fun week(photos: List<File>): Sample {
        val one = build(photos); val last = one.report.days.single().date; val long = 86_400_000L
        val readings = (0..7).flatMap { d -> one.report.readings.map { it.copy(timeMillis = it.timeMillis - d * long, mgdl = if (d == 0) (112 + (it.mgdl - 112) * 2.9).toInt().coerceIn(45, 390) else (118 + (it.mgdl - 112) * (.5 + d * .12)).toInt()) } }.sortedBy { it.timeMillis }
        val told = (0..7).flatMap { d -> one.report.events.filter { it.kind != ExportRow.KIND_GLUCOSE }.map { it.copy(timeMillis = it.timeMillis - d * long, bolusId = it.bolusId?.let { id -> "$d$id" }) } } +
            readings.map { ExportRow(it.timeMillis, ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.KIND_GLUCOSE, glucoseMgdl = it.mgdl) }
        // A second lunch six minutes later, and a coffee without carbohydrates: in the list and in the chart's rows alike.
        val lunch = one.body.meals.sortedBy { it.timeMillis }[2]
        val more = listOf(lunch.copy(timeMillis = lunch.timeMillis + 6 * 60_000, name = "A long name of a meal as the photo model writes it, with sauce, bread and a salad 150 g"),
            lunch.copy(timeMillis = lunch.timeMillis + 100 * 60_000, carbs = 0.0, name = "Black coffee", fat = null, protein = null, kcal = null, mass = null, photos = emptyList(), estimate = "", note = ""))
        val meals = one.body.meals + more + (1..7).flatMap { d -> one.body.meals.map { it.copy(timeMillis = it.timeMillis - d * long) } }
        val rows = told.filter { it.kind != ExportRow.KIND_MEAL || it.source != ReportBody.PHONE_LOG } + meals.filter { it.carbs > 0 }.map { ExportRow(it.timeMillis, ReportBody.PHONE_LOG, ExportRow.KIND_MEAL, carbsG = it.carbs) }
        val zero = last.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val window = ExportWindow(LatestDevice.MINIMED_PUMP, last.minusDays(7), last.minusDays(7), last, last, allowIncomplete = true)
        val treatments = rows.filter { it.kind == ExportRow.KIND_BOLUS }.map { Treatment(it.timeMillis, insulin = it.insulinU ?: 0.0) }
        return Sample(GlucoseReport.build(readings, treatments, "Dexcom Clarity", ZoneOffset.UTC, zero + long - 1000, window, rows.sortedBy { it.timeMillis }), ReportBody(one.body.heart, meals.sortedBy { it.timeMillis }))
    }
}
