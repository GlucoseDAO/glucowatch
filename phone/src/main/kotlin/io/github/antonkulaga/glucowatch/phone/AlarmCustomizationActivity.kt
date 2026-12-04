package io.github.antonkulaga.glucowatch.phone

class AlarmCustomizationActivity : glucowatch.alerts.AlarmDeliveryActivity() {
    override val showBackButton = false
    override fun setContentView(view: android.view.View) { super.setContentView(PhoneChrome.wrap(this, view, PhoneDestination.ALARMS)) }
    override val detailed = true
}
