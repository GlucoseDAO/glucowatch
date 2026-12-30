package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** Explicit browser/Files handoff. Clearing above Main also closes its portal Custom Tab. */
class CsvImportActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        @Suppress("DEPRECATION")
        val uri = if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) else intent.data
        if (uri?.scheme == "content") {
            val name = runCatching { contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } }.getOrNull().orEmpty()
            if (name.endsWith(".zip", true)) {
                startActivity(Intent(this, ExerciseActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri)
                    .apply { clipData = ClipData.newRawUri("Strava ZIP", uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                finish(); return
            }
            if (name.endsWith(".fit", true)) {
                startActivity(Intent(this, WorkoutImportActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri)
                    .apply { clipData = ClipData.newRawUri("FIT workout", uri) }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                finish(); return
            }
            try {
                startActivity(Intent(this, MainActivity::class.java).setAction(ACTION_IMPORT).setData(uri)
                    .apply { clipData = ClipData.newRawUri("CSV", uri); if (BuildConfig.DEBUG) putExtra(FROM_SITE, intent.getBooleanExtra(FROM_SITE, false)) }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } catch (e: SecurityException) {
                // The other app handed over a file it did not let this one read.
                ExportDiagnostics.event(this, "shared_file_not_readable", error = e)
                android.widget.Toast.makeText(this, "The other app did not let GlucoPhone read this file. Open it from Files instead.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
    companion object {
        const val ACTION_IMPORT = "io.github.antonkulaga.glucowatch.phone.IMPORT_HISTORY_CSV"
        /** Debug builds only: an emulator has no account to sign in with, so a shared file stands for the one the site's page gives. */
        const val FROM_SITE = "fromSite"
    }
}
