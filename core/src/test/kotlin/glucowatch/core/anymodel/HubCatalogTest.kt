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

    private val photo = """{"file":"food.onnx","task":"food-estimate","licence":"MIT",
        "input":{"kind":"image","tensor":"pixels","resize_short":256,"crop":224,"interpolation":"bilinear","range":"0..1"},
        "output":{"kind":"values","tensor":"out","values":[{"name":"carbs_g","unit":"g","low":0,"high":1000}]}}"""

    @Test fun `only a model whose manifest this app can run is offered, sized by the graph it names`() {
        val page = """{"id":"GlucoseDao/food","sha":"${"b".repeat(40)}","siblings":[{"rfilename":"anymodel.json","size":600},
            {"rfilename":"food.onnx","size":88000000},{"rfilename":"other.onnx","size":5}]}"""
        assertEquals("https://huggingface.co/GlucoseDao/food/resolve/${"b".repeat(40)}/anymodel.json", HubCatalog.manifestUrl(page))
        assertEquals(HubChoice("GlucoseDao/food", 88_000_000), HubCatalog.runnable(page, photo))
        val sensor = photo.replace("\"kind\":\"image\"", "\"kind\":\"window\"")
        assertNull(HubCatalog.runnable(page, sensor))
        assertNull(HubCatalog.runnable(page, photo.replace("food.onnx", "missing.onnx")))
        assertNull(HubCatalog.runnable(page, photo.replace("\"licence\":\"MIT\"", "\"licence\":\"MIT\",\"max_bytes\":1000")))
        assertNull(HubCatalog.runnable(page, "not json"))
        assertNull(HubCatalog.manifestUrl("""{"id":"GlucoseDao/food","sha":"short"}"""))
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

    // Copies of the shapes GlucoseDao publishes (2026-12-16), cut to what the app reads.
    private val faceAge = """{"file":"faceage_dinov3.onnx","task":"face-age","licence":"other",
        "input":{"kind":"image","tensor":"pixels","resize_short":345,"crop":224,"interpolation":"bilinear","range":"0..1","camera":"front"},
        "output":{"kind":"values","tensor":"age_years","values":[{"name":"face_age","unit":"years","low":0,"high":100}]}}"""
    private val window = """{"file":"activity.onnx","task":"activity","licence":"CC-BY-4.0",
        "input":{"kind":"window","tensor":"window","samples":200,"rate_hz":20,"channels":[{"name":"ax","unit":"m/s2"}]},
        "output":{"kind":"values","tensor":"probs","values":[{"name":"eating","unit":"1","low":0,"high":1}]}}"""
    private val faceVideo = """{"file":"model.onnx","task":"heart-rate-face","licence":"MIT",
        "input":{"kind":"face_video","camera":"front","tensor":"x","crop_px":36,"rate_hz":30,"seconds":30},
        "output":{"kind":"series","tensor":"y","per":"frame"},"quality":{"tensor":"quality","min":0.7}}"""
    private val finger = """{"file":"finger_hr.onnx","task":"heart-rate-finger","licence":"CC-BY-4.0",
        "input":{"kind":"camera","camera":"rear","torch":true,"tensor":"ppg","channels":["red_mean"],"rate_hz":30,"min_seconds":10,"max_seconds":60},
        "output":{"kind":"events","tensor":"beat","threshold":0.5,"min_gap_samples":10,"event":"beat"},
        "quality":{"tensor":"quality","min":0.7,"show_from":0.4}}"""

    private fun page(id: String, file: String, size: Long, summary: String? = null, position: Int? = null) =
        """{"id":"$id","sha":"${"c".repeat(40)}","cardData":{${listOfNotNull(summary?.let { "\"summary\":\"$it\"" },
            position?.let { "\"glucosuite\":{\"position\":$it}" }).joinToString(",")}},
            "siblings":[{"rfilename":"anymodel.json","size":500},{"rfilename":"$file","size":$size}]}"""

    @Test fun `a face model is in the catalogue and in the form's list, with its card's summary`() {
        val detail = page("GlucoseDao/face-age-dinov3", "faceage_dinov3.onnx", 111_369_831, "How old a face looks, from one selfie.", 10)
        assertEquals(HubChoice("GlucoseDao/face-age-dinov3", 111_369_831), HubCatalog.runnable(detail, faceAge))
        val entry = HubCatalog.entry("GlucoseDao/face-age-dinov3", detail, faceAge)
        assertEquals(HubEntry("GlucoseDao/face-age-dinov3", "How old a face looks, from one selfie.", 111_369_831, "", 10), entry)
        assertEquals("111 MB", entry.size)
        // Without a card summary the manifest says what goes in and comes out.
        assertEquals("A selfie in, face age out", HubCatalog.entry("GlucoseDao/f", page("GlucoseDao/f", "faceage_dinov3.onnx", 5), faceAge).summary)
        assertEquals("A fingertip on the rear camera in, beats out", HubCatalog.entry("GlucoseDao/h", page("GlucoseDao/h", "finger_hr.onnx", 5), finger).summary)
    }

    @Test fun `a model the phone cannot run yet is listed with the reason, not dropped`() {
        val watch = HubCatalog.entry("GlucoseDao/watch-activity-wisdm", page("GlucoseDao/watch-activity-wisdm", "activity.onnx", 130_654), window)
        assertEquals(false, watch.runsHere)
        assertEquals("Reads a watch's motion sensors: not in the app yet", watch.why)
        assertEquals(130_654, watch.bytes)
        assertEquals("under 1 MB", watch.size)
        assertEquals("Needs a selfie video: not in the app yet",
            HubCatalog.entry("GlucoseDao/selfie", page("GlucoseDao/selfie", "model.onnx", 2_487_146), faceVideo).why)
        assertEquals("Its anymodel.json could not be read", HubCatalog.entry("GlucoseDao/x", page("GlucoseDao/x", "a.onnx", 5), null).why)
        assertEquals("Its graph faceage_dinov3.onnx is not at the top of the repository",
            HubCatalog.entry("GlucoseDao/x", page("GlucoseDao/x", "other.onnx", 5), faceAge).why)
        assertEquals("Too large for the phone: the app runs up to 200 MB",
            HubCatalog.entry("GlucoseDao/x", page("GlucoseDao/x", "faceage_dinov3.onnx", HubCatalog.MAX_BYTES + 1), faceAge).why)
        assert(HubCatalog.entry("GlucoseDao/x", page("GlucoseDao/x", "a.onnx", 5), "{}").why.startsWith("The app cannot read its anymodel.json"))
    }

    @Test fun `the catalogue lists what runs first, in the organisation's order, and survives being kept`() {
        val list = listOf(HubEntry("GlucoseDao/b", "", 1, "not yet", 1), HubEntry("GlucoseDao/z", "", 1, "", 2),
            HubEntry("GlucoseDao/a", "", 1), HubEntry("GlucoseDao/y", "s", null, "", 1), HubEntry("GlucoseDao/y", "dup", 1))
        val sorted = HubCatalog.sorted(list)
        assertEquals(listOf("GlucoseDao/y", "GlucoseDao/z", "GlucoseDao/a", "GlucoseDao/b"), sorted.map { it.repo })
        assertEquals(sorted, HubCatalog.decode(HubCatalog.encode(sorted)))
        assertEquals(emptyList(), HubCatalog.decode("not json"))
        assertEquals(emptyList(), HubCatalog.decode("""[{"repo":"no-owner"},{"repo":"a/../b"}]"""))
    }

    @Test fun `two face models are told apart by what the cards say they are built on and how well they did`() {
        val detail = """{"id":"GlucoseDao/face-age-dinov3","sha":"${"c".repeat(40)}","cardData":{"summary":"How old a face looks.",
            "glucosuite":{"position":10,"backbone":"A small ConvNeXt network","accuracy":"4.5 years off on average"}},
            "siblings":[{"rfilename":"anymodel.json","size":500},{"rfilename":"faceage_dinov3.onnx","size":111369831}]}"""
        val entry = HubCatalog.entry("GlucoseDao/face-age-dinov3", detail, faceAge)
        assertEquals("A small ConvNeXt network", entry.backbone)
        assertEquals("A small ConvNeXt network · 4.5 years off on average", entry.detail)
        assertEquals(listOf(entry), HubCatalog.decode(HubCatalog.encode(listOf(entry))))
        // A card without the two fields keeps an empty detail line.
        assertEquals("", HubCatalog.entry("GlucoseDao/face-age-dinov3", page("GlucoseDao/face-age-dinov3", "faceage_dinov3.onnx", 111_369_831), faceAge).detail)
    }
}
