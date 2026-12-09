package glucowatch.core.store

import glucowatch.core.*
import java.nio.file.Files
import kotlin.test.*

class HealthTracksTest {
    @Test fun correctionsUseSourceIdentityAndBasalDosesStaySeparateFromRates() {
        val rows = listOf(ExportRow(1000,"sensor",ExportRow.KIND_GLUCOSE,glucoseMgdl=140),
            ExportRow(1000,"sensor",ExportRow.KIND_GLUCOSE,glucoseMgdl=100),
            ExportRow(1000,"pump",ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=1.0),
            ExportRow(1000,"phone_log",ExportRow.KIND_BASAL_DELIVERY,insulinU=12.0,insulinKind="BASAL"))
        val tracks=HealthTracks.provider(rows,2000)
        assertEquals(140.0,tracks.getValue("sensor").single().rows.single().value)
        assertEquals("basal",tracks.getValue("pump").single().signal)
        assertEquals("long_acting",tracks.getValue("phone_log").single().signal)
        assertEquals(2000L,tracks.getValue("sensor").single().rows.single().arrived)
    }
    @Test fun aChangedAccountCannotPublishAnImport() {
        val root=Files.createTempDirectory("profile-guard")
        try {
            val store=TrackStore.open(root);var calls=0
            assertFailsWith<StoreConflict> { TrackImports(store).member("a","sensor","day","hash","batch",
                listOf(ImportedTrack("glucose",listOf(TrackRow(1000,2000,140.0))))) { ++calls == 1 } }
            assertEquals(0L,store.refresh().sequence)
        } finally {root.toFile().deleteRecursively()}
    }
}
