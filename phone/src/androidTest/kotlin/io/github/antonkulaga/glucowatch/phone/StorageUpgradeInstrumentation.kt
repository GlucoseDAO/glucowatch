package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle

/** Uses only Android APIs, so it can seed/check an existing, independently minified release APK. */
class StorageUpgradeInstrumentation : Instrumentation() {
    private lateinit var options: Bundle
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); options = arguments ?: Bundle(); start() }
    override fun onStart() {
        val result = Bundle()
        try {
            when (options.getString("mode")) {
                "seed-storage-upgrade" -> StorageUpgradeCheck.seed(targetContext)
                "verify-storage-upgrade" -> StorageUpgradeCheck.verify(targetContext)
                else -> error("Choose seed-storage-upgrade or verify-storage-upgrade on a disposable emulator")
            }
            result.putString("result", "Release storage upgrade check passed: ${options.getString("mode")}")
            finish(Activity.RESULT_OK, result)
        } catch (e: Exception) {
            result.putString("error", e.stackTraceToString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
