package glucowatch.core.store

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*

class PhoneStoreIntegrationTest {
    @Test fun forecastOriginSurvivesFilteringAndReorderingWithoutAcceptingAnotherProfile() {
        val root=Files.createTempDirectory("forecast-origin")
        try {
            val store=TrackStore.open(root)
            val forecast=Forecast("selected model","sha256:revision",1000,0,longArrayOf(4000,3000,2000),doubleArrayOf(Double.NaN,120.0,110.0),900,105)
            Forecasts.save(store,"profile",forecast)
            val loaded=Forecasts.load(store,store.refresh(),"profile",0,5000).single()
            assertEquals(900L,loaded.originAt);assertEquals(105,loaded.originMgdl)
            assertEquals(listOf(2000L,3000L),loaded.times.toList());assertEquals("sha256:revision",loaded.modelCommit)
            val sequence=store.refresh().sequence
            assertFailsWith<StoreConflict>{Forecasts.save(store,"other",forecast){false}}
            assertEquals(sequence,store.refresh().sequence)
        } finally {root.toFile().deleteRecursively()}
    }
    @Test fun aCommittedReaderPinsItsFilesAgainstConcurrentPublication() {
        val root=Files.createTempDirectory("committed-reader")
        try {
            val store=TrackStore.open(root)
            val spec=SegmentSpec("owner","glucose","sensor","mg/dL",Shape.SAMPLE,"one")
            val segment=store.writeSegment(spec,listOf(TrackRow(1000,1000,100.0)));store.publish(listOf(segment))
            val entered=CountDownLatch(1);val release=CountDownLatch(1);val published=CountDownLatch(1)
            val failure=java.util.concurrent.atomic.AtomicReference<Throwable?>()
            val reader=thread {runCatching {store.readCommitted {generation->entered.countDown();check(release.await(5,TimeUnit.SECONDS));assertEquals(100.0,store.read(generation.segments.single()).single().value)}}.onFailure {failure.set(it)}}
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            val started=CountDownLatch(1)
            val writer=thread {started.countDown();runCatching {store.publish(emptyList(),listOf(segment.file))}.onFailure {failure.set(it)};published.countDown()}
            assertTrue(started.await(5,TimeUnit.SECONDS))
            assertFalse(published.await(100,TimeUnit.MILLISECONDS));release.countDown()
            reader.join(5000);writer.join(5000);assertTrue(published.await(1,TimeUnit.SECONDS))
            failure.get()?.let {throw it}
        } finally {root.toFile().deleteRecursively()}
    }
}
