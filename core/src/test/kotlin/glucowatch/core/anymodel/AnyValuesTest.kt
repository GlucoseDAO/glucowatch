package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AnyValuesTest {
    private val output = AnyManifest.ValuesOutput("numbers", List(8) { AnyManifest.Value("value$it", "g", -2f, 5f) })

    @Test fun `bounds are inclusive and implausible numbers keep their place as null`() {
        val values = AnyValues.map(floatArrayOf(-2f, 5f, -3f, 6f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1.5f), output)
        assertEquals(output.values.map { it.name }, values.map { it.name })
        assertEquals(List(8) { "g" }, values.map { it.unit })
        assertEquals(listOf(-2f, 5f, null, null, null, null, null, 1.5f), values.map { it.value })
    }

    @Test fun `wrong vector lengths cannot silently relabel a number`() {
        assertFailsWith<IllegalArgumentException> { AnyValues.map(FloatArray(7), output) }
        assertFailsWith<IllegalArgumentException> { AnyValues.map(FloatArray(9), output) }
    }

    @Test fun `a share reads as a percentage and other numbers as their size needs, with no unitless 1`() {
        fun shown(unit: String, value: Float?) = AnyValues.NamedValue("x", unit, value).shown
        assertEquals("99.96 %", shown("1", 0.9996126f))
        assertEquals("0.00 %", shown("1", 9.68e-7f))
        assertEquals("19.54 %", shown("", 0.19540794f))
        assertEquals("-0.300", shown("1", -0.3f), "valence below zero is not a share")
        assertEquals("97.14 g", shown("g", 97.1427f))
        assertEquals("0.439 g", shown("g", 0.43862915f))
        assertEquals("1234 kcal", shown("kcal", 1234.4f))
        assertEquals(null, shown("g", null))
    }
}
