package glucowatch.core

import kotlin.test.*

class WorkoutIdentityTest {
    private fun workout() = Workout("a".repeat(64), "Run", "Run", 1000, 11000, 10.0, 10.0, 20.0, 1.0, 0.0,
        listOf(WorkoutSample(1000, 120, 2.0), WorkoutSample(11000, 130, 2.0)))
    @Test fun renamedAndReencodedRecordingsWithIdenticalObservationsHaveOneIdentity() {
        val w = workout()
        assertEquals(WorkoutIdentity.fingerprint(w), WorkoutIdentity.fingerprint(w.copy(id = "b".repeat(64), name = "Run (1)")))
        assertNotNull(WorkoutIdentity.fingerprint(w))
    }
    @Test fun overlappingButDifferentObservationsAreNeverMerged() {
        val w = workout()
        assertNotEquals(WorkoutIdentity.fingerprint(w), WorkoutIdentity.fingerprint(w.copy(samples = w.samples.map { it.copy(heartRate = 150) })))
        assertNotEquals(WorkoutIdentity.fingerprint(w), WorkoutIdentity.fingerprint(w.copy(endMillis = 12000)))
        assertNull(WorkoutIdentity.fingerprint(w.copy(samples = emptyList())))
    }
    @Test fun stableStravaIdsMatchAcrossFormatsButDoNotMergeDifferentSessions() {
        val w = workout().copy(sourceActivityId = "123456789")
        assertEquals(WorkoutIdentity.sourceKey(w), WorkoutIdentity.sourceKey(w.copy(samples = emptyList(), name = "TCX")))
        assertNotEquals(WorkoutIdentity.sourceKey(w), WorkoutIdentity.sourceKey(w.copy(sourceActivityId = "987654321")))
    }
}
