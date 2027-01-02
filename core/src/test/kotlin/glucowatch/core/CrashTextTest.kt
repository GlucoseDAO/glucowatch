package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class CrashTextTest {
    @Test fun `a crash says its kind, its cause and where, but never the message`() {
        val text = CrashText.of(IllegalStateException("token=abc 123 mg/dL", OutOfMemoryError("https://someone.example")))
        assertContains(text, "java.lang.IllegalStateException\n  at glucowatch.core.CrashTextTest")
        assertContains(text, "Caused by: java.lang.OutOfMemoryError")
        listOf("token", "123 mg", "someone.example").forEach { assertFalse(it in text, it) }
    }

    @Test fun `causes that go in a circle, and deep stacks, end`() {
        val a = RuntimeException(); val b = RuntimeException(a); a.initCause(b)
        assertEquals(2, Regex("java.lang.RuntimeException").findAll(CrashText.of(a)).count())
        fun deep(n: Int): Throwable = if (n == 0) RuntimeException() else deep(n - 1)
        assertContains(CrashText.of(deep(100)), " more")
    }

    @Test fun `an analysis leaves out the pump's status rows and keeps real stops`() {
        fun row(kind: String, detail: String? = null) = ExportRow(1, ExportRow.SOURCE_CARELINK, kind, detail = detail)
        listOf(ExportRow.KIND_IOB, ExportRow.KIND_LIMIT, ExportRow.KIND_BANNER, ExportRow.KIND_ALGORITHM, ExportRow.KIND_NOTIFICATION, ExportRow.KIND_DEVICE)
            .forEach { assertFalse(row(it).forAnalysis, it) }
        assertFalse(row(ExportRow.KIND_SUSPEND, "{\"deliverySuspended\":\"false\"}").forAnalysis)
        assertEquals(true, row(ExportRow.KIND_SUSPEND).forAnalysis)
        assertEquals(true, row(ExportRow.KIND_SUSPEND, "{\"Suspend\":\"NORMAL_PUMPING\"}").forAnalysis)
        // A sensor row is for an analysis when it has a value, and a value too low to be a reading is one; CareLink's empty places are not.
        assertEquals(true, row(ExportRow.KIND_GLUCOSE).copy(glucoseMgdl = 110).forAnalysis); assertEquals(true, row(ExportRow.KIND_GLUCOSE).copy(value = 38.0).forAnalysis)
        assertFalse(row(ExportRow.KIND_GLUCOSE).forAnalysis); assertFalse(row(ExportRow.KIND_GLUCOSE).copy(value = 0.0).forAnalysis)
        listOf(ExportRow.KIND_BOLUS, ExportRow.KIND_MEAL, ExportRow.KIND_TEMP_BASAL, ExportRow.KIND_REPORTED_BASAL, "pump_disconnected", "pump_therapy_settings", ExportRow.KIND_OTHER)
            .forEach { assertEquals(true, row(it).forAnalysis, it) }
    }
}
