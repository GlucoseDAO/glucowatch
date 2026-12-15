package io.github.antonkulaga.glucowatch.phone

import glucowatch.core.anymodel.AnyManifest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.math.abs

/**
 * A pulse model's published fixtures replayed by the phone's own runner and ONNX Runtime (issue 49): a model folder
 * pushed to the device with its draft manifest, `stream.onnx` and `fixtures/`, none of it in the repository. Until
 * the app computes the window gate's periodicity, the gate here takes the fixture's own verdicts, so this checks the
 * recipe, the graph and the state, not the gate.
 */
internal object PpgFixtureCheck {
    fun verify(folder: File): String = runBlocking {
        val manifest = AnyManifest.parse(folder.resolve("anymodel.draft.json").readText())
        val model = AnyPhoneModel(folder.resolve(manifest.file), manifest)
        model.check()
        val lines = mutableListOf<String>()
        val fixtures = folder.resolve("fixtures").listFiles { f -> f.resolve("fixture.json").isFile && !f.name.endsWith("_int") }.orEmpty().sortedBy { it.name }
        require(fixtures.isNotEmpty()) { "No float fixtures under $folder" }
        for (fixture in fixtures) {
            val raw = fixture.resolve("raw.csv").readLines().drop(1).filter { it.isNotBlank() }.map { it.trim().toDouble() }.toDoubleArray()
            val windows = (Json.parseToJsonElement(fixture.resolve("fixture.json").readText()) as JsonObject)["windows"] as JsonArray
            val verdicts = windows.map { ((it as JsonObject)["accepted"] as JsonPrimitive).content.toBoolean() }
            val expected = windows.last { ((it as JsonObject)["accepted"] as JsonPrimitive).content.toBoolean() }
                .let { (((it as JsonObject)["fp32"] as JsonObject)["age"] as JsonPrimitive).content.toDouble() }
            var index = 0
            val result = model.run(raw) { verdicts[index++] }
            val age = result.values?.single()?.value?.toDouble() ?: error("${fixture.name}: no window accepted")
            require(abs(age - expected) <= 0.01) { "${fixture.name}: age $age, expected $expected" }
            require(result.accepted == verdicts.count { it } && result.refused == verdicts.count { !it }) { "${fixture.name}: windows counted wrong" }
            lines += "${fixture.name} ${"%.3f".format(java.util.Locale.ROOT, age)} (expected ${"%.3f".format(java.util.Locale.ROOT, expected)})"
        }
        lines.joinToString("; ")
    }
}
