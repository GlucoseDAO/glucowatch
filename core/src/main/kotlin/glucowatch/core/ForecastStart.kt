package glucowatch.core

/**
 * Which forecast an app starts on, until the person picks one (D53): the phone on Koopman until GlucoseDAO's model is set up, the watch on
 * the phone's forecast when the phone is its source and on Koopman otherwise. A forecast the person picked is never replaced.
 *
 * Until 0.1.50 both apps started on the linear trend and saved it with every other setting, so a saved "linear" alone does not say who chose it.
 */
object ForecastStart {
    const val BUILT_IN = KoopmanPredictor.ID

    /** The phone's forecast from what is [saved]; [automatic] is true as long as nobody picked a model there. */
    fun onPhone(saved: String?, automatic: Boolean): String =
        if (saved == null || automatic && saved == LinearTrendPredictor.ID) BUILT_IN else saved

    /**
     * Whether the watch's [saved] forecast is the person's own pick. [marked] is what the watch noted itself, null in an install from before it did:
     * there a linear trend with the forecast off was never seen, and one with the forecast on is left alone, for it may be a pick.
     */
    fun picked(marked: Boolean?, saved: String?, enabled: Boolean): Boolean =
        marked ?: (saved != null && (enabled || saved != LinearTrendPredictor.ID))

    /** The watch's forecast: its [saved] one if [picked], else what its source calls for. [phone] is the id of the phone's forecast. */
    fun onWatch(saved: String?, picked: Boolean, phoneIsSource: Boolean, phone: String): String =
        if (picked && saved != null) saved else if (phoneIsSource) phone else BUILT_IN

    /** Why the chosen built-in forecast shows nothing though readings come in; null when it has no such need. */
    fun needs(predictorId: String): String? =
        if (predictorId == KoopmanPredictor.ID) "Needs 1 h of readings without a gap" else null
}
