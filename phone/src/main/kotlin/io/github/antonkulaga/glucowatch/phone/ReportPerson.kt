package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import glucowatch.core.DebugDefaults
import glucowatch.core.ExportPortal
import glucowatch.core.ExportRow
import java.time.ZoneOffset
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Whose reports this phone holds. The history belongs to one set of connections (Dexcom, Nightscout, live CareLink), and the CareLink
 * Personal login for reports can be changed without changing any of them. The name whose file came first is remembered, as a fingerprint;
 * before a report is made under another name the person is asked once whether it is the same patient. The password is in no key.
 */
internal class ReportPerson(private val context: Context) {
    private val prefs = context.getSharedPreferences("report-person", Context.MODE_PRIVATE)
    private fun key(settings: PhoneSettings) = ExerciseHistoryStore(context).accountKey(settings)

    /** Whether [settings] name somebody else than the one whose pump data is here, or pump data is here that came without a name. */
    suspend fun unsure(settings: PhoneSettings): Boolean {
        val name = settings.reportPerson
        if (name.isEmpty()) return false
        val known = prefs.getString(key(settings), null) ?: return withContext(Dispatchers.IO) { hasPumpData(settings) }
        return known != name
    }

    /** Looked up in the stored days themselves: versions up to 0.1.50 kept no list of the files they added. */
    private fun hasPumpData(settings: PhoneSettings): Boolean {
        val history = ExerciseHistoryStore(context)
        return history.days(settings).asReversed().any { day ->
            val from = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            history.load(settings, from, from + 86_400_000L, listOf(ExportRow.SOURCE_CARELINK)) { it.source == ExportRow.SOURCE_CARELINK }.isNotEmpty()
        }
    }

    /** The person said it is the same patient, or the first file came in under this name. */
    fun confirm(settings: PhoneSettings) {
        if (settings.reportPerson.isNotEmpty()) prefs.edit().putString(key(settings), settings.reportPerson).commit()
    }

    companion object {
        /**
         * A site may remember who signed in last. When the saved login of [portal] is another one now, or was removed, that session is forgotten before the
         * page opens, or the next file would be the earlier patient's. Runs in the page's own process, which has its own cookies.
         */
        suspend fun forgetOtherSession(context: Context, portal: ExportPortal, name: String) {
            val prefs = context.getSharedPreferences("portal-session", Context.MODE_PRIVATE)
            val now = name.trim().lowercase().let { if (it.isEmpty()) "" else DebugDefaults.fingerprint(it) }
            // Nobody saved a login before or now: the session is the one the person signed in to by hand.
            if (prefs.getString(portal.name, "") == now) return
            suspendCancellableCoroutine<Unit> { done -> CookieManager.getInstance().removeAllCookies { if (done.isActive) done.resume(Unit) } }
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().flush()
            prefs.edit().putString(portal.name, now).commit()
        }
    }
}
