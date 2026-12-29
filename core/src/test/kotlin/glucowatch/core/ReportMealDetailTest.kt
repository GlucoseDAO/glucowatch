package glucowatch.core

import glucowatch.core.food.FoodAnswer
import glucowatch.core.food.FoodComparison
import glucowatch.core.food.FoodSource
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportMealDetailTest {
    private val answers = FoodComparison(listOf(FoodAnswer(FoodSource("Phone"), carbsG = 40.0, counted = true),
        FoodAnswer(FoodSource("Online", "example.org"), carbsG = 60.0, counted = true)), used = true).encode()

    @Test fun originSaysWhetherAPersonChangedTheEstimate() {
        assertEquals(MealOrigin.TYPED, MealOrigin.of(false, 50.0, ""))
        assertEquals(MealOrigin.PHOTO, MealOrigin.of(true, 50.0, answers))
        assertEquals(MealOrigin.PHOTO, MealOrigin.of(true, 60.0, answers))
        assertEquals(MealOrigin.PHOTO_CORRECTED, MealOrigin.of(true, 35.0, answers))
        assertEquals(MealOrigin.PHOTO_UNKNOWN, MealOrigin.of(true, 35.0, ""))
    }

    @Test fun csvCarriesMealDetailsAndHeartRateInOrder() {
        val rows = listOf(ExportRow(120_000, "phone_log", ExportRow.KIND_MEAL, carbsG = 35.0), ExportRow(180_000, ExportRow.SOURCE_CARELINK, ExportRow.KIND_MEAL, carbsG = 35.0))
        val body = ReportBody(listOf(HeartSample(60_000, 61), HeartSample(120_000, 62), HeartSample(240_000, 64)), listOf(
            ReportMealDetail(120_000, 35.0, MealOrigin.PHOTO_CORRECTED, "Pasta, tomato", "half eaten", 9.0, 12.5, 310.0, 240.0, listOf(java.io.File("a.jpg"))),
            ReportMealDetail(200_000, 0.0, MealOrigin.TYPED, "Tea")))
        val file = java.io.File.createTempFile("export", ".csv")
        try {
            ExportCsv.writeFile(body.mealRows(rows), ZoneOffset.UTC, file, body.heart)
            val lines = file.readLines().drop(1).map { it.split(Regex(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")) }
            assertTrue(lines.all { it.size == ExportCsv.COLUMNS.size })
            fun at(line: Int, column: String) = lines[line][ExportCsv.COLUMNS.indexOf(column)]
            assertEquals(listOf("60000", "120000", "120000", "180000", "200000", "240000"), lines.map { it[2] })
            assertEquals(listOf("61", "", "62", "", "", "64").sorted(), lines.indices.map { at(it, "heart_rate_bpm") }.sorted())
            val meal = lines.indices.first { at(it, "kind") == "meal" }
            assertEquals("\"Pasta, tomato\"", at(meal, "meal_name")); assertEquals("\"photo estimate, corrected by hand\"", at(meal, "carbs_from"))
            assertEquals("12.5", at(meal, "protein_g")); assertEquals("1", at(meal, "meal_photos"))
            assertEquals("", at(lines.indices.first { at(it, "source") == "carelink" }, "carbs_from"))
            assertEquals("Tea", at(4, "meal_name")); assertEquals("", at(4, "carbs_g"))
        } finally { file.delete() }
    }

    @Test fun aMealOfThePhoneIsNotCalledTheSensors() {
        assertEquals("app", ReportMeal(0, 10.0, setOf("phone_log")).sourceLabel)
        assertEquals("P+app", ReportMeal(0, 10.0, setOf("phone_log", ExportRow.SOURCE_CARELINK)).sourceLabel)
    }
}
