package glucowatch.core.food

import glucowatch.core.anymodel.AnyManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodHubTest {
    private fun entry(id: String, tags: String, files: String) = """{"id":"$id","tags":[$tags],"siblings":[$files]}"""
    private fun files(vararg names: String) = names.joinToString(",") { """{"rfilename":"$it"}""" }

    @Test
    fun `only the owner's tagged repositories with a manifest and a graph are food models`() {
        val json = "[" + listOf(
            entry("GlucoseDao/food-small", "\"onnx\",\"food-from-photo\"", files("anymodel.json", "food.onnx")),
            entry("GlucoseDao/Food-big", "\"food-from-photo\"", files("anymodel.json", "big.onnx")),
            entry("GlucoseDao/forecast", "\"glucose-forecasting\"", files("anymodel.json", "model.onnx")),
            entry("GlucoseDao/no-manifest", "\"food-from-photo\"", files("model.onnx")),
            entry("GlucoseDao/no-graph", "\"food-from-photo\"", files("anymodel.json", "README.md")),
            entry("Someone/food-else", "\"food-from-photo\"", files("anymodel.json", "food.onnx")),
            entry("GlucoseDao/../x", "\"food-from-photo\"", files("anymodel.json", "food.onnx")),
            "17", """{"id":5}""",
        ).joinToString(",") + "]"
        assertEquals(listOf("GlucoseDao/Food-big", "GlucoseDao/food-small"), FoodHub.parseList(json).map { it.repo })
        assertEquals("food-small", FoodHub.parseList(json).last().name)
        assertFailsWith<IllegalArgumentException> { FoodHub.parseList("{}") }
    }

    @Test
    fun `the address asks one owner for the tag`() {
        assertEquals("https://huggingface.co/api/models?author=GlucoseDao&filter=food-from-photo&limit=100&full=true", FoodHub.listUrl())
        assertFailsWith<IllegalArgumentException> { FoodHub.listUrl("a/b") }
    }

    @Test
    fun `a model's page gives its graph size and licence`() {
        val page = """{"sha":"x","cardData":{"license":"apache-2.0"},"siblings":[{"rfilename":"README.md","size":5697},
            {"rfilename":"food.onnx","size":88469765,"lfs":{"sha256":"${"a".repeat(64)}"}}]}"""
        val model = FoodHub.withDetails(HubFoodModel("GlucoseDao/food-small"), page)
        assertEquals(88469765L, model.bytes)
        assertEquals("84 MB", model.size)
        assertEquals("apache-2.0", model.licence)
        assertEquals(false, model.tooLarge)
        assertTrue(FoodHub.withDetails(model, """{"siblings":[{"rfilename":"a.onnx","size":346564196}]}""").tooLarge)
        // An answer that says nothing, or a licence that is not one, changes nothing.
        assertEquals(model, FoodHub.withDetails(model, "not json"))
        assertEquals("apache-2.0", FoodHub.withDetails(model, """{"cardData":{"license":"<b>free</b>"}}""").licence)
    }

    @Test
    fun `the kept list survives a round trip and drops what is not a repository`() {
        val models = listOf(HubFoodModel("GlucoseDao/a", 10, "mit"), HubFoodModel("GlucoseDao/b"))
        assertEquals(models, FoodHub.decode(FoodHub.encode(models)))
        assertEquals(emptyList(), FoodHub.decode("nonsense"))
        assertEquals(emptyList(), FoodHub.decode("""[{"repo":"https://example.org/x"},{"bytes":4}]"""))
    }

    private val hub = listOf(HubFoodModel("GlucoseDao/big", 346_564_196, "cc-by-4.0"), HubFoodModel("GlucoseDao/fine", 88_469_765, "apache-2.0"),
        HubFoodModel("GlucoseDao/small"))
    private val qwen = FoodSource.online("openrouter.ai", "qwen/qwen4-35b-a3b")

    @Test
    fun `the lines are the phone's models, the service, then what could be downloaded`() {
        val rows = FoodChoice.rows(listOf(FoodChoice.OnPhone("m1", "fine", "GlucoseDao/fine"), FoodChoice.OnPhone("m2", "My own")), hub, qwen)
        assertEquals(listOf("phone:m1", "phone:m2", "online", "hub:GlucoseDao/big", "hub:GlucoseDao/small"), rows.map { it.key })
        assertEquals("on this phone", rows[0].detail)
        assertEquals("online, openrouter.ai", rows[2].detail)
        assertEquals(FoodChoice.State.TOO_LARGE, rows[3].state)
        assertEquals("331 MB · cc-by-4.0 · too large for this app, 200 MB at most", rows[3].detail)
        assertEquals("tap to download", rows[4].detail)
        assertEquals("84 MB · apache-2.0 · tap to download", FoodChoice.rows(emptyList(), hub, null)[1].detail)
    }

    @Test
    fun `with no key a downloaded model is the default, and a remembered choice wins while it can estimate`() {
        val onPhone = listOf(FoodChoice.OnPhone("m1", "fine", "GlucoseDao/fine"))
        assertEquals("phone:m1", FoodChoice.default(FoodChoice.rows(onPhone, hub, null), ""))
        assertEquals("phone:m1", FoodChoice.default(FoodChoice.rows(onPhone, hub, qwen), ""))
        assertEquals("online", FoodChoice.default(FoodChoice.rows(onPhone, hub, qwen), "online"))
        // The key was taken out since: the remembered service cannot estimate, the phone's model can.
        assertEquals("phone:m1", FoodChoice.default(FoodChoice.rows(onPhone, hub, null), "online"))
        assertEquals("online", FoodChoice.default(FoodChoice.rows(emptyList(), hub, qwen), "phone:gone"))
        // A model that is only published is never a default: nothing is downloaded unasked.
        assertNull(FoodChoice.default(FoodChoice.rows(emptyList(), hub, null), "hub:GlucoseDao/fine"))
    }

    /** gluco-astra, 2026-12-12: a tagged repository whose manifest was for another task was saved as an entry. */
    @Test
    fun `only a manifest for a food estimate from a photo with carbohydrates is a food model`() {
        val image = AnyManifest.ImageInput("pixel_values", 256, 224, true)
        fun values(vararg names: String) = AnyManifest.ValuesOutput("out", names.map { AnyManifest.Value(it, "g", 0f, 1000f) })
        fun manifest(task: String, input: AnyManifest.Input, output: AnyManifest.Output) = AnyManifest("model.onnx", task, "Apache-2.0", input, output, 1L)
        assertNull(FoodHub.problem(manifest("food-estimate", image, values("carbs_g", "fat_g"))))
        assertEquals("This is not a food model: its task is \"skin-check\".", FoodHub.problem(manifest("skin-check", image, values("carbs_g"))))
        assertEquals("This food model returns no carbohydrates.", FoodHub.problem(manifest("food-estimate", image, values("fat_g"))))
        assertEquals("This food model returns no carbohydrates.", FoodHub.problem(manifest("food-estimate", image, AnyManifest.EventsOutput("out", 0.5f, 3, "bite"))))
        assertEquals("This food model does not read a photo.",
            FoodHub.problem(manifest("food-estimate", AnyManifest.SensorsInput("x", listOf("accelerometer.x"), 50, 5, 60), values("carbs_g"))))
    }
}
