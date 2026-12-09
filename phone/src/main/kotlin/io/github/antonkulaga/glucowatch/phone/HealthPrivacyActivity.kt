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
                text = "Heart-rate privacy"
                textSize = 26f
                setTextColor(Brand.TEXT)
            })
            addView(TextView(this@HealthPrivacyActivity).apply {
                text = "GlucoPhone reads heart rate from Health Connect while the phone dashboard is open, including all pages of available records. It retains those observations in the private track archive for history and exports. On the first read it looks back up to 14 days; later reads overlap the recent day to catch late changes. Display averages are computed when reading; source sample times are retained.\n\nBody tracks belong to this phone and remain available if you change glucose account. Revoking Health Connect access stops new collection; already retained history remains. Data leaves this phone only when you explicitly export or share it. No background Health Connect permission is requested. Clearing app data removes the private archive."
                textSize = 16f
                setTextColor(Brand.MUTED)
                setPadding(0, pad, 0, 0)
            })
        })
    }
}
