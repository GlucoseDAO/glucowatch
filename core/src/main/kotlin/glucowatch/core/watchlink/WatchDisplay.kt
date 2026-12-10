package glucowatch.core.watchlink

import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseUnit
import glucowatch.core.Trend

/** Use the same glucose formatting and colours on both sides of the link. */
object WatchDisplay {
    fun trendGlyph(code: Int): String = Trend.entries[code].arrow

    fun formatGlucose(mgdl: Double, unit: GlucoseUnit): String = "${unit.format(mgdl)} ${unit.label}"

    fun mmolToMgdl(mmol: Double): Double = mmol * GlucoseUnit.MGDL_PER_MMOL

    fun glucoseColor(mgdl: Int, stale: Boolean = false): Int = if (stale) GlucosePalette.GREY else GlucosePalette.ramp(mgdl)

    val forecastColor: Int get() = GlucosePalette.GREY
}
