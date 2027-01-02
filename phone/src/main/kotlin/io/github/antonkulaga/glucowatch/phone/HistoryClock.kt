package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.ExportRow
import glucowatch.core.FileClock
import glucowatch.core.PhoneClock
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Puts the rows of imported files at their real moment when the history is read ([FileClock]). It comes after everything that finds a row by its stored
 * time: what a person removed, corrections and the track index, which would bring a moved reading back at its old time.
 */
internal class HistoryClock(private val context: Context, private val from: Long, private val until: Long) {
    private val phone by lazy { PhoneZones.clock(context, from - DAY, until + DAY) }
    private val days = LinkedHashMap<Pair<String, java.time.LocalDate>, FileClock.Placed>()
    /** What was moved so far, or could not be, for the words of a report. */
    val placed: List<FileClock.Placed> get() = days.values.sortedWith(compareBy({ it.source }, { it.day }))

    /** [rows] should go a day beyond what is wanted on both sides: a row can move across midnight. */
    fun place(rows: List<ExportRow>): List<ExportRow> {
        // Most histories have no file, and the phone's notes are read only for one that has.
        if (rows.none { FileClock.readIn(it) != null }) return rows
        val result = FileClock.place(rows, phone)
        result.days.forEach { days[it.source to it.day] = it }
        return result.rows
    }
    companion object { const val DAY = 86_400_000L }
}

/**
 * The offsets from UTC this phone was on. Noted when the history is saved, at most each six hours, and when Android says that the time zone changed: nothing
 * runs for it. For the time before, the records of Health Connect have the offset they were written in.
 */
internal object PhoneZones {
    private const val FILE = "phone-zones.txt"
    private const val STEP = 6 * 3_600_000L
    private var last: Pair<Long, Int>? = null
    private fun file(context: Context) = File(context.filesDir, FILE)
    private fun read(context: Context): List<Pair<Long, Int>> = file(context).takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { line ->
        val (time, minutes) = line.split(' ').map { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
        if (time == null || minutes == null) null else time to minutes.toInt()
    }

    /** [changed]: the zone has just changed, so until now the phone was on the offset noted last. */
    @Synchronized fun note(context: Context, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(), changed: Boolean = false) {
        runCatching {
            val offset = zone.rules.getOffset(Instant.ofEpochMilli(now)).totalSeconds / 60
            val before = last ?: read(context).lastOrNull()
            if (before != null && before.second == offset && now - before.first in 0 until STEP) { last = before; return }
            val old = if (changed && before != null && before.second != offset && now - before.first in 1..2 * STEP) "${now - 1} ${before.second}\n" else ""
            file(context).appendText("$old$now $offset\n"); last = now to offset
        }
    }
    /** For the tests: what is noted is read from the file again. */
    @Synchronized internal fun forget() { last = null }

    fun clock(context: Context, from: Long, until: Long): PhoneClock {
        val notes = ArrayList<Pair<Long, Int>>(); read(context).filterTo(notes) { it.first in from until until }
        // A week at a time, one note for an hour of each offset: a month has 40,000 heart rate samples.
        var at = from
        while (at < until) { val to = minOf(at + 7 * HistoryClock.DAY, until)
            PhoneTracks(context).offsets(at, to).groupBy { it.first / 3_600_000 to it.second }.values.forEach { hour -> notes += hour.minBy { it.first }; notes += hour.maxBy { it.first } }
            at = to }
        return PhoneClock(notes)
    }
}
