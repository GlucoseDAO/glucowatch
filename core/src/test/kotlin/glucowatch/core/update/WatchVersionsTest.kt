package glucowatch.core.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchVersionsTest {
    private fun report(vararg installed: Pair<String, Long>) = WatchVersions.describe(mapOf(*installed), 40, "0.1.35")

    @Test fun sameAsThePhone() {
        val r = report(WatchVersions.APP to 40L, WatchVersions.FACE to 40L)
        assertEquals("Watch app 0.1.35 · face 0.1.35", r.text)
        assertNull(r.advice)
    }

    @Test fun anOlderWatchIsNamedAndAdvised() {
        val r = report(WatchVersions.APP to 39L, WatchVersions.FACE to 38L)
        assertEquals("Watch app 0.1.34 · face 0.1.33", r.text)
        assertEquals("Older than this phone app (0.1.35). Update the watch.", r.advice)
    }

    @Test fun anOlderFaceAloneIsAdvised() {
        assertEquals("Older than this phone app (0.1.35). Update the watch.", report(WatchVersions.APP to 40L, WatchVersions.FACE to 39L).advice)
    }

    @Test fun aNewerWatchReadsAsABuildNumber() {
        val r = report(WatchVersions.APP to 57L, WatchVersions.FACE to 57L)
        assertEquals("Watch app build 57 · face build 57", r.text)
        assertEquals("Newer than this phone app (0.1.35). Update the phone app.", r.advice)
    }

    @Test fun noFace() {
        val r = report(WatchVersions.APP to 40L)
        assertEquals("Watch app 0.1.35 · face not installed", r.text)
        assertNull(r.advice)
    }

    @Test fun thePhonesOwnNameWinsOverTheList() {
        assertEquals("9.9", WatchVersions.name(39, 39, "9.9"))
    }

    @Test fun roundTrip() {
        val installed = mapOf(WatchVersions.FACE to 39L, WatchVersions.APP to 40L)
        assertEquals(installed, WatchVersions.decode(WatchVersions.encode(installed)))
        assertEquals(emptyMap(), WatchVersions.decode(""))
        assertEquals(mapOf("a" to 1L), WatchVersions.decode("a=1;broken;=2;b=x"))
    }
}
