package glucowatch.core

import glucowatch.core.link.WatchAnswer
import kotlin.test.*

class WatchAnswerTest {
    @Test fun aCurrentReadingIsSentAtOnceAndAnOldOneIsNot() {
        val now = 1_000_000_000L
        assertTrue(WatchAnswer.fromHeld(now - 20_000, now)); assertTrue(WatchAnswer.fromHeld(now - 240_000, now))
        assertFalse(WatchAnswer.fromHeld(now - 300_000, now)); assertFalse(WatchAnswer.fromHeld(null, now))
        assertFalse(WatchAnswer.fromHeld(now + 600_000, now))
    }
    @Test fun everyWaitEndsWellBeforeTheWatchGivesUp() {
        assertTrue(WatchAnswer.FETCH_UNTIL_MS < WatchAnswer.FORECAST_UNTIL_MS); assertTrue(WatchAnswer.FORECAST_UNTIL_MS <= 30_000)
    }
    @Test fun theLogSaysWhereTheTimeWent() {
        assertEquals("request read 1 s; answer ready 3 s; from held readings", WatchAnswer.steps(0, 1_200, 3_900, true, false, true))
        val slow = WatchAnswer.steps(0, 0, 25_000, false, false, false)
        assertEquals("request read 0 s; answer ready 25 s; the fetch was not done; the forecast was not done", slow)
        assertFalse(',' in slow)
    }
}

class WatchAnswerSwitchTest {
    @Test fun aSourceSwitchedDuringASlowForecastSendsNothingOfTheOldOne() {
        var account = "A"; val forecasting = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        val answer = java.util.concurrent.CompletableFuture.supplyAsync {
            WatchAnswer.consistent({ account }, { account }) { state, forecast ->
                if (forecast) { forecasting.countDown(); release.await() }
                state to forecast
            }
        }
        assertTrue(forecasting.await(5, java.util.concurrent.TimeUnit.SECONDS)); account = "B"; release.countDown()
        assertEquals("B" to false, answer.get(5, java.util.concurrent.TimeUnit.SECONDS))
    }
    @Test fun aSourceThatKeepsChangingGetsNoAnswerRatherThanAMixedOne() {
        var n = 0; assertFails { WatchAnswer.consistent({ n++ }, { n }) { s, _ -> s } }
    }
}

class WatchWorkTest {
    private class Holds { val log = java.util.concurrent.CopyOnWriteArrayList<String>()
        fun hold() = object : glucowatch.core.link.WatchWork.Hold { override fun renew() { log += "renew" }; override fun release() { log += "release" } } }
    private fun java.util.concurrent.CountDownLatch.soon() = await(5, java.util.concurrent.TimeUnit.SECONDS)

    @Test fun aBlockedWarningDoesNotKeepTheNextFetchWaiting() {
        val work = glucowatch.core.link.WatchWork(Holds()::hold); val warning = java.util.concurrent.CountDownLatch(1); val free = java.util.concurrent.CountDownLatch(1)
        work.start({}, { warning.countDown(); free.await() }).answered(); assertTrue(warning.soon())
        val fetched = java.util.concurrent.CountDownLatch(1); val warned = java.util.concurrent.CountDownLatch(1)
        work.start({ fetched.countDown() }, { warned.countDown() }).answered()
        assertTrue(fetched.soon(), "the second fetch runs while the first warning is stuck"); assertEquals(1, warned.count)
        free.countDown(); assertTrue(warned.soon(), "and its warning follows")
    }
    @Test fun theWarningWaitsForTheAnswerAndTheFetchAndSurvivesAFailedFetch() {
        val work = glucowatch.core.link.WatchWork(Holds()::hold); val order = java.util.concurrent.CopyOnWriteArrayList<String>(); val done = java.util.concurrent.CountDownLatch(1)
        val round = work.start({ order += "fetch"; error("no network") }, { order += "warn"; done.countDown() })
        runCatching { round.fetch.get() }; Thread.sleep(100); assertEquals(listOf("fetch"), order.toList())
        order += "answer"; round.answered(); assertTrue(done.soon()); assertEquals(listOf("fetch", "answer", "warn"), order.toList())
    }
    @Test fun aWarningThatWaitedLongIsKeptAwakeAgainWhenItRuns() {
        val holds = java.util.concurrent.CopyOnWriteArrayList<Holds>(); val work = glucowatch.core.link.WatchWork { Holds().also { holds += it }.hold() }
        val free = java.util.concurrent.CountDownLatch(1); val done = java.util.concurrent.CountDownLatch(1); var seen = -1
        work.start({}, { free.await() }).answered(); work.start({}, { seen = holds[3].log.size; done.countDown() }).answered()
        Thread.sleep(100); assertEquals(0, holds[3].log.size, "queued: only the hold it was made with"); free.countDown()
        assertTrue(done.soon()); assertTrue(seen >= 1, "renewed before the warning ran")
    }
}
