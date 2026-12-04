package glucowatch.core

import kotlin.test.*

class CompressedTextTest {
    @Test fun compressionIsLosslessAndReadsLegacyPlainUtf8() {
        val text = "[1,2,3,120,0.5,1000,\"Å\"]\n".repeat(10000)
        val bytes = CompressedText.encode(text)
        assertTrue(bytes.size < text.toByteArray().size / 10)
        assertEquals(text, CompressedText.decode(bytes, 1_000_000))
        assertEquals(text, CompressedText.decode(text.toByteArray(), 1_000_000))
    }
    @Test fun decompressionIsBoundedAndTruncatedStreamsAreRejected() {
        val bytes = CompressedText.encode("data".repeat(10000))
        assertFails { CompressedText.decode(bytes, 1000) }
        assertFails { CompressedText.decode(bytes.copyOf(bytes.size - 6), 100_000) }
    }
}
