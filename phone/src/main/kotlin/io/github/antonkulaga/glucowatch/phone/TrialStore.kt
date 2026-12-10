package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialRow
import glucowatch.core.trial.TrialSession
import org.json.JSONArray
import org.json.JSONObject

/**
 * The trial this phone takes part in, kept in the app's private storage: the server and its login, the
 * person's session, and the rows that still wait to be sent. One trial at a time.
 */
internal class TrialStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("trials", Context.MODE_PRIVATE)

    var endpoint: TrialEndpoint?
        get() = prefs.getString("url", null)?.takeIf { it.isNotBlank() }?.let {
            TrialEndpoint(it, prefs.getString("user", "").orEmpty(), prefs.getString("password", "").orEmpty(),
                prefs.getString("kind", null) ?: glucowatch.core.trial.TrialBackends.IOTDB)
        }
        set(value) {
            prefs.edit().putString("url", value?.url).putString("user", value?.user).putString("password", value?.password).putString("kind", value?.kind).apply()
        }

    /** The session as it was last saved, or null when the phone is in no trial or the saved text is unreadable. */
    fun session(): TrialSession? = prefs.getString("session", null)?.let { runCatching { TrialSession.fromJson(it) }.getOrNull() }

    fun save(session: TrialSession) { prefs.edit().putString("session", session.toJson()).apply() }

    /** Leaves the trial: the session and what waited to be sent are forgotten; the server's address is kept. */
    fun leave() { prefs.edit().remove("session").remove("outbox").apply() }

    /** Rows that were not sent yet, oldest first. They survive a restart, so a lost connection loses nothing. */
    fun outbox(): List<Outgoing> = runCatching {
        val array = JSONArray(prefs.getString("outbox", "[]"))
        (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            val rows = item.getJSONArray("rows")
            Outgoing(item.getString("track"), (0 until rows.length()).map { j ->
                val row = rows.getJSONObject(j)
                val values = row.getJSONObject("v")
                TrialRow(row.getLong("t"), values.keys().asSequence().associateWith { values.getDouble(it) })
            })
        }
    }.getOrDefault(emptyList())

    fun saveOutbox(waiting: List<Outgoing>) {
        // A phone that stays offline for days keeps the newest rows; the oldest are dropped first.
        val kept = waiting.filter { it.rows.isNotEmpty() }.takeLast(MAX_BATCHES)
        val array = JSONArray()
        kept.forEach { batch ->
            array.put(JSONObject().put("track", batch.track).put("rows", JSONArray().also { rows ->
                batch.rows.forEach { row ->
                    rows.put(JSONObject().put("t", row.timeMs).put("v", JSONObject().also { v -> row.values.forEach { (k, x) -> if (x != null && x.isFinite()) v.put(k, x) } }))
                }
            }))
        }
        prefs.edit().putString("outbox", array.toString()).apply()
    }

    companion object { const val MAX_BATCHES = 2000 }
}
