package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HubCatalogTest {
    private fun model(id: String, vararg files: String, private: Boolean = false) =
        """{"id":"$id","private":$private,"sha":"${"a".repeat(40)}","siblings":[${files.joinToString(",") { """{"rfilename":"$it"}""" }}]}"""

    private fun detail(id: String, vararg files: Pair<String, Long>) =
        """{"id":"$id","siblings":[${files.joinToString(",") { """{"rfilename":"${it.first}","size":${it.second}}""" }}]}"""

    @Test fun `only public repositories of the organisation with anymodel json at the top are candidates`() {
        val listing = "[" + listOf(
            model("GlucoseDao/food-small", "anymodel.json", "food.onnx"),
            model("GlucoseDao/forecast", "onnx_meta.json", "model.onnx"),
            model("GlucoseDao/nested", "onnx/anymodel.json", "onnx/stream.onnx"),
            model("GlucoseDao/hidden", "anymodel.json", "a.onnx", private = true),
            model("Someone/else", "anymodel.json", "a.onnx"),
            model("GlucoseDao/bad name", "anymodel.json", "a.onnx"),
        ).joinToString(",") + "]"
        assertEquals(listOf("GlucoseDao/food-small"), HubCatalog.candidates(listing))
        assertEquals(emptyList(), HubCatalog.candidates("[]"))
    }

    @Test fun `a choice needs one graph at the top within the size limit`() {
        val fits = detail("GlucoseDao/food-small", "anymodel.json" to 672, "food.onnx" to 88_454_657, "reference.png" to 411_108)
        assertEquals(HubChoice("GlucoseDao/food-small", 88_454_657), HubCatalog.choice(fits))
        assertEquals("food-small · 88 MB", HubCatalog.choice(fits)?.label)
        assertEquals(HubCatalog.MAX_BYTES, HubCatalog.choice(detail("GlucoseDao/edge", "anymodel.json" to 1, "a.onnx" to HubCatalog.MAX_BYTES))?.bytes)
        assertNull(HubCatalog.choice(detail("GlucoseDao/large", "anymodel.json" to 1, "a.onnx" to HubCatalog.MAX_BYTES + 1)))
        // The largest graph decides: a small one beside a large one does not make the repository fit.
        assertNull(HubCatalog.choice(detail("GlucoseDao/two", "anymodel.json" to 1, "a.onnx" to 5, "b.onnx" to HubCatalog.MAX_BYTES + 1)))
        assertNull(HubCatalog.choice(detail("GlucoseDao/nested", "anymodel.json" to 1, "onnx/a.onnx" to 5)))
        assertNull(HubCatalog.choice(detail("GlucoseDao/none", "anymodel.json" to 1, "README.md" to 5)))
        assertNull(HubCatalog.choice(detail("GlucoseDao/nomanifest", "a.onnx" to 5)))
        // A listing without sizes cannot be judged.
        assertNull(HubCatalog.choice("""{"id":"GlucoseDao/x","siblings":[{"rfilename":"anymodel.json"},{"rfilename":"a.onnx"}]}"""))
    }
}
