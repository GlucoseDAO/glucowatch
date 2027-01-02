package glucowatch.core

import org.apache.avro.Schema
import org.apache.avro.file.CodecFactory
import org.apache.avro.file.DataFileReader
import org.apache.avro.file.DataFileWriter
import org.apache.avro.generic.GenericData
import org.apache.avro.generic.GenericDatumReader
import org.apache.avro.generic.GenericDatumWriter
import org.apache.avro.generic.GenericRecord
import java.io.File
import java.time.LocalDate
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** A measurement, not a check: invented history, a gzipped JSON file per day against an Avro file per day. Runs only with HISTORY_MEASURE set. */
class HistoryFormatMeasure {
    @Test fun measure() {
        val out = System.getenv("HISTORY_MEASURE") ?: return
        fun say(s: String) = println(s)
        for (days in listOf(30, 180)) {
            val root = File(out, "days$days").apply { deleteRecursively(); mkdirs() }
            var rows = 0L; val took = LongArray(HistoryFormats.names.size)
            for (d in 0 until days) {
                val day = HistoryFormats.day(d); rows += day.size
                // Once unmeasured first, for a warm runtime.
                for (round in 0..(if (d == 0) 3 else 0)) for ((i, f) in HistoryFormats.names.withIndex()) { val t = System.nanoTime(); HistoryFormats.write(f, File(root, "$f-$d"), day); if (round == (if (d == 0) 3 else 0)) took[i] += System.nanoTime() - t }
                for (f in HistoryFormats.names) assertEquals(day, ArrayList<ExportRow>().also { l -> HistoryFormats.read(f, File(root, "$f-$d")) { l += it } }, "$f loses nothing")
            }
            for ((i, f) in HistoryFormats.names.withIndex()) {
                val bytes = root.listFiles()!!.filter { it.name.startsWith("$f-") }.sumOf { it.length() }
                say("RESULT $days days $f rows $rows disk_kb ${bytes / 1024} write_ms ${took[i] / 1_000_000}")
                // Each in a process of its own: the smallest heap in which the whole history is read, keeping what a report keeps, then the time with room.
                val least = listOf(12, 16, 20, 24, 32, 40, 48, 64, 80, 96, 128, 160, 192, 256).firstOrNull { run(it, f, root, days).first }
                val ms = (1..3).map { Regex("ms (\\d+)").find(run(512, f, root, days).second)!!.groupValues[1].toLong() }.sorted()[1]
                say("RESULT $days days $f least_heap_mb $least read_ms $ms ${run(512, f, root, days).second.trim()}")
            }
            root.deleteRecursively()
        }
    }
    private fun run(mb: Int, format: String, root: File, days: Int): Pair<Boolean, String> {
        val p = ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-Xmx${mb}m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"), "glucowatch.core.HistoryFormatRead", format, root.path, "$days").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText(); return (p.waitFor() == 0) to text
    }
}

object HistoryFormatRead {
    @JvmStatic fun main(a: Array<String>) {
        try {
            val t = System.nanoTime(); val kept = ArrayList<ExportRow>(); var all = 0
            for (d in 0 until a[2].toInt()) HistoryFormats.read(a[0], File(a[1], "${a[0]}-$d")) { all++; if (it.forAnalysis) kept += it }
            println("read $all kept ${kept.size} ms ${(System.nanoTime() - t) / 1_000_000}")
        } catch (e: OutOfMemoryError) { Runtime.getRuntime().halt(3) }
    }
}

internal object HistoryFormats {
    val names = listOf("json.gz", "avro", "avro-shared", "avro-columns")
    private val text = listOf("source", "kind", "trend", "sensorState", "insulinKind", "activationType", "bolusType", "valueUnit", "markerType", "detail", "bolusId")
    private val numbers = listOf("insulinU", "programmedFastU", "deliveredFastU", "programmedExtendedU", "deliveredExtendedU", "carbsG", "basalRateUPerH", "basalPercent", "durationMin", "iobU", "value", "pumpIsfMgdlPerU", "pumpIcrGPerU")
    private val schema: Schema = Schema.Parser().parse("""{"type":"record","name":"HistoryRow","fields":[{"name":"timeMillis","type":"long"},{"name":"glucoseMgdl","type":["null","int"]},{"name":"automatic","type":["null","boolean"]},{"name":"percentOfProfile","type":["null","boolean"]},""" +
        text.joinToString(",") { """{"name":"$it","type":["null",{"type":"string","avro.java.string":"String"}]}""" } + "," + numbers.joinToString(",") { """{"name":"$it","type":["null","double"]}""" } + "]}")

    /** One record holds [CHUNK] rows, each field as a list of its own, times as steps from the row before. */
    private const val CHUNK = 500
    private val columns: Schema = Schema.Parser().parse("""{"type":"record","name":"HistoryChunk","fields":[{"name":"timeMillis","type":{"type":"array","items":"long"}},""" + schema.fields.drop(1).joinToString(",") { """{"name":"${it.name()}","type":{"type":"array","items":${it.schema()}}}""" } + "]}")
    private fun cells(r: ExportRow): List<Any?> = listOf(r.glucoseMgdl, r.automatic, r.percentOfProfile, r.source, r.kind, r.trend, r.sensorState, r.insulinKind, r.activationType, r.bolusType, r.valueUnit, r.markerType, r.detail, r.bolusId,
        r.insulinU, r.programmedFastU, r.deliveredFastU, r.programmedExtendedU, r.deliveredExtendedU, r.carbsG, r.basalRateUPerH, r.basalPercent, r.durationMin, r.iobU, r.value, r.pumpIsfMgdlPerU, r.pumpIcrGPerU)
    /** Equal texts become one object: kept rows repeat the same few words. */
    private val words = HashMap<String, String>()
    private fun share(s: String?) = if (s == null) null else { if (words.size > 2_000) words.clear(); words.getOrPut(s) { s } }
    private fun row(time: Long, c: (Int) -> Any?): ExportRow {
        fun s(i: Int) = share(c(i)?.toString())
        fun d(i: Int) = c(i) as? Double
        return ExportRow(time, s(3)!!, s(4)!!, c(0) as? Int, s(5), s(6), d(14), s(7), c(1) as? Boolean, s(8), s(9), d(15), d(16), d(17), d(18), d(19), d(20), d(21), d(22), c(2) as? Boolean, d(23), d(24), s(10), s(11), s(12), d(25), d(26), s(13)) }

    fun write(format: String, file: File, rows: List<ExportRow>) {
        if (format == "avro-columns") { DataFileWriter(GenericDatumWriter<GenericRecord>(columns)).use { w ->
            w.setCodec(CodecFactory.deflateCodec(6)); w.create(columns, file); var last = 0L
            for (part in rows.chunked(CHUNK)) { val all = part.map(::cells); w.append(GenericData.Record(columns).apply { put(0, part.map { r -> (r.timeMillis - last).also { last = r.timeMillis } }); for (i in all[0].indices) put(i + 1, all.map { it[i] }) }) }
        }; return }
        if (format == "json.gz") { file.writeBytes(CompressedText.encode(ExportLog.encode(rows))); return }
        DataFileWriter(GenericDatumWriter<GenericRecord>(schema)).use { w ->
            w.setCodec(CodecFactory.deflateCodec(6)); w.create(schema, file)
            for (r in rows) w.append(GenericData.Record(schema).apply {
                put("timeMillis", r.timeMillis); put("glucoseMgdl", r.glucoseMgdl); put("automatic", r.automatic); put("percentOfProfile", r.percentOfProfile)
                listOf(r.source, r.kind, r.trend, r.sensorState, r.insulinKind, r.activationType, r.bolusType, r.valueUnit, r.markerType, r.detail, r.bolusId).forEachIndexed { i, v -> put(text[i], v) }
                listOf(r.insulinU, r.programmedFastU, r.deliveredFastU, r.programmedExtendedU, r.deliveredExtendedU, r.carbsG, r.basalRateUPerH, r.basalPercent, r.durationMin, r.iobU, r.value, r.pumpIsfMgdlPerU, r.pumpIcrGPerU).forEachIndexed { i, v -> put(numbers[i], v) }
            })
        }
    }
    fun read(format: String, file: File, each: (ExportRow) -> Unit) {
        if (format == "json.gz") { ExportLog.decode(CompressedText.decode(file.readBytes(), 64 * 1024 * 1024)).forEach(each); return }
        if (format == "avro-columns") { DataFileReader(file, GenericDatumReader<GenericRecord>(columns)).use { r -> var t = 0L
            while (r.hasNext()) { val g = r.next(); val at = g.get(0) as List<*>; val c = (1 until columns.fields.size).map { g.get(it) as List<*> }; for (n in at.indices) { t += at[n] as Long; each(row(t) { c[it][n] }) } } }; return }
        if (format == "avro-shared") { DataFileReader(file, GenericDatumReader<GenericRecord>(schema)).use { r -> var g: GenericRecord? = null
            while (r.hasNext()) { g = r.next(g); val x = g!!; each(row(x.get(0) as Long) { x.get(it + 1) }) } }; return }
        DataFileReader(file, GenericDatumReader<GenericRecord>(schema)).use { r ->
            var g: GenericRecord? = null
            while (r.hasNext()) {
                g = r.next(g); val x = g!!
                fun s(k: String) = x.get(k)?.toString()
                fun d(k: String) = x.get(k) as? Double
                each(ExportRow(x.get("timeMillis") as Long, s("source")!!, s("kind")!!, x.get("glucoseMgdl") as? Int, s("trend"), s("sensorState"), d("insulinU"), s("insulinKind"), x.get("automatic") as? Boolean, s("activationType"), s("bolusType"),
                    d("programmedFastU"), d("deliveredFastU"), d("programmedExtendedU"), d("deliveredExtendedU"), d("carbsG"), d("basalRateUPerH"), d("basalPercent"), d("durationMin"), x.get("percentOfProfile") as? Boolean, d("iobU"), d("value"), s("valueUnit"), s("markerType"), s("detail"), d("pumpIsfMgdlPerU"), d("pumpIcrGPerU"), s("bolusId")))
            }
        }
    }
    /** One invented day of some 9,500 rows, most of them empty sensor places, as a CareLink pump without a Medtronic sensor leaves. */
    fun day(d: Int): List<ExportRow> {
        val a = LocalDate.of(2026, 1, 1).plusDays(d.toLong()).toEpochDay() * 86_400_000L; val r = Random(d.toLong()); val out = ArrayList<ExportRow>()
        fun care(t: Long, kind: String) = ExportRow(t, "carelink", kind)
        for (i in 0 until 288) out += ExportRow(a + 120_000 + i * 300_000L, "dexcom_clarity", "sensor_glucose", glucoseMgdl = 90 + r.nextInt(120), markerType = "EGV", detail = """{"Glucose Value (mg/dL)":"120","Timestamp":"invented"}""")
        for (i in 0 until 254) { val t = a + i * 340_000L + r.nextInt(20) * 1000
            out += care(t, "reported_basal").copy(insulinKind = "BASAL", basalRateUPerH = .6 + (i % 5) / 10.0, markerType = "BASAL_RATE"); out += care(t, "active_insulin").copy(iobU = i % 30 / 10.0, markerType = "ACTIVE_INSULIN")
            out += care(t, "algorithm").copy(markerType = "THERAPY_ALGORITHM", detail = """{"autoModeReadinessState":"NO_ACTION_REQUIRED","autoModeShieldState":"MANUAL_MODE"}""")
            out += care(t, "banner").copy(markerType = "BANNER", detail = """{"type":"TEMP_BASAL","timeRemaining":${i % 60}}"""); out += care(t, "suspend").copy(markerType = "PUMP_SUSPENDED", detail = """{"Suspend":"NORMAL_PUMPING"}""") }
        for (h in listOf(7, 10, 12, 16, 19, 22)) { val t = a + h * 3_600_000L + 14_000; out += care(t, "bolus").copy(insulinU = 3.0, insulinKind = "BOLUS", bolusType = "NORMAL", programmedFastU = 3.0, deliveredFastU = 3.0, markerType = "INSULIN"); out += care(t, "meal").copy(carbsG = 40.0, markerType = "MEAL") }
        for (i in 0 until 7_900) { val t = r.nextInt(86_400); out += care(a + t * 1000L, "sensor_glucose").copy(sensorState = "NO_DATA_FROM_PUMP", value = 0.0, valueUnit = "mg/dL", markerType = "SG", detail = """{"timeChange":"false","version":"1","relativeOffset":"-${86_400 - t}"}""") }
        return out.sortedBy { it.timeMillis }
    }
}
