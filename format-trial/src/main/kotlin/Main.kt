package trial

import java.io.File
import kotlin.system.measureNanoTime

/** One track file format: a day of (time, value) rows written, read back, and one row appended. */
interface Format {
    val name: String
    val ext: String
    fun write(file: File, t: LongArray, v: IntArray)
    /** Returns row count and a checksum of every value, so a wrong read is seen. */
    fun read(file: File): Pair<Int, Long>
    fun append(file: File, t: Long, v: Int)
}

object AvroFormat : Format {
    override val name = "Avro (avro-android 1.12.2, deflate)"; override val ext = "avro"
    private val schema = org.apache.avro.Schema.Parser().parse(
        """{"type":"record","name":"Sample","fields":[{"name":"t","type":"long"},{"name":"v","type":"int"}]}""")
    private fun writer() = org.apache.avro.file.DataFileWriter(org.apache.avro.generic.GenericDatumWriter<org.apache.avro.generic.GenericRecord>(schema))
    override fun write(file: File, t: LongArray, v: IntArray) {
        writer().setCodec(org.apache.avro.file.CodecFactory.deflateCodec(6)).create(schema, file).use { w ->
            val r = org.apache.avro.generic.GenericData.Record(schema)
            for (i in t.indices) { r.put(0, t[i]); r.put(1, v[i]); w.append(r) }
        }
    }
    override fun read(file: File): Pair<Int, Long> {
        var n = 0; var sum = 0L
        org.apache.avro.file.DataFileReader(file, org.apache.avro.generic.GenericDatumReader<org.apache.avro.generic.GenericRecord>()).use { rd ->
            var r: org.apache.avro.generic.GenericRecord? = null
            while (rd.hasNext()) { r = rd.next(r); n++; sum += (r.get(1) as Int) + (r.get(0) as Long) % 1000 }
        }
        return n to sum
    }
    override fun append(file: File, t: Long, v: Int) {
        writer().appendTo(file).use { w -> val r = org.apache.avro.generic.GenericData.Record(schema); r.put(0, t); r.put(1, v); w.append(r) }
    }
}

object TsFileFormat : Format {
    override val name = "TsFile 2.5.0 (TS_2DIFF)"; override val ext = "tsfile"
    private const val DEVICE = "body"; private const val M = "v"
    private fun schema() = org.apache.tsfile.write.schema.MeasurementSchema(M, org.apache.tsfile.enums.TSDataType.INT32,
        org.apache.tsfile.file.metadata.enums.TSEncoding.TS_2DIFF)
    override fun write(file: File, t: LongArray, v: IntArray) {
        org.apache.tsfile.write.TsFileWriter(file).use { w ->
            val schemas = listOf<org.apache.tsfile.write.schema.IMeasurementSchema>(schema())
            w.registerTimeseries(org.apache.tsfile.read.common.Path(DEVICE), schemas)
            val tablet = org.apache.tsfile.write.record.Tablet(DEVICE, schemas)
            for (i in t.indices) {
                val row = tablet.rowSize
                tablet.addTimestamp(row, t[i]); tablet.addValue(M, row, v[i])
                if (tablet.rowSize == tablet.maxRowNumber) { w.writeTree(tablet); tablet.reset() }
            }
            if (tablet.rowSize != 0) { w.writeTree(tablet); tablet.reset() }
        }
    }
    override fun read(file: File): Pair<Int, Long> {
        var n = 0; var sum = 0L
        org.apache.tsfile.read.TsFileSequenceReader(file.path).use { seq ->
            org.apache.tsfile.read.TsFileReader(seq).use { rd ->
                val paths = arrayListOf(org.apache.tsfile.read.common.Path(DEVICE, M, true))
                val data = rd.query(org.apache.tsfile.read.expression.QueryExpression.create(paths, null))
                while (data.hasNext()) { val r = data.next(); n++; sum += r.fields[0].intV + r.timestamp % 1000 }
            }
        }
        return n to sum
    }
    override fun append(file: File, t: Long, v: Int) {
        org.apache.tsfile.write.writer.ForceAppendTsFileWriter(file).use { fw ->
            fw.doTruncate()
            org.apache.tsfile.write.TsFileWriter(fw).use { w ->
                w.registerTimeseries(org.apache.tsfile.read.common.Path(DEVICE), schema())
                val r = org.apache.tsfile.write.record.TSRecord(DEVICE, t)
                r.addTuple(org.apache.tsfile.write.record.datapoint.IntDataPoint(M, v))
                w.writeRecord(r)
            }
        }
    }
}

object ParquetFormat : Format {
    override val name = "Parquet (parquet-floor 2.5)"; override val ext = "parquet"
    private val schema = org.apache.parquet.schema.MessageType("sample",
        org.apache.parquet.schema.PrimitiveType(org.apache.parquet.schema.Type.Repetition.REQUIRED,
            org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT64, "t"),
        org.apache.parquet.schema.PrimitiveType(org.apache.parquet.schema.Type.Repetition.REQUIRED,
            org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT32, "v"))
    override fun write(file: File, t: LongArray, v: IntArray) {
        file.delete()
        blue.strategic.parquet.ParquetWriter.writeFile<LongArray>(schema, file) { rec, out ->
            out.write("t", rec[0]); out.write("v", rec[1].toInt())
        }.use { w -> val rec = LongArray(2); for (i in t.indices) { rec[0] = t[i]; rec[1] = v[i].toLong(); w.write(rec) } }
    }
    private fun rows(file: File): List<LongArray> =
        blue.strategic.parquet.ParquetReader.streamContent(file, object : blue.strategic.parquet.Hydrator<LongArray, LongArray, Array<String>> {
            override fun start() = LongArray(2)
            override fun add(target: LongArray, field: Array<String>, value: Any): LongArray {
                if (field[0] == "t") target[0] = value as Long else target[1] = (value as Int).toLong(); return target
            }
            override fun finish(target: LongArray) = target
        }).use { it.toList() }
    override fun read(file: File): Pair<Int, Long> { val r = rows(file); return r.size to r.sumOf { it[1] + it[0] % 1000 } }
    /** A Parquet file is written once: appending means reading the day and writing it again. */
    override fun append(file: File, t: Long, v: Int) {
        val r = rows(file); write(file, LongArray(r.size + 1) { if (it < r.size) r[it][0] else t }, IntArray(r.size + 1) { if (it < r.size) r[it][1].toInt() else v })
    }
}

const val DAY = 86_400_000L
fun ms(nanos: Long) = "%.1f".format(nanos / 1e6)

fun main(args: Array<String>) {
    if (args.getOrNull(0) == "real") return real(File(args[1]), File(args[2]))
    if (args.getOrNull(0) == "late") return late(File(args[1]), File(args[2]))
    if (args.getOrNull(0) == "batch") return batch(File(args[1]))
    val out = File(args.getOrElse(0) { "build/trial" }); out.deleteRecursively(); out.mkdirs()
    val days = args.getOrElse(1) { "365" }.toInt()
    val start = 1_767_225_600_000L // 2026-01-01T00:00Z
    val rnd = java.util.Random(7)
    // Three synthetic tracks, shaped like the real ones: slow-moving values with noise.
    data class Track(val id: String, val perDay: (Int) -> Pair<LongArray, IntArray>?)
    var g = 120.0; var h = 62.0
    val tracks = listOf(
        Track("glucose") { d -> LongArray(288) { start + d * DAY + it * 300_000L } to IntArray(288) { g = (g + rnd.nextGaussian() * 4).coerceIn(45.0, 320.0); g.toInt() } },
        Track("heartrate") { d -> LongArray(1440) { start + d * DAY + it * 60_000L } to IntArray(1440) { h = (h + rnd.nextGaussian() * 2).coerceIn(45.0, 150.0); h.toInt() } },
        // 100 one-hour workouts in the year, one sample a second.
        Track("workout_hr") { d -> if (d % (days / 100).coerceAtLeast(1) != 0) null else { var w = 110.0
            LongArray(3600) { start + d * DAY + 61_200_000L + it * 1000L } to IntArray(3600) { w = (w + rnd.nextGaussian() * 1.2).coerceIn(80.0, 190.0); w.toInt() } } },
    )
    val data = tracks.associate { tr -> tr.id to (0 until days).mapNotNull { d -> tr.perDay(d)?.let { d to it } } }
    val formats = listOf(AvroFormat, TsFileFormat, ParquetFormat)
    // One file per track for the whole year: separates a format's cost per file from its cost per row.
    println("format\ttrack\trows\tbytes\tbytes_per_row\twrite_ms\tread_ms\tappend_one_row_ms\tcheck   (one file per track)")
    for (f in formats) for ((id, dayRows) in data) {
        val t = dayRows.flatMap { it.second.first.asList() }.toLongArray(); val v = dayRows.flatMap { it.second.second.asList() }.toIntArray()
        val file = File(out, "single/$id.${f.ext}").apply { parentFile.mkdirs() }
        try {
            val warm = File(out, "single/warm.${f.ext}"); f.write(warm, t.copyOf(2000), v.copyOf(2000)); f.read(warm); warm.delete()
            val write = measureNanoTime { f.write(file, t, v) }
            var r = 0 to 0L; val read = measureNanoTime { r = f.read(file) }
            val bytes = file.length()
            val append = measureNanoTime { f.append(file, t.last() + 1000, 77) }
            println("${f.name}\t$id\t${t.size}\t$bytes\t${"%.2f".format(bytes.toDouble() / t.size)}\t${ms(write)}\t${ms(read)}\t${ms(append)}\t${if (r.first == t.size && f.read(file).first == t.size + 1) "ok" else "MISMATCH"}")
        } catch (e: Throwable) { println("${f.name}\t$id\tFAILED: ${e::class.simpleName}: ${e.message?.take(200)}") }
    }
    // Where a day file's time goes: open-and-close with one row, against a full day.
    for (f in formats) {
        val file = File(out, "single/one.${f.ext}"); val t1 = longArrayOf(start); val v1 = intArrayOf(60)
        repeat(20) { f.write(file, t1, v1) }
        val one = measureNanoTime { repeat(100) { f.write(file, t1, v1) } } / 100
        println("${f.name}\twrite a file holding one row\t${ms(one)} ms")
    }
    println("format\ttrack\tfiles\trows\tbytes\tbytes_per_row\twrite_ms\tread_all_ms\tread_one_day_ms\tread_30_days_ms\tappend_one_row_ms\tcheck")
    for (f in formats) for ((id, dayRows) in data) {
        val dir = File(out, "${f.ext}/$id").apply { mkdirs() }
        fun file(d: Int) = File(dir, "day-%03d.${f.ext}".format(d))
        try {
            // Warm the code paths once on a throwaway file, so the timings are not class loading.
            File(dir, "warm.${f.ext}").let { w -> f.write(w, dayRows[0].second.first, dayRows[0].second.second); f.read(w); f.append(w, dayRows[0].second.first.last() + 1, 1); w.delete(); File(w.path + ".crc").delete() }
            val write = measureNanoTime { for ((d, tv) in dayRows) f.write(file(d), tv.first, tv.second) }
            val bytes = dir.listFiles()!!.filter { it.name.endsWith(f.ext) }.sumOf { it.length() }
            val rows = dayRows.sumOf { it.second.first.size }
            var n = 0; var sum = 0L
            val readAll = measureNanoTime { for ((d, _) in dayRows) { val r = f.read(file(d)); n += r.first; sum += r.second } }
            val want = dayRows.sumOf { (_, tv) -> tv.second.indices.sumOf { tv.second[it] + tv.first[it] % 1000 } }
            val oneDay = measureNanoTime { f.read(file(dayRows[dayRows.size / 2].first)) }
            val month = measureNanoTime { dayRows.take(30).forEach { f.read(file(it.first)) } }
            val last = dayRows.last()
            val append = measureNanoTime { f.append(file(last.first), last.second.first.last() + 1000, 77) }
            val after = f.read(file(last.first)).first
            val ok = n == rows && sum == want && after == last.second.first.size + 1
            println("${f.name}\t$id\t${dayRows.size}\t$rows\t$bytes\t${"%.2f".format(bytes.toDouble() / rows)}\t${ms(write)}\t${ms(readAll)}\t${ms(oneDay)}\t${ms(month)}\t${ms(append)}\t${if (ok) "ok" else "MISMATCH rows=$n/$rows sum=$sum/$want after=$after"}")
        } catch (e: Throwable) {
            println("${f.name}\t$id\tFAILED: ${e::class.simpleName}: ${e.message?.take(200)}")
        }
    }
}
