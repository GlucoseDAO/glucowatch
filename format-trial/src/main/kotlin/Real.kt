package trial

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.measureNanoTime

/** Real recordings: each column of a published 5-minute record as its own track of (time, double). */
interface DFormat {
    val name: String; val ext: String
    fun write(file: File, t: LongArray, v: DoubleArray)
    fun read(file: File): Pair<Int, Double>
    /** Every row as stored, in file order. */
    fun rows(file: File): Pair<LongArray, DoubleArray>
    /** Add rows to an existing file as they are, whatever their times. */
    fun appendRows(file: File, t: LongArray, v: DoubleArray)
}

object AvroD : DFormat {
    override val name = "Avro"; override val ext = "avro"
    private val schema = org.apache.avro.Schema.Parser().parse(
        """{"type":"record","name":"Sample","fields":[{"name":"t","type":"long"},{"name":"v","type":"double"}]}""")
    override fun write(file: File, t: LongArray, v: DoubleArray) {
        org.apache.avro.file.DataFileWriter(org.apache.avro.generic.GenericDatumWriter<org.apache.avro.generic.GenericRecord>(schema))
            .setCodec(org.apache.avro.file.CodecFactory.deflateCodec(6)).create(schema, file).use { w ->
                val r = org.apache.avro.generic.GenericData.Record(schema)
                for (i in t.indices) { r.put(0, t[i]); r.put(1, v[i]); w.append(r) }
            }
    }
    override fun read(file: File): Pair<Int, Double> {
        var n = 0; var sum = 0.0
        org.apache.avro.file.DataFileReader(file, org.apache.avro.generic.GenericDatumReader<org.apache.avro.generic.GenericRecord>()).use { rd ->
            var r: org.apache.avro.generic.GenericRecord? = null
            while (rd.hasNext()) { r = rd.next(r); n++; sum += r.get(1) as Double }
        }
        return n to sum
    }
    override fun rows(file: File): Pair<LongArray, DoubleArray> {
        val t = ArrayList<Long>(); val v = ArrayList<Double>()
        org.apache.avro.file.DataFileReader(file, org.apache.avro.generic.GenericDatumReader<org.apache.avro.generic.GenericRecord>()).use { rd ->
            var r: org.apache.avro.generic.GenericRecord? = null
            while (rd.hasNext()) { r = rd.next(r); t.add(r.get(0) as Long); v.add(r.get(1) as Double) }
        }
        return t.toLongArray() to v.toDoubleArray()
    }
    override fun appendRows(file: File, t: LongArray, v: DoubleArray) {
        org.apache.avro.file.DataFileWriter(org.apache.avro.generic.GenericDatumWriter<org.apache.avro.generic.GenericRecord>(schema)).appendTo(file).use { w ->
            val r = org.apache.avro.generic.GenericData.Record(schema)
            for (i in t.indices) { r.put(0, t[i]); r.put(1, v[i]); w.append(r) }
        }
    }
}

object TsFileD : DFormat {
    override val name = "TsFile"; override val ext = "tsfile"
    private const val DEVICE = "body"; private const val M = "v"
    override fun write(file: File, t: LongArray, v: DoubleArray) {
        file.delete()
        org.apache.tsfile.write.TsFileWriter(file).use { w ->
            val schemas = listOf<org.apache.tsfile.write.schema.IMeasurementSchema>(org.apache.tsfile.write.schema.MeasurementSchema(M,
                org.apache.tsfile.enums.TSDataType.DOUBLE, org.apache.tsfile.file.metadata.enums.TSEncoding.GORILLA))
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
    override fun read(file: File): Pair<Int, Double> {
        var n = 0; var sum = 0.0
        org.apache.tsfile.read.TsFileSequenceReader(file.path).use { seq ->
            org.apache.tsfile.read.TsFileReader(seq).use { rd ->
                val data = rd.query(org.apache.tsfile.read.expression.QueryExpression.create(arrayListOf(org.apache.tsfile.read.common.Path(DEVICE, M, true)), null))
                while (data.hasNext()) { val r = data.next(); n++; sum += r.fields[0].doubleV }
            }
        }
        return n to sum
    }
    override fun rows(file: File): Pair<LongArray, DoubleArray> {
        val t = ArrayList<Long>(); val v = ArrayList<Double>()
        org.apache.tsfile.read.TsFileSequenceReader(file.path).use { seq ->
            org.apache.tsfile.read.TsFileReader(seq).use { rd ->
                val data = rd.query(org.apache.tsfile.read.expression.QueryExpression.create(arrayListOf(org.apache.tsfile.read.common.Path(DEVICE, M, true)), null))
                while (data.hasNext()) { val r = data.next(); t.add(r.timestamp); v.add(r.fields[0].doubleV) }
            }
        }
        return t.toLongArray() to v.toDoubleArray()
    }
    override fun appendRows(file: File, t: LongArray, v: DoubleArray) {
        org.apache.tsfile.write.writer.ForceAppendTsFileWriter(file).use { fw ->
            fw.doTruncate()
            org.apache.tsfile.write.TsFileWriter(fw).use { w ->
                val schemas = listOf<org.apache.tsfile.write.schema.IMeasurementSchema>(org.apache.tsfile.write.schema.MeasurementSchema(M,
                    org.apache.tsfile.enums.TSDataType.DOUBLE, org.apache.tsfile.file.metadata.enums.TSEncoding.GORILLA))
                w.registerTimeseries(org.apache.tsfile.read.common.Path(DEVICE), schemas)
                val tablet = org.apache.tsfile.write.record.Tablet(DEVICE, schemas)
                for (i in t.indices) { val row = tablet.rowSize; tablet.addTimestamp(row, t[i]); tablet.addValue(M, row, v[i])
                    if (tablet.rowSize == tablet.maxRowNumber) { w.writeTree(tablet); tablet.reset() } }
                if (tablet.rowSize != 0) { w.writeTree(tablet); tablet.reset() }
            }
        }
    }
}

object ParquetD : DFormat {
    override val name = "Parquet"; override val ext = "parquet"
    private val schema = org.apache.parquet.schema.MessageType("sample",
        org.apache.parquet.schema.PrimitiveType(org.apache.parquet.schema.Type.Repetition.REQUIRED, org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT64, "t"),
        org.apache.parquet.schema.PrimitiveType(org.apache.parquet.schema.Type.Repetition.REQUIRED, org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.DOUBLE, "v"))
    private class Row { var t = 0L; var v = 0.0 }
    override fun write(file: File, t: LongArray, v: DoubleArray) {
        file.delete()
        blue.strategic.parquet.ParquetWriter.writeFile<Row>(schema, file) { rec, out -> out.write("t", rec.t); out.write("v", rec.v) }
            .use { w -> val rec = Row(); for (i in t.indices) { rec.t = t[i]; rec.v = v[i]; w.write(rec) } }
    }
    override fun read(file: File): Pair<Int, Double> {
        var n = 0; var sum = 0.0
        blue.strategic.parquet.ParquetReader.streamContent(file, object : blue.strategic.parquet.Hydrator<Row, Row, Array<String>> {
            override fun start() = Row()
            override fun add(target: Row, field: Array<String>, value: Any): Row { if (field[0] == "t") target.t = value as Long else target.v = value as Double; return target }
            override fun finish(target: Row) = target
        }).use { s -> s.forEach { n++; sum += it.v } }
        return n to sum
    }
    override fun rows(file: File): Pair<LongArray, DoubleArray> {
        val t = ArrayList<Long>(); val v = ArrayList<Double>()
        blue.strategic.parquet.ParquetReader.streamContent(file, object : blue.strategic.parquet.Hydrator<Row, Row, Array<String>> {
            override fun start() = Row()
            override fun add(target: Row, field: Array<String>, value: Any): Row { if (field[0] == "t") target.t = value as Long else target.v = value as Double; return target }
            override fun finish(target: Row) = target
        }).use { s -> s.forEach { t.add(it.t); v.add(it.v) } }
        return t.toLongArray() to v.toDoubleArray()
    }
    override fun appendRows(file: File, t: LongArray, v: DoubleArray): Unit = throw UnsupportedOperationException("a Parquet file is written once")
}

/** DIR holds NAME.t.bin (int64 epoch ms, little-endian) and NAME.v.bin (float64) per track, written by the Python step. */
fun real(dir: File, out: File) {
    out.deleteRecursively(); out.mkdirs()
    val tracks = dir.listFiles()!!.filter { it.name.endsWith(".t.bin") }.map { it.name.removeSuffix(".t.bin") }.sorted().associateWith { id ->
        val tb = ByteBuffer.wrap(File(dir, "$id.t.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
        val vb = ByteBuffer.wrap(File(dir, "$id.v.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer()
        LongArray(tb.remaining()).also { tb.get(it) } to DoubleArray(vb.remaining()).also { vb.get(it) }
    }
    val rows = tracks.values.sumOf { it.first.size }
    println("tracks=${tracks.size} rows=$rows span_days=${tracks.values.maxOf { it.first.last() } / 86_400_000 - tracks.values.minOf { it.first.first() } / 86_400_000}")
    val month = 30L * 86_400_000
    println("layout\tformat\tfiles\tbytes\tbytes_per_row\twrite_ms\tread_everything_ms\tread_one_month_all_tracks_ms\tread_glucose_all_years_ms\tcheck")
    for (layout in listOf("one file per track", "one file per track per month")) for (f in listOf(AvroD, TsFileD, ParquetD)) {
        val base = File(out, "${layout.replace(' ', '_')}/${f.ext}")
        // Split each track into its files once, outside the timings.
        val parts = tracks.mapValues { (_, tv) ->
            if (layout == "one file per track") listOf(0L to tv) else tv.first.indices.groupBy { tv.first[it] / month }.map { (m, idx) ->
                m to (LongArray(idx.size) { tv.first[idx[it]] } to DoubleArray(idx.size) { tv.second[idx[it]] }) }
        }
        fun file(id: String, m: Long) = File(base, "$id/$m.${f.ext}").apply { parentFile.mkdirs() }
        try {
            File(base, "warm.${f.ext}").let { w -> w.parentFile.mkdirs(); val p = tracks.values.first(); f.write(w, p.first.copyOf(500), p.second.copyOf(500)); f.read(w); w.delete(); File(w.parent, "." + w.name + ".crc").delete() }
            val write = measureNanoTime { parts.forEach { (id, ps) -> ps.forEach { (m, tv) -> f.write(file(id, m), tv.first, tv.second) } } }
            val files = base.walkTopDown().filter { it.isFile && it.name.endsWith("." + f.ext) }.toList()
            val bytes = files.sumOf { it.length() }
            var n = 0; var sum = 0.0
            val readAll = measureNanoTime { parts.forEach { (id, ps) -> ps.forEach { (m, _) -> val r = f.read(file(id, m)); n += r.first; sum += r.second } } }
            val want = tracks.values.sumOf { it.second.sum() }
            val midMonth = parts.getValue("glucose").let { it[it.size / 2].first }
            val oneMonth = if (layout == "one file per track") -1L else measureNanoTime { parts.forEach { (id, ps) -> if (ps.any { it.first == midMonth }) f.read(file(id, midMonth)) } }
            val glucose = measureNanoTime { parts.getValue("glucose").forEach { (m, _) -> f.read(file("glucose", m)) } }
            val ok = n == rows && Math.abs(sum - want) < 1e-6 * Math.abs(want)
            println("$layout\t${f.name}\t${files.size}\t$bytes\t${"%.2f".format(bytes.toDouble() / rows)}\t${ms(write)}\t${ms(readAll)}\t${if (oneMonth < 0) "-" else ms(oneMonth)}\t${ms(glucose)}\t${if (ok) "ok" else "MISMATCH n=$n/$rows"}")
        } catch (e: Throwable) { println("$layout\t${f.name}\tFAILED: ${e::class.simpleName}: ${e.message?.take(200)}") }
    }
}
