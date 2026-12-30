package glucowatch.core

import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class FileOwnerTest {
    private val day = 1_798_000_000_000L; private val m = 60_000L
    private fun reading(at: Long, mgdl: Int, source: String = ExportRow.SOURCE_DEXCOM_CLARITY) = ExportRow(at, source, ExportRow.KIND_GLUCOSE, glucoseMgdl = mgdl)
    private fun bolus(at: Long, units: Double, automatic: Boolean? = null) = ExportRow(at, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = units, automatic = automatic)
    private fun curve(n: Int, phase: Double, source: String, shift: Long = 0) = List(n) { reading(day + it * 5 * m + shift, (140 + 50 * sin(it / 20.0 + phase)).toInt(), source) }

    @Test fun theSameSensorSeenTwiceIsTheSamePerson() = assertEquals(FileOwner.Match.SAME,
        FileOwner.match(curve(100, 0.0, ExportRow.SOURCE_DEXCOM_CLARITY, 20_000), curve(100, 0.0, ExportRow.SOURCE_DEXCOM_SHARE)))

    @Test fun anotherCurveOfTheSameTimeIsAnotherPerson() = assertEquals(FileOwner.Match.OTHER,
        FileOwner.match(curve(100, 3.0, ExportRow.SOURCE_DEXCOM_CLARITY), curve(100, 0.0, ExportRow.SOURCE_DEXCOM_SHARE)))

    @Test fun littleOrNothingInCommonSaysNothing() {
        assertEquals(FileOwner.Match.UNCLEAR, FileOwner.match(curve(10, 0.0, ExportRow.SOURCE_DEXCOM_CLARITY), curve(10, 0.0, ExportRow.SOURCE_DEXCOM_SHARE)))
        assertEquals(FileOwner.Match.NOTHING, FileOwner.match(curve(100, 0.0, ExportRow.SOURCE_DEXCOM_CLARITY), curve(100, 0.0, ExportRow.SOURCE_DEXCOM_SHARE, 86_400_000)))
        assertEquals(FileOwner.Match.NOTHING, FileOwner.match(curve(100, 0.0, ExportRow.SOURCE_DEXCOM_CLARITY), emptyList()))
    }

    @Test fun aPumpsSensorIsNotComparedWithADexcom() = assertEquals(FileOwner.Match.NOTHING,
        FileOwner.match(curve(100, 3.0, ExportRow.SOURCE_CARELINK), curve(100, 0.0, ExportRow.SOURCE_DEXCOM_SHARE)))

    @Test fun bolusesTellToo() {
        val own = listOf(0L to 4.2, 300L to 3.1, 600L to 6.0, 900L to 2.5).map { (at, u) -> bolus(day + at * m, u) }
        assertEquals(FileOwner.Match.SAME, FileOwner.match(own.map { it.copy(timeMillis = it.timeMillis + 40_000) }, own))
        assertEquals(FileOwner.Match.OTHER, FileOwner.match(own.map { it.copy(timeMillis = it.timeMillis + 100 * m, insulinU = it.insulinU!! + 1) }, own))
        assertEquals(FileOwner.Match.UNCLEAR, FileOwner.match(own.take(2), own))
    }

    @Test fun whatAPumpGivesByItselfIsNoBolusToCompare() {
        val own = List(4) { bolus(day + it * 300 * m, 4.0 + it) }
        assertEquals(FileOwner.Match.NOTHING, FileOwner.match(List(4) { bolus(day + it * 300 * m + 60 * m, .3, true) }, own))
    }

    @Test fun oneContradictionIsEnough() {
        val own = List(4) { bolus(day + it * 100 * m, 4.0 + it) }
        assertEquals(FileOwner.Match.OTHER, FileOwner.match(own + curve(100, 3.0, ExportRow.SOURCE_DEXCOM_CLARITY), own + curve(100, 0.0, ExportRow.SOURCE_DEXCOM_SHARE)))
    }

    // The next four are astra's, from the review of 2026-12-30.
    @Test fun aShortOverlapThatDisagreesIsNotNothing() = assertEquals(FileOwner.Match.UNCLEAR,
        FileOwner.match(List(23) { reading(day + it * 5 * m, 200) }, List(23) { reading(day + it * 5 * m, 90) }))

    @Test fun oneStoredBolusAnswersForOneOfTheFile() {
        fun of(vararg doses: Pair<Long, Double>) = doses.map { (at, u) -> bolus(day + at * m, u) }
        assertEquals(FileOwner.Match.UNCLEAR, FileOwner.match(of(0L to 1.0, 10L to 2.0, 11L to 2.0), of(0L to 1.0, 5L to 9.0, 10L to 2.0)))
    }

    @Test fun flatLinesProveNothing() {
        fun flat(mgdl: Int) = List(24) { reading(day + it * 5 * m, mgdl) }
        assertEquals(FileOwner.Match.UNCLEAR, FileOwner.match(flat(109), flat(100)))
        assertEquals(FileOwner.Match.UNCLEAR, FileOwner.match(flat(100), flat(100)))
    }

    @Test fun oneStoredReadingAnswersForOneOfTheFile() = assertEquals(FileOwner.Match.UNCLEAR,
        FileOwner.match(List(30) { reading(day + it * 5_000L, 100 + it % 3) }, listOf(reading(day + 60_000, 101))))

    private fun days(file: List<ExportRow>, stored: List<ExportRow>): FileOwner.Match {
        val kept = stored.groupBy(OriginalFile::day); return FileOwner.match(file, kept.keys) { kept[it].orEmpty() }
    }
    private val midnight = day - day % 86_400_000

    /** Astra's second review: the first of six shared days contradicts, and the later ones hold nothing to compare. */
    @Test fun aContradictionOnTheOldestOfManyDaysIsFound() {
        fun rows(mgdl: Int, late: Long) = List(24) { reading(midnight + it * 5 * m, mgdl) } + List(5) { reading(midnight + (it + 1) * 86_400_000L + late, mgdl) }
        assertEquals(FileOwner.Match.OTHER, days(rows(200, 0), rows(90, 60 * m)))
    }

    @Test fun oneDayThatContradictsCountsAmongManyThatAgree() {
        val own = List(30) { d -> List(100) { reading(midnight + d * 86_400_000L + it * 5 * m, (140 + 50 * sin(it / 20.0 + d)).toInt()) } }
        assertEquals(FileOwner.Match.SAME, days(own.flatten(), own.flatten()))
        val mixed = own.mapIndexed { d, rows -> if (d == 3) rows.map { it.copy(glucoseMgdl = it.glucoseMgdl!! + 60) } else rows }
        assertEquals(FileOwner.Match.OTHER, days(mixed.flatten(), own.flatten()))
    }

    @Test fun aLittleOnEachDayTellsOverAllOfThem() {
        val own = List(10) { d -> List(6) { reading(midnight + d * 86_400_000L + it * 5 * m, 100 + d * 7 + it) } }.flatten()
        assertEquals(FileOwner.Match.SAME, days(own, own))
    }
}
