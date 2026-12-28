package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnedViewTest {
    private var selected = "A"
    private val view = OwnedView<String, List<Int>> { selected }

    @Test fun `after a switch nothing of the old account is shown, and its settings do not reach the new one`() {
        assertTrue(view.main("A", "a")); assertTrue(view.side("A", listOf(45)))
        assertEquals("a" to listOf(45), view.now())
        selected = "B"
        assertNull(view.now(), "a tap right after the switch draws nothing of A")
        assertTrue(view.main("B", "b"))
        assertEquals("b" to null, view.now(), "B's lookup is slow: A's ratio is not shown meanwhile")
        assertTrue(view.lacksSide)
        assertTrue(view.side("B", emptyList()))
        assertEquals("b" to emptyList<Int>(), view.now(), "B has none, and that is an answer")
        assertFalse(view.lacksSide)
    }

    @Test fun `an answer for the account before the switch is dropped, whichever part it is`() {
        view.main("A", "a"); selected = "B"; view.main("B", "b")
        assertFalse(view.side("A", listOf(45))); assertFalse(view.main("A", "late"))
        assertEquals("b" to null, view.now())
    }

    @Test fun `switching there and back asks again`() {
        view.main("A", "a"); view.side("A", listOf(45)); selected = "B"; view.now(); selected = "A"
        assertNull(view.now()); assertTrue(view.lacksSide)
    }
}
