package glucowatch.core.store

import org.apache.avro.Schema
import org.apache.avro.file.DataFileStream
import org.apache.avro.file.DataFileWriter
import org.apache.avro.generic.GenericData
import org.apache.avro.generic.GenericDatumReader
import org.apache.avro.generic.GenericDatumWriter
import org.apache.avro.generic.GenericRecord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * One commit record: the segments it makes visible and those it retires. [parent] is the checksum of the
 * commit file before it, so the chain cannot be reordered or have a link swapped. A [snapshot] names every
 * visible segment itself, so the commits before it are no longer needed to know the state.
 */
internal data class Commit(
    val sequence: Long,
    val parent: String?,
    val time: Long,
    val note: String,
    val snapshot: Boolean,
    val adds: List<Segment>,
    val retires: List<String>,
    val tombstones: List<Tombstone> = emptyList(),
) {
    /** A checksum over every field, stored in the record: a commit that was cut short or altered does not decode. */
    private fun check(): String = TrackStore.sha256(buildString {
        fun put(value: Any?) { append(value).append('\u001f') }
        put(sequence); put(parent); put(time); put(note); put(snapshot)
        for (s in adds) {
            put(s.file); put(s.sha256); put(s.bytes); put(s.rows); put(s.schema); put(s.from); put(s.until)
            put(s.spec.owner); put(s.spec.signal); put(s.spec.source); put(s.spec.unit); put(s.spec.shape); put(s.spec.batch); put(s.spec.kind); put(s.spec.member); put(s.spec.input)
        }
        put("retires"); retires.forEach(::put)
        put("tombstones"); for (t in tombstones) { put(t.owner); put(t.signal); put(t.from); put(t.until); put(t.time) }
        put(FORMAT)
    }.toByteArray())

    fun encode(): ByteArray {
        val record = GenericData.Record(SCHEMA)
        record.put("sequence", sequence)
        record.put("parent", parent)
        record.put("time", time)
        record.put("note", note)
        record.put("snapshot", snapshot)
        record.put("adds", adds.map { s ->
            GenericData.Record(SEGMENT).apply {
                put("file", s.file); put("sha256", s.sha256); put("bytes", s.bytes); put("rows", s.rows)
                put("schema", s.schema); put("from", s.from); put("until", s.until)
                put("owner", s.spec.owner); put("signal", s.spec.signal); put("source", s.spec.source)
                put("unit", s.spec.unit); put("shape", s.spec.shape.name); put("batch", s.spec.batch); put("kind", s.spec.kind.name)
                put("member", s.spec.member); put("input", s.spec.input)
            }
        })
        record.put("retires", retires)
        record.put("format", FORMAT)
        record.put("tombstones", tombstones.map { t ->
            GenericData.Record(TOMBSTONE).apply {
                put("owner", t.owner); put("signal", t.signal); put("from", t.from); put("until", t.until); put("time", t.time)
            }
        })
        record.put("check", check())
        val out = ByteArrayOutputStream()
        DataFileWriter(GenericDatumWriter<GenericRecord>(SCHEMA)).create(SCHEMA, out).use { it.append(record) }
        return out.toByteArray()
    }

    companion object {
        private val SCHEMA: Schema = Schema.Parser().parse(
            """{"type":"record","name":"Commit","namespace":"glucowatch.store","fields":[
            {"name":"sequence","type":"long"},
            {"name":"parent","type":["null","string"],"default":null},
            {"name":"time","type":"long"},
            {"name":"note","type":"string"},
            {"name":"snapshot","type":"boolean"},
            {"name":"adds","type":{"type":"array","items":{"type":"record","name":"Segment","fields":[
              {"name":"file","type":"string"},{"name":"sha256","type":"string"},
              {"name":"bytes","type":"long"},{"name":"rows","type":"long"},{"name":"schema","type":"int"},
              {"name":"from","type":"long"},{"name":"until","type":"long"},
              {"name":"owner","type":"string"},{"name":"signal","type":"string"},{"name":"source","type":"string"},
              {"name":"unit","type":"string"},{"name":"shape","type":"string"},{"name":"batch","type":"string"},{"name":"kind","type":"string"},{"name":"member","type":"string"},{"name":"input","type":"string"}]}}},
            {"name":"retires","type":{"type":"array","items":"string"}},
            {"name":"format","type":"int"},
            {"name":"tombstones","type":{"type":"array","items":{"type":"record","name":"Tombstone","fields":[
              {"name":"owner","type":"string"},{"name":"signal","type":"string"},
              {"name":"from","type":"long"},{"name":"until","type":"long"},{"name":"time","type":"long"}]}}},
            {"name":"check","type":"string"}]}""",
        )
        private val SEGMENT: Schema = SCHEMA.getField("adds").schema().elementType
        private val TOMBSTONE: Schema = SCHEMA.getField("tombstones").schema().elementType

        /** The layout of a commit record. An app that meets a newer one refuses the store rather than guess. */
        const val FORMAT = 1

        fun decode(bytes: ByteArray): Commit {
            val record = DataFileStream(ByteArrayInputStream(bytes), GenericDatumReader<GenericRecord>(SCHEMA)).use { reader ->
                val first = reader.next()
                if (reader.hasNext()) throw IOException("More than one record in a commit")
                first
            }
            if (record.get("format") as Int != FORMAT) throw IOException("A commit of format ${record.get("format")}, which this version cannot read")
            val commit = Commit(
                sequence = record.get("sequence") as Long,
                parent = record.get("parent")?.toString(),
                time = record.get("time") as Long,
                note = record.get("note").toString(),
                snapshot = record.get("snapshot") as Boolean,
                adds = (record.get("adds") as Collection<*>).map { it as GenericRecord }.map { s ->
                    Segment(
                        file = s.get("file").toString(), sha256 = s.get("sha256").toString(),
                        bytes = s.get("bytes") as Long, rows = s.get("rows") as Long,
                        spec = SegmentSpec(
                            owner = s.get("owner").toString(), signal = s.get("signal").toString(),
                            source = s.get("source").toString(), unit = s.get("unit").toString(),
                            shape = Shape.valueOf(s.get("shape").toString()), batch = s.get("batch").toString(),
                            kind = Kind.valueOf(s.get("kind").toString()),
                            member = s.get("member").toString(), input = s.get("input").toString(),
                        ),
                        schema = s.get("schema") as Int, from = s.get("from") as Long, until = s.get("until") as Long,
                    )
                },
                retires = (record.get("retires") as Collection<*>).map { it.toString() },
                tombstones = (record.get("tombstones") as Collection<*>).map { it as GenericRecord }.map { t ->
                    Tombstone(t.get("owner").toString(), t.get("signal").toString(), t.get("from") as Long, t.get("until") as Long, t.get("time") as Long)
                },
            )
            if (record.get("check").toString() != commit.check()) throw IOException("The commit does not match its own checksum")
            return commit
        }
    }
}
