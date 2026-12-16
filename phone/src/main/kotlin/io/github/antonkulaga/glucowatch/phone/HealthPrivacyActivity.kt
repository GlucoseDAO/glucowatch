package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** The rationale Health Connect opens from its permissions screen. */
class HealthPrivacyActivity : PhoneScreenActivity(PhoneDestination.ABOUT) {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@HealthPrivacyActivity).apply {
                text = "Heart-rate and steps privacy"
                textSize = 26f
                setTextColor(Brand.TEXT)
            })
            addView(TextView(this@HealthPrivacyActivity).apply {
                text = "GlucoPhone reads heart rate from Health Connect while the phone dashboard is open, including all pages of available records. It retains those observations in the private track archive for history and exports. On the first read it looks back up to 14 days; later reads overlap the recent day to catch late changes. Display averages are computed when reading; source sample times are retained.\n\nBody tracks belong to this phone and remain available if you change glucose account. Revoking Health Connect access stops new collection; already retained history remains. Data leaves this phone only when you explicitly export or share it. Steps, where you allow them, are read from Health Connect only to draw the steps lane on Home while it is open; they are not kept, exported or sent anywhere. Heart rate variability (RMSSD) and resting heart rate, where you allow them, are read the same way for the morning card on Home and kept in the private track archive like heart rate. No background Health Connect permission is requested. Clearing app data removes the private archive."
                textSize = 16f
                setTextColor(Brand.MUTED)
                setPadding(0, pad, 0, 0)
            })
        })
    }
}
