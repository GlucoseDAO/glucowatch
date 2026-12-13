package glucowatch.core.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WatchReleaseTest {
    private val app = WatchReleasePlan.APP
    private val face = WatchReleasePlan.FACE

    private fun answer(tag: String = "v0.1.33", draft: Boolean = false, pre: Boolean = false,
                       names: List<String> = listOf("glucowatch-0.1.33.apk", "glucowatch-full-0.1.33.apk", "glucowatch-watchface-0.1.33.apk", "SHA256SUMS"),
                       host: String = "https://github.com/GlucoseDAO/glucowatch/releases/download/v0.1.33") = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre,"html_url":"https://example.org",
         "assets":[${names.joinToString(",") { """{"name":"$it","size":${if (it.contains("full")) 2536966 else 373502},"browser_download_url":"$host/$it"}""" }}]}
    """.trimIndent()

    @Test fun `a published release is read with its files and sizes`() {
        val release = PublishedRelease.parse(answer())
        assertEquals("0.1.33", release.version)
        assertEquals(2536966, release.asset("glucowatch-full-0.1.33.apk")!!.size)
        assertEquals("0.1.33", PublishedRelease.parse(answer(tag = "full-v0.1.33")).version)
    }

    @Test fun `a draft a pre-release and an unreadable answer are refused with a reason`() {
        assertEquals("The latest release is not published", assertFailsWith<IllegalArgumentException> { PublishedRelease.parse(answer(draft = true)) }.message)
        assertEquals("The latest release is not published", assertFailsWith<IllegalArgumentException> { PublishedRelease.parse(answer(pre = true)) }.message)
        assertEquals("GitHub's answer could not be read", assertFailsWith<IllegalArgumentException> { PublishedRelease.parse("<html>rate limit</html>") }.message)
        assertEquals("GitHub's answer names no release", assertFailsWith<IllegalArgumentException> { PublishedRelease.parse("""{"message":"Not Found"}""") }.message)
        assertTrue(assertFailsWith<IllegalArgumentException> { PublishedRelease.parse(answer(tag = "nightly")) }.message!!.contains("no version"))
    }

    @Test fun `versions compare by their numbers`() {
        assertTrue(WatchReleasePlan.compare("0.1.33", "0.1.32") > 0)
        assertTrue(WatchReleasePlan.compare("0.1.100", "0.1.33") > 0)
        assertTrue(WatchReleasePlan.compare("0.1.20.04", "0.1.20") > 0)
        assertEquals(0, WatchReleasePlan.compare("0.1.33", "0.1.33.0"))
        assertTrue(WatchReleasePlan.compare("0.1.33", "dev") > 0)
        assertEquals(null, WatchReleasePlan.numbers("0.1.x"))
    }

    @Test fun `the app and an installed face are taken together, the app first`() {
        val plan = WatchReleasePlan.plan(PublishedRelease.parse(answer()), mapOf(face to "0.1.32", app to "0.1.32"))
        assertIs<WatchPlan.Update>(plan)
        assertEquals(listOf(app, face), plan.downloads.map { it.packageName })
        assertEquals("glucowatch-full-0.1.33.apk", plan.downloads[0].asset.name)
        assertEquals("App + face", plan.contents)
        assertEquals("2.9 MB", WatchReleasePlan.megabytes(plan.bytes))
    }

    @Test fun `a face that is not installed is never added`() {
        val plan = WatchReleasePlan.plan(PublishedRelease.parse(answer()), mapOf(app to "0.1.32"))
        assertIs<WatchPlan.Update>(plan)
        assertEquals(listOf(app), plan.downloads.map { it.packageName })
        assertEquals("App", plan.contents)
    }

    @Test fun `an older face beside a current app is updated alone`() {
        val plan = WatchReleasePlan.plan(PublishedRelease.parse(answer()), mapOf(app to "0.1.33", face to "0.1.31"))
        assertIs<WatchPlan.Update>(plan)
        assertEquals("Face", plan.contents)
    }

    @Test fun `the same or a newer installed version is up to date`() {
        val release = PublishedRelease.parse(answer())
        assertEquals(WatchPlan.UpToDate("0.1.33"), WatchReleasePlan.plan(release, mapOf(app to "0.1.33", face to "0.1.33")))
        assertEquals(WatchPlan.UpToDate("0.1.34"), WatchReleasePlan.plan(release, mapOf(app to "0.1.34")))
    }

    @Test fun `a release without the full watch app or with an unsafe address cannot be taken`() {
        val free = WatchReleasePlan.plan(PublishedRelease.parse(answer(names = listOf("glucowatch-0.1.33.apk", "glucowatch-watchface-0.1.33.apk"))), mapOf(app to "0.1.32"))
        assertIs<WatchPlan.Unusable>(free)
        assertTrue(free.reason.contains("glucowatch-full-0.1.33.apk"))
        // The free watch app of the same release is never a stand-in for the full one.
        val plain = WatchReleasePlan.plan(PublishedRelease.parse(answer(host = "http://example.org")), mapOf(app to "0.1.32"))
        assertIs<WatchPlan.Unusable>(plain)
        assertIs<WatchPlan.Unusable>(WatchReleasePlan.plan(PublishedRelease.parse(answer()), emptyMap()))
    }

    @Test fun `a tap goes on only for the packages the screen showed`() {
        assertTrue(WatchReleasePlan.sameOffer(listOf("$app-38", "$face-38"), listOf("$face-38", "$app-38")))
        assertFalse(WatchReleasePlan.sameOffer(listOf("$app-38", "$face-38"), listOf("$app-38")))            // a file went
        assertFalse(WatchReleasePlan.sameOffer(listOf("$app-38"), listOf("$app-39")))                          // replaced
        assertFalse(WatchReleasePlan.sameOffer(listOf("$app-38"), emptyList()))                                // withdrawn
        assertFalse(WatchReleasePlan.sameOffer(emptyList(), emptyList()))                                      // nothing shown
    }

    @Test fun `an unknown size is not shown as zero megabytes`() {
        assertEquals("", WatchReleasePlan.megabytes(0))
    }
}
