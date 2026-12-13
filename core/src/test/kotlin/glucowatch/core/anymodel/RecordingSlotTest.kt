package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordingSlotTest {
    private val slot = RecordingSlot<List<Int>>()

    @Test fun `a slow video that finishes after a newer live recording changes neither the recording nor its source`() {
        val video = slot.begin()                       // video A starts decoding
        val live = slot.begin()                        // the person starts recording B
        assertTrue(slot.put(live, listOf(2, 2), "a camera recording"))   // B is stopped
        assertFalse(slot.put(video, listOf(1), "a video"))               // A finishes late
        assertEquals(listOf(2, 2), slot.recording)     // Run model sees B
        assertEquals("a camera recording", slot.source)
        assertFalse(slot.current(video))
    }

    @Test fun `a slow video that finishes while the newer recording is still running is not held`() {
        val video = slot.begin()
        val live = slot.begin()
        assertFalse(slot.put(video, listOf(1), "a video"))
        assertNull(slot.recording)
        assertTrue(slot.put(live, listOf(2), "a camera recording"))
        assertEquals(listOf(2), slot.recording)
    }

    @Test fun `the latest start is held, with its source`() {
        val video = slot.begin()
        assertTrue(slot.put(video, listOf(1), "a video"))
        assertEquals(listOf(1), slot.recording)
        assertEquals("a video", slot.source)
    }

    @Test fun `a new start drops what was held`() {
        slot.put(slot.begin(), listOf(1), "a video")
        slot.begin()
        assertNull(slot.recording)
        assertEquals("", slot.source)
    }

    @Test fun `after a clear nothing on its way is taken`() {
        val video = slot.begin()
        slot.clear()
        assertFalse(slot.put(video, listOf(1), "a video"))
        assertNull(slot.recording)
    }
}
