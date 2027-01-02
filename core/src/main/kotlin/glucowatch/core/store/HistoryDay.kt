package glucowatch.core.store

import glucowatch.core.ExportRow
import org.apache.avro.Schema
import org.apache.avro.file.CodecFactory
import org.apache.avro.file.DataFileStream
import org.apache.avro.file.DataFileWriter
import org.apache.avro.generic.GenericData
import org.apache.avro.generic.GenericDatumReader
import org.apache.avro.generic.GenericDatumWriter
import org.apache.avro.generic.GenericRecord
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * One stored day of glucose and pump rows as an Avro file (RM45): a record holds up to [CHUNK] rows, every field as a
 * list of its own, and a field no row of the record has as an empty list. Measured on 180 invented days of Livia's size
 * (2027-01-02): half the time and two thirds of the memory of the compressed JSON it replaces, in the same space.
 *
 * Avro itself does not notice a changed byte: every record carries a checksum of its columns, and the file the number of its rows.
 *
 * A new field of [ExportRow] is added at the end of [FIELDS]: files written before it read as rows without it.
 */
object HistoryDay {
    private const val CHUNK = 500
    private const val VERSION = "glucowatch.history"
    private const val ROWS = "glucowatch.rows"
    private const val OF = "glucowatch.of"
    private const val CHECK = "check"

    private class Field(val name: String, val type: String, val of: (ExportRow) -> Any?)
    private val FIELDS = listOf(
        Field("source", "string") { it.source }, Field("kind", "string") { it.kind },
        Field("glucoseMgdl", "int") { it.glucoseMgdl }, Field("trend", "string") { it.trend }, Field("sensorState", "string") { it.sensorState },
        Field("insulinU", "double") { it.insulinU }, Field("insulinKind", "string") { it.insulinKind }, Field("automatic", "boolean") { it.automatic },
        Field("activationType", "string") { it.activationType }, Field("bolusType", "string") { it.bolusType },
        Field("programmedFastU", "double") { it.programmedFastU }, Field("deliveredFastU", "double") { it.deliveredFastU },
        Field("programmedExtendedU", "double") { it.programmedExtendedU }, Field("deliveredExtendedU", "double") { it.deliveredExtendedU },
        Field("carbsG", "double") { it.carbsG }, Field("basalRateUPerH", "double") { it.basalRateUPerH }, Field("basalPercent", "double") { it.basalPercent },
        Field("durationMin", "double") { it.durationMin }, Field("percentOfProfile", "boolean") { it.percentOfProfile }, Field("iobU", "double") { it.iobU },
        Field("value", "double") { it.value }, Field("valueUnit", "string") { it.valueUnit }, Field("markerType", "string") { it.markerType },
        Field("detail", "string") { it.detail }, Field("pumpIsfMgdlPerU", "double") { it.pumpIsfMgdlPerU }, Field("pumpIcrGPerU", "double") { it.pumpIcrGPerU },
        Field("bolusId", "string") { it.bolusId },
    )
    private val AT = FIELDS.withIndex().associate { (i, field) -> field.name to i }
    private val SCHEMA: Schema = Schema.Parser().parse(
        """{"type":"record","name":"HistoryChunk","namespace":"glucowatch","fields":[{"name":"timeStep","type":{"type":"array","items":"long"}},""" +
            FIELDS.joinToString(",") { field ->
                val type = if (field.type == "string") """{"type":"string","avro.java.string":"String"}""" else "\"${field.type}\""
                """{"name":"${field.name}","type":{"type":"array","items":["null",$type]},"default":[]}"""
            } + """,{"name":"$CHECK","type":"long"}]}""",
    )

    /** Writes [rows] in their order, made [of] what the caller names, and closes nothing of the caller's. [ExportRow.meal] is never stored. */
    fun write(rows: List<ExportRow>, out: OutputStream, of: String = "") {
        val writer = DataFileWriter(GenericDatumWriter<GenericRecord>(SCHEMA)).setCodec(CodecFactory.deflateCodec(6)).setMeta(VERSION, 1L).setMeta(ROWS, rows.size.toLong()).setMeta(OF, of)
        writer.create(SCHEMA, out)
        var last = 0L
        for (start in rows.indices step CHUNK) {
            val part = rows.subList(start, minOf(start + CHUNK, rows.size))
            val record = GenericData.Record(SCHEMA)
            record.put(0, part.map { row -> (row.timeMillis - last).also { last = row.timeMillis } })
            FIELDS.forEachIndexed { i, field -> record.put(i + 1, part.map(field.of).takeIf { column -> column.any { it != null } }.orEmpty()) }
            record.put(CHECK, sum(record))
            writer.append(record)
        }
        // Not close(): that closes the caller's stream, which an atomic file still has to finish.
        writer.flush()
    }

    /** CRC-32 of what is put in. On Android each update is a call out of the runtime: the bytes are gathered first. */
    private class Sum {
        private val crc = java.util.zip.CRC32(); private val held = ByteArray(8_192); private var n = 0
        fun byte(value: Int) { if (n == held.size) flush(); held[n++] = value.toByte() }
        fun number(value: Long) { var left = value; repeat(8) { byte(left.toInt()); left = left ushr 8 } }
        fun word(text: String) { number(text.length.toLong()); for (c in text) { byte(c.code); byte(c.code shr 8) } }
        private fun flush() { crc.update(held, 0, n); n = 0 }
        fun value(): Long { flush(); return crc.value }
    }

    /** Of the times and of each column that has a value, by name: a column this version adds later is empty in an older file and changes nothing. */
    private fun sum(record: GenericRecord): Long {
        val sum = Sum()
        fun column(name: String, values: List<*>) {
            sum.word(name); sum.number(values.size.toLong())
            for (value in values) when (value) {
                null -> sum.byte(0)
                is Boolean -> sum.byte(if (value) 2 else 1)
                is Int -> { sum.byte(3); sum.number(value.toLong()) }
                is Long -> { sum.byte(4); sum.number(value) }
                is Double -> { sum.byte(5); sum.number(value.toRawBits()) }
                else -> { sum.byte(6); sum.word(value.toString()) }
            }
        }
        column("timeStep", record.get(0) as List<*>)
        FIELDS.forEachIndexed { i, field -> (record.get(i + 1) as List<*>).let { if (it.isNotEmpty()) column(field.name, it) } }
        return sum.value()
    }

    /**
     * Gives [each] row in turn until it answers false; with [having], only the records in which some row has one of these fields. Only one
     * record's rows are held here. A damaged file throws an [IOException], after the rows of the records before the damage were given.
     * False, and no row, when the file was not made [of] what the caller names.
     */
    fun read(input: InputStream, having: Set<String> = emptySet(), of: String? = null, each: (ExportRow) -> Boolean): Boolean = rows(input, having, of, each)

    /** Changed bytes make the decoder fail in many ways: each of them means that the file is damaged. */
    private inline fun <T> decoding(what: () -> T): T = try { what() } catch (e: RuntimeException) { throw IOException("The stored day cannot be read", e) }

    private fun rows(input: InputStream, having: Set<String>, of: String?, each: (ExportRow) -> Boolean): Boolean {
        decoding { DataFileStream(input, GenericDatumReader<GenericRecord>(null, SCHEMA)) }.use { stream ->
            if (stream.getMetaString(VERSION) == null) throw IOException("Not a stored day")
            if (of != null && stream.getMetaString(OF) != of) return false
            val all = decoding { stream.getMetaLong(ROWS) }; var seen = 0L
            // A day repeats the same few words: each is held once.
            val words = HashMap<String, String>()
            var time = 0L
            while (decoding { stream.hasNext() }) {
                val record = decoding { stream.next() }
                if (sum(record) != record.get(CHECK)) throw IOException("The stored rows are not what was written")
                val steps = record.get(0) as List<*>
                val columns = FIELDS.indices.map { record.get(it + 1) as List<*> }
                if (columns.any { it.isNotEmpty() && it.size != steps.size }) throw IOException("A column of the stored day is cut")
                seen += steps.size
                if (having.isNotEmpty() && having.all { columns[AT.getValue(it)].isEmpty() }) { for (step in steps) time += step as Long; continue }
                for (n in steps.indices) {
                    time += steps[n] as Long
                    fun cell(name: String): Any? = columns[AT.getValue(name)].let { if (it.isEmpty()) null else it[n] }
                    fun text(name: String): String? {
                        val word = cell(name)?.toString() ?: return null
                        if (words.size >= 2_000) words.clear()
                        return words.getOrPut(word) { word }
                    }
                    fun number(name: String) = cell(name) as Double?
                    val row = ExportRow(
                        timeMillis = time,
                        source = text("source") ?: throw IOException("A stored row has no source"),
                        kind = text("kind") ?: throw IOException("A stored row has no kind"),
                        glucoseMgdl = cell("glucoseMgdl") as Int?,
                        trend = text("trend"),
                        sensorState = text("sensorState"),
                        insulinU = number("insulinU"),
                        insulinKind = text("insulinKind"),
                        automatic = cell("automatic") as Boolean?,
                        activationType = text("activationType"),
                        bolusType = text("bolusType"),
                        programmedFastU = number("programmedFastU"),
                        deliveredFastU = number("deliveredFastU"),
                        programmedExtendedU = number("programmedExtendedU"),
                        deliveredExtendedU = number("deliveredExtendedU"),
                        carbsG = number("carbsG"),
                        basalRateUPerH = number("basalRateUPerH"),
                        basalPercent = number("basalPercent"),
                        durationMin = number("durationMin"),
                        percentOfProfile = cell("percentOfProfile") as Boolean?,
                        iobU = number("iobU"),
                        value = number("value"),
                        valueUnit = text("valueUnit"),
                        markerType = text("markerType"),
                        detail = text("detail"),
                        pumpIsfMgdlPerU = number("pumpIsfMgdlPerU"),
                        pumpIcrGPerU = number("pumpIcrGPerU"),
                        bolusId = text("bolusId"),
                    )
                    if (!each(row)) return true
                }
            }
            if (seen != all) throw IOException("The stored day has $seen of its $all rows")
        }
        return true
    }
}
