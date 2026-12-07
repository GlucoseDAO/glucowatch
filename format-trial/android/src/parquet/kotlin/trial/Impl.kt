package trial

import java.io.File

val FORMAT: Format? = ParquetFormat

object ParquetFormat : Format {
    init { System.setProperty("org.xerial.snappy.purejava", "true") }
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
