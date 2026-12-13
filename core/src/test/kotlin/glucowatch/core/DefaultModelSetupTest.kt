package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DefaultModelSetupTest {
    @Test fun `a download keeps its ticket until any later choice`() {
        val clock = ChoiceClock()
        val download = clock.moved()
        assertTrue(clock.current(download))
        clock.moved() // the person stops it, or picks another model
        assertFalse(clock.current(download))
    }

    @Test fun `a stopped download stays outdated when a new one starts`() {
        val clock = ChoiceClock()
        val first = clock.moved()
        clock.moved()
        val second = clock.moved()
        assertFalse(clock.current(first))
        assertTrue(clock.current(second))
    }

    @Test fun `nothing here asks for the whole file, some bytes ask for the rest`() {
        assertNull(ResumableDownload.range(0))
        assertEquals("bytes=1048576-", ResumableDownload.range(1_048_576))
    }

    @Test fun `a partial answer from where the file stops is appended, with the whole size`() {
        val answer = ResumableDownload.answer(206, 1000, "bytes 1000-26323838/26323839", 26_322_839)
        assertEquals(ResumableDownload.Answer(ResumableDownload.Step.APPEND, 26_323_839), answer)
    }

    @Test fun `a partial answer with no stated total counts from its length`() {
        assertEquals(ResumableDownload.Answer(ResumableDownload.Step.APPEND, 5000),
            ResumableDownload.answer(206, 1000, "bytes 1000-4999/*", 4000))
    }

    @Test fun `a partial answer from another place is refused`() {
        assertFailsWith<IllegalStateException> { ResumableDownload.answer(206, 1000, "bytes 0-4999/5000", 5000) }
        assertFailsWith<IllegalStateException> { ResumableDownload.answer(206, 1000, null, 4000) }
        assertFailsWith<IllegalStateException> { ResumableDownload.answer(206, 0, "bytes 0-4999/5000", 5000) }
    }

    @Test fun `a server that ignores the range sends the whole file again`() {
        assertEquals(ResumableDownload.Answer(ResumableDownload.Step.RESTART, 5000), ResumableDownload.answer(200, 1000, null, 5000))
        assertEquals(ResumableDownload.Answer(ResumableDownload.Step.RESTART, null), ResumableDownload.answer(200, 0, null, -1))
    }

    @Test fun `a range the server cannot serve drops the bytes and asks again`() {
        assertEquals(ResumableDownload.Step.AGAIN, ResumableDownload.answer(416, 1000, "bytes */500", 0).step)
        assertFailsWith<IllegalStateException> { ResumableDownload.answer(416, 0, null, 0) }
    }

    @Test fun `any other status is an error that names it`() {
        assertEquals("Hugging Face returned HTTP 503", assertFailsWith<IllegalStateException> { ResumableDownload.answer(503, 0, null, -1) }.message)
    }

    @Test fun `the Hub's file list gives each size, and the checksum of a large file`() {
        val json = """{"sha":"cfdc91eae5ab1d6543ef25361e5d687856a82abc","siblings":[
            {"rfilename":"decode.onnx","blobId":"678c","size":26323839,"lfs":{"sha256":"37EE6E27f746166297ad885012ede885ae55e7941a1f147dd4eb14d32c44c857","size":26323839}},
            {"rfilename":"onnx_meta.json","blobId":"ea53","size":8714},
            {"rfilename":"no-size.bin"},
            {"rfilename":"bad.onnx","size":12,"lfs":{"sha256":"not-a-digest"}}]}"""
        val blobs = HuggingFaceModel.parseBlobs(json)
        assertEquals(HuggingFaceModel.Companion.Blob(26_323_839, "37ee6e27f746166297ad885012ede885ae55e7941a1f147dd4eb14d32c44c857"), blobs["decode.onnx"])
        assertEquals(HuggingFaceModel.Companion.Blob(8714, null), blobs["onnx_meta.json"])
        assertFalse("no-size.bin" in blobs)
        assertNull(blobs.getValue("bad.onnx").sha256)
        assertTrue(HuggingFaceModel.parseBlobs("{}").isEmpty())
    }

    @Test fun `the file list with sizes is the pinned listing with blobs asked for`() {
        assertEquals("https://huggingface.co/api/models/owner/model/revision/main?blobs=true", HuggingFaceModel("owner/model").blobsUrl)
    }

    @Test fun `the built-in line is named as the simple one beside the chart, a model by its name`() {
        assertEquals("Linear trend (simple)", ForecastReviewer.chartName(ForecastReviewer.title("linear")))
        assertEquals("KronLSTM R.80", ForecastReviewer.chartName(HuggingFaceModel.choiceLabel(HuggingFaceModel.DEFAULT_GLUCOSE_DAO)))
        assertEquals("Imported model", ForecastReviewer.chartName("Imported model"))
    }
}
