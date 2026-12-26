package glucowatch.core.trial

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The trial file's shared test vectors, docs/trial-protocol-vectors/, written by `scripts/trial_vectors.py` from the
 * Python reference: every valid file gives the same canonical text and id here, and every invalid one is refused
 * for the stated reason (docs/trial-protocol.md).
 */
class TrialVectorsTest {
    private val vectors = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .map { it.resolve("docs/trial-protocol-vectors") }
        .first { it.isDirectory }

    private fun read(kind: String) = vectors.resolve(kind).listFiles()!!.filter { it.extension == "json" }.sortedBy { it.name }
        .map { it.nameWithoutExtension to Json.parseToJsonElement(it.readText()).jsonObject }

    @Test fun `every valid vector gives the reference's canonical text and id, and reads back as the same trial`() {
        val valid = read("valid")
        assertTrue(valid.size >= 10)
        for ((name, vector) in valid) {
            val trial = TrialProtocol.parse(vector.getValue("file").toString())
            assertEquals(vector.getValue("canonical").jsonPrimitive.content, trial.canonical(), name)
            assertEquals(vector.getValue("id").jsonPrimitive.content, trial.id, name)
            assertEquals(trial, TrialProtocol.parse(trial.canonical()), name)
        }
    }

    @Test fun `every invalid vector is refused for its stated reason`() {
        val invalid = read("invalid")
        assertTrue(invalid.size >= 20)
        for ((name, vector) in invalid) {
            val refused = assertFailsWith<BadTrial>(name) { TrialProtocol.parse(vector.getValue("file").toString()) }
            val words = vector.getValue("refused").jsonPrimitive.content
            assertTrue(words.lowercase() in refused.message!!.lowercase(), "$name: \"${refused.message}\" does not say \"$words\"")
        }
    }
}
