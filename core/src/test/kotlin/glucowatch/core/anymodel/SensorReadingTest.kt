package glucowatch.core.anymodel

import glucowatch.core.anymodel.AnyManifest.Quality
import glucowatch.core.store.ModelResults
import glucowatch.core.store.StoreTracks
import glucowatch.core.store.TrackStore
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SensorReadingTest {
    private val live = Quality("quality", 0.7f, 0.4f)
    private val beats = SensorPrep.Summary(count = 34, meanIntervalS = 0.9, spread = 0.05)
    private val retry = "Record again."
    private val at = 1_700_000_000_000L

    private fun text(score: Float?, quality: Quality? = live, summary: SensorPrep.Summary = beats, event: String = "beat") =
        SensorReading.text(quality, score, event, summary, retry, from = "From the camera.")

    private fun keep(score: Float?, quality: Quality? = live) = SensorReading.keep(quality, score, "beat", beats, listOf(10, 37, 64), at)

    /** What the screen does with a result: nothing at all when [SensorReading.keep] says null. */
    private fun store(folder: Path, score: Float?, quality: Quality? = live) = TrackStore.open(folder).let { store ->
        keep(score, quality)?.let { ModelResults.keep(store, "finger", at, it.values, details = if (it.events != null) "{\"events\":${it.events}}" else "{\"trusted\":false}") }
    }

    private fun kept(folder: Path): Map<String, List<String?>> = TrackStore.open(folder).let { store ->
        val tracks = StoreTracks(store, store.refresh(), setOf(ModelResults.BODY))
        listOf("model_value", "model_result").associateWith { signal -> tracks.read(signal, 0, Long.MAX_VALUE).rows.map { it.label } }
    }

    @Test fun `an uncertain recording says so and leaves the store as it was after reopening`() {
        val folder = Files.createTempDirectory("uncertain")
        store(folder, 0.9f)
        val before = kept(folder)
        assertEquals(5, before.getValue("model_value").size)

        assertNull(keep(0.56f))
        store(folder, 0.56f)
        assertEquals(before, kept(folder))
        assertEquals("Uncertain: about 67 bpm\nQuality: 0.56 of 1 · below the 0.70 this model needs to count it. Not saved. Record again.", text(0.56f))
    }

    @Test fun `an uncertain recording into an empty store writes no track`() {
        val folder = Files.createTempDirectory("uncertain-empty")
        store(folder, 0.56f)
        assertEquals(mapOf("model_value" to emptyList(), "model_result" to emptyList<String?>()), kept(folder))
    }

    @Test fun `the two thresholds belong to the better grade`() {
        assertTrue(text(0.7f).startsWith("Heart rate: 67 bpm\nQuality: 0.70 of 1 · clear enough to count (this model needs 0.70)\nFrom the camera."))
        assertNotNull(keep(0.7f)!!.earlier)
        assertTrue(text(0.4f).startsWith("Uncertain: about 67 bpm\nQuality: 0.40 of 1"))
        assertNull(keep(0.4f))
    }

    @Test fun `a score that rounds to the threshold is written so that it reads below it`() {
        assertEquals("0.699" to "0.700", SensorReading.apart(0.699f, 0.7f))
        assertTrue("Quality: 0.699 of 1 · below the 0.700 this model needs" in text(0.699f))
        assertEquals("0.69" to "0.70", SensorReading.apart(0.69f, 0.7f))
        val (got, needed) = SensorReading.apart(Math.nextDown(0.7f), 0.7f)
        assertTrue(got != needed && needed == "0.7", "$got $needed")
    }

    @Test fun `below show_from only the quality is kept and no result is shown`() {
        assertEquals("The recording was not clear enough to count (quality 0.39). Record again.", text(0.39f))
        val unclear = keep(0.39f)!!
        assertNull(unclear.earlier); assertNull(unclear.events)
        assertEquals(listOf("quality"), unclear.values.map { it.first })
    }

    @Test fun `a missing or non-finite score is unclear and names no number`() {
        for (score in listOf(null, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals("The recording was not clear enough to count. Record again.", text(score))
            val unclear = keep(score)!!
            assertNull(unclear.earlier); assertTrue(unclear.values.isEmpty()); assertNull(unclear.events)
        }
    }

    @Test fun `a manifest without show_from has no uncertain band`() {
        val legacy = Quality("quality", 0.7f)
        assertEquals("The recording was not clear enough to count (quality 0.56). Record again.", text(0.56f, legacy))
        assertNotNull(keep(0.56f, legacy))
        assertNull(keep(0.56f, legacy)!!.earlier)
    }

    @Test fun `a model that scores nothing is trusted and shows no quality line`() {
        assertTrue(text(null, quality = null).startsWith("Heart rate: 67 bpm\nFrom the camera.\n\n34 beats"))
        val all = keep(null, quality = null)!!
        assertEquals("$at,34,0.9,0.05", all.earlier)
        assertEquals(listOf("beats", "beat_time_s", "heart_rate_bpm", "beat_time_spread"), all.values.map { it.first })
        assertEquals(listOf(10, 37, 64), all.events)
    }

    @Test fun `an uncertain lone beat has no interval to estimate from and asks for another recording`() {
        val lone = SensorPrep.Summary(count = 1, meanIntervalS = null, spread = null)
        assertEquals("The recording was not clear enough to count (quality 0.56). Record again.", text(0.56f, summary = lone))
        assertNull(SensorReading.keep(live, 0.56f, "beat", lone, listOf(10), at))
    }

    @Test fun `uncertain steps are counted in words that agree`() {
        assertTrue(text(0.56f, summary = SensorPrep.Summary(1, null, null), event = "step").startsWith("Uncertain: about 1 step\n"))
        assertTrue(text(0.56f, summary = SensorPrep.Summary(12, 0.6, 0.1), event = "step").startsWith("Uncertain: about 12 steps\n"))
        assertFalse("Uncertain" in text(0.56f, summary = SensorPrep.Summary(0, null, null), event = "step"))
    }
}
