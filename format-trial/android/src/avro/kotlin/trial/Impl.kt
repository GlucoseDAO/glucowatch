package trial

import java.io.File

/** Rows in a time window, by the format's own time filter; null where it has none. */
val WINDOW: ((java.io.File, Long, Long) -> Int)? = null

val FORMAT: Format? = AvroFormat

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

val DFORMAT: DFormat? = AvroD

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
