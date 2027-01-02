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
 * A new field of [ExportRow] is added at the end of [FIELDS]: files written before it read as rows without it.
 */
object HistoryDay {
    private const val CHUNK = 500
    private const val VERSION = "glucowatch.history"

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
            } + "]}",
    )

    /** Writes [rows] in their order and closes nothing of the caller's. [ExportRow.meal] is never stored. */
    fun write(rows: List<ExportRow>, out: OutputStream) {
        val writer = DataFileWriter(GenericDatumWriter<GenericRecord>(SCHEMA)).setCodec(CodecFactory.deflateCodec(6)).setMeta(VERSION, 1L)
        writer.create(SCHEMA, out)
        var last = 0L
        for (start in rows.indices step CHUNK) {
            val part = rows.subList(start, minOf(start + CHUNK, rows.size))
            val record = GenericData.Record(SCHEMA)
            record.put(0, part.map { row -> (row.timeMillis - last).also { last = row.timeMillis } })
            FIELDS.forEachIndexed { i, field -> record.put(i + 1, part.map(field.of).takeIf { column -> column.any { it != null } }.orEmpty()) }
            writer.append(record)
        }
        // Not close(): that closes the caller's stream, which an atomic file still has to finish.
        writer.flush()
    }

    /**
     * Gives [each] row in turn until it answers false; with [having], only the records in which some row has one of these fields. Only one record's rows are held here. A damaged file throws.
     */
    fun read(input: InputStream, having: Set<String> = emptySet(), each: (ExportRow) -> Boolean) {
        // Of our own files nothing else can go wrong but their bytes.
        try { rows(input, having, each) } catch (e: org.apache.avro.AvroRuntimeException) { throw IOException("The stored day cannot be read", e) }
    }

    private fun rows(input: InputStream, having: Set<String>, each: (ExportRow) -> Boolean) {
        DataFileStream(input, GenericDatumReader<GenericRecord>(null, SCHEMA)).use { stream ->
            if (stream.getMetaString(VERSION) == null) throw IOException("Not a stored day")
            // A day repeats the same few words: each is held once.
            val words = HashMap<String, String>()
            var time = 0L
            while (stream.hasNext()) {
                val record = stream.next()
                val steps = record.get(0) as List<*>
                val columns = FIELDS.indices.map { record.get(it + 1) as List<*> }
                if (columns.any { it.isNotEmpty() && it.size != steps.size }) throw IOException("A column of the stored day is cut")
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
                    if (!each(row)) return
                }
            }
        }
    }

    /** Whether [input] holds exactly [rows], in their order. */
    fun holds(rows: List<ExportRow>, input: InputStream): Boolean {
        var n = 0
        read(input) { row -> (n < rows.size && rows[n] == row).also { same -> if (same) n++ else n = -1 } }
        return n == rows.size
    }
}
