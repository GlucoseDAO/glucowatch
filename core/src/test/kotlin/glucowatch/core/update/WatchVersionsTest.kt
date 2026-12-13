package glucowatch.core.update

import glucowatch.core.update.WatchVersions.Installed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchVersionsTest {
    private fun report(vararg installed: Pair<String, Long>) =
        WatchVersions.describe(installed.associate { it.first to Installed(it.second) }, 40, "0.1.35")

    @Test fun sameAsThePhone() {
        val r = report(WatchVersions.APP to 40L, WatchVersions.FACE to 40L)
        assertEquals("Watch app 0.1.35 · face 0.1.35", r.text)
        assertNull(r.advice)
    }

    @Test fun anOlderWatchIsNamedAndAdvised() {
        val r = report(WatchVersions.APP to 39L, WatchVersions.FACE to 38L)
        assertEquals("Watch app 0.1.34 · face 0.1.33", r.text)
        assertEquals("The watch app and the face are older than this phone app (0.1.35). Update the watch.", r.advice)
    }

    @Test fun onlyThePackageThatIsBehindIsNamed() {
        assertEquals("The face is older than this phone app (0.1.35). Update the face.", report(WatchVersions.APP to 40L, WatchVersions.FACE to 39L).advice)
        assertEquals("The watch app is older than this phone app (0.1.35). Update the watch app.", report(WatchVersions.APP to 39L, WatchVersions.FACE to 40L).advice)
        assertEquals("The watch app is older than this phone app (0.1.35). Update the watch app.", report(WatchVersions.APP to 39L).advice)
    }

    @Test fun aNewerWatchReadsAsABuildNumberWithoutItsName() {
        val r = report(WatchVersions.APP to 57L, WatchVersions.FACE to 57L)
        assertEquals("Watch app build 57 · face build 57", r.text)
        assertEquals("Newer than this phone app (0.1.35). Update the phone app.", r.advice)
    }

    @Test fun theNameTheWatchSentIsShown() {
        val r = WatchVersions.describe(mapOf(WatchVersions.APP to Installed(57, "0.2.0"), WatchVersions.FACE to Installed(39, "")), 40, "0.1.35")
        assertEquals("Watch app 0.2.0 · face 0.1.34", r.text)
        assertEquals("The face is older than this phone app (0.1.35). Update the face.", r.advice)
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
        val installed = mapOf(WatchVersions.FACE to Installed(39), WatchVersions.APP to Installed(40, "0.1.35"))
        assertEquals(installed, WatchVersions.decode(WatchVersions.encode(installed)))
        assertEquals(emptyMap(), WatchVersions.decode(""))
        assertEquals(mapOf("a" to Installed(1), "c" to Installed(3, "x")), WatchVersions.decode("a=1;broken;=2;b=x;c=3=x"))
        assertEquals("a=1=0.1", WatchVersions.encode(mapOf("a" to Installed(1, "0|.=1;"))))
    }
}
