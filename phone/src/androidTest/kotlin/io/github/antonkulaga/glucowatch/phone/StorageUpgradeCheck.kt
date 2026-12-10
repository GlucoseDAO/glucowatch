package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Disposable release-test emulator only. Uses Android APIs so it also tests APKs whose code R8 renamed. */
internal object StorageUpgradeCheck {
    private const val OLD = 1_750_000_000_000L
    private const val PROTOCOL = """{"dot":"0.1","organizer":"","summary":"","title":"Release upgrade QA","type":"Protocol","x-nonce":"","x-tracks":[{"high":450,"horizon_s":1800,"low":30,"predict":true,"smooth_s":0,"start_in_s":0,"step_s":300,"track":"glucose","unit":"mg/dL"}]}"""
    private fun id() = MessageDigest.getInstance("SHA-256").digest(PROTOCOL.toByteArray()).joinToString("") { "%02x".format(it) }

    fun seed(context: Context) {
        check(context.getSharedPreferences("food", 0).getString("entries", "").isNullOrEmpty()) { "Requires an empty disposable test install" }
        val photo = context.filesDir.resolve("food/release-upgrade.jpg").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1,2,3)) }
        val row = listOf(OLD.toString(), "21.0", photo.name, "Release upgrade synthetic meal", "1.5", "BOLUS", "10.0", "12.0", "200.0", "300.0", "1")
            .joinToString(",") { Uri.encode(it) }
        check(context.getSharedPreferences("food", 0).edit().putString("entries", row).commit())
        val session = JSONObject().put("trial", PROTOCOL).put("person", "a1b2c3d4").put("started", OLD).put("since", OLD)
            .put("choices", JSONObject().put("glucose", JSONObject().put("share", true).put("predict", true)))
            .put("sent", JSONObject()).put("results", JSONArray())
            .put("readings", JSONObject().put("glucose", JSONArray().put(JSONArray().put(OLD-60_000).put(110.0))))
            .put("open", JSONObject().put("glucose", JSONObject().put("locked", OLD).put("base", 110.0)
                .put("guesses", JSONArray().also { a -> repeat(7) { a.put(115.0) } })))
        val entry = JSONObject().put("trial", PROTOCOL).put("session", session.toString()).put("invitations", JSONArray())
            .put("mine", JSONObject().put("url", "https://example.invalid").put("user", "qa").put("password", "synthetic").put("kind", "iotdb"))
        val queue = JSONArray().put(JSONObject().put("track", "glucose").put("rows", JSONArray().put(JSONObject()
            .put("t", OLD).put("v", JSONObject().put("value", 111.0))))).toString()
        check(context.getSharedPreferences("trials", 0).edit().putString("ids", id()).putString("trial:${id()}", entry.toString())
            .putString("outbox:${id()}", queue).commit())
    }

    fun verify(context: Context) {
        val row = context.getSharedPreferences("food", 0).getString("entries", "")!!.split(';')
            .map { it.split(',').map(Uri::decode) }.single { it.first() == OLD.toString() }
        check(row == listOf(OLD.toString(), "21.0", "release-upgrade.jpg", "Release upgrade synthetic meal", "1.5", "BOLUS", "10.0", "12.0", "200.0", "300.0", "1")) { "Upgrade changed the legacy meal" }
        check(context.filesDir.resolve("food/release-upgrade.jpg").readBytes().contentEquals(byteArrayOf(1,2,3)))
        val prefs = context.getSharedPreferences("trials", 0)
        check(!prefs.contains("outbox:${id()}")) { "Legacy queue was not migrated" }
        check(!prefs.getString("pending:${id()}", "").isNullOrEmpty()) { "Offline queue was lost" }
        val entry = JSONObject(prefs.getString("trial:${id()}", "")!!)
        val session = JSONObject(entry.getString("session"))
        check(session.getJSONArray("results").length() == 1) { "Legacy pending curve was not processed" }
        val root = context.filesDir.resolve("tracks")
        check(root.resolve("commits").listFiles().orEmpty().isNotEmpty())
        val output = context.externalCacheDir!!.resolve("release-upgrade-tracks.zip")
        ZipOutputStream(output.outputStream()).use { zip ->
            root.walkTopDown().filter { it.isFile && (it.parentFile.name == "commits" || it.parentFile.name == "segments") }.forEach { file ->
                zip.putNextEntry(ZipEntry(file.relativeTo(root).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
            }
        }
        check(output.length() > 0) // Independent desktop Avro reader checks the committed values after extraction.
    }
}
