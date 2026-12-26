package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialFileLinkTest {
    private val lunch = TrialProtocol.parse("""{"title":"Lunch","x-previous":"9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d",
        "x-tracks":[{"track":"glucose"},{"track":"heart_rate","predict":false}],
        "x-models":[{"track":"glucose","name":"linear"}],
        "x-tasks":[{"id":"hunger","kind":"question","prompt":"How hungry are you?","answer":"scale","min":1,"max":5,"when":"guess"}]}""")

    @Test fun `a link gives back the same trial, with the same id`() {
        val link = TrialFileLink.link(lunch)!!
        assertTrue(link.startsWith("glucowatch://trial-file?f="))
        assertTrue(link.length < lunch.canonical().length, "deflated: ${link.length} against ${lunch.canonical().length}")
        val back = TrialFileLink.parse("  $link\n")!!
        assertEquals(lunch, back)
        assertEquals(lunch.id, back.id)
    }

    @Test fun `other text is not a trial-file link, and an invitation is not one either`() {
        assertNull(TrialFileLink.parse("hello"))
        assertNull(TrialFileLink.parse("glucowatch://trial?s=https%3A%2F%2Fexample.org&t=abcdefabcdef"))
    }

    @Test fun `a damaged or cut link says so`() {
        val link = TrialFileLink.link(lunch)!!
        assertFailsWith<BadTrial> { TrialFileLink.parse(link.dropLast(20)) }
        assertFailsWith<BadTrial> { TrialFileLink.parse("glucowatch://trial-file?f=!!!") }
        assertFailsWith<BadTrial> { TrialFileLink.parse("glucowatch://trial-file?x=1") }
    }

    @Test fun `a file too long for a readable code gets no link`() {
        val random = java.util.Random(1)
        val long = lunch.copy(summary = (1..4000).joinToString("") { "abcdefghijklmnopqrstuvwxyz"[random.nextInt(26)].toString() })
        assertNull(TrialFileLink.link(long))
    }
}
