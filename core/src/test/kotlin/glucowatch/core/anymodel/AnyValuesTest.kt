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
}
