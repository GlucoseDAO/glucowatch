package glucowatch.core.store

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/**
 * A small Parquet writer for the export (docs/multimodal-storage.md, step 8): flat columns, PLAIN values,
 * one data page (version 1) per [PAGE_ROWS] values, pages compressed with GZIP or left as they are, and the
 * footer written in Thrift's compact form by hand. It writes nothing else of the format: no dictionary, no
 * nested or repeated columns, no statistics, no page index. Any Parquet reader reads that subset; the
 * export's check reads it back with three of them (`scripts/parquet_export_check.py`).
 *
 * Kept here rather than taken from parquet-java, whose writer needs Hadoop's types and Snappy at run time.
 */
class ParquetWriter(
    private val out: OutputStream,
    private val columns: List<ParquetColumn>,
    private val metadata: Map<String, String> = emptyMap(),
    private val gzip: Boolean = true,
) : Closeable {
    private var offset = 0L
    private val groups = ArrayList<GroupMeta>()
    private var closed = false

    init {
        require(columns.isNotEmpty()) { "A Parquet file needs a column" }
        require(columns.map { it.name }.distinct().size == columns.size) { "Column names must differ" }
        write(MAGIC)
    }

    /** Rows written so far, in every row group. */
    val rows: Long get() = groups.sumOf { it.rows.toLong() }

    /** Writes one row group: one set of values per column, in the order the columns were given, all of [rows] values. */
    fun writeRowGroup(rows: Int, values: List<ParquetValues>) {
        check(!closed) { "The file is closed" }
        require(values.size == columns.size) { "One set of values per column" }
        if (rows == 0) return
        val chunks = columns.indices.map { i ->
            val column = columns[i]
            val v = values[i]
            require(v.size == rows) { "${column.name}: ${v.size} values for $rows rows" }
            require(v.type == column.type) { "${column.name}: ${v.type} values for a ${column.type} column" }
            require(column.optional || v.present == null) { "${column.name} is required and may not hold a null" }
            writeChunk(column, v, rows)
        }
        groups += GroupMeta(rows, chunks)
    }

    override fun close() {
        if (closed) return
        closed = true
        val footer = Thrift()
        fileMetaData(footer)
        val bytes = footer.bytes()
        write(bytes)
        write(byteArrayOf(bytes.size.toByte(), (bytes.size ushr 8).toByte(), (bytes.size ushr 16).toByte(), (bytes.size ushr 24).toByte()))
        write(MAGIC)
        out.flush()
    }

    private fun write(bytes: ByteArray) {
        out.write(bytes)
        offset += bytes.size
    }

    private fun writeChunk(column: ParquetColumn, values: ParquetValues, rows: Int): ChunkMeta {
        val start = offset
        var raw = 0L
        var stored = 0L
        var first = 0
        while (first < rows) {
            val count = minOf(PAGE_ROWS, rows - first)
            val page = ByteArrayOutputStream()
            if (column.optional) {
                val levels = definitionLevels(values.present, first, count)
                littleEndian32(page, levels.size)
                page.write(levels)
            }
            values.plain(page, first, count)
            val plain = page.toByteArray()
            val body = if (gzip) gzipped(plain) else plain
            val header = Thrift()
            header.struct {
                i32(1, 0) // DATA_PAGE
                i32(2, plain.size)
                i32(3, body.size)
                struct(5) {
                    i32(1, count)
                    i32(2, ENCODING_PLAIN)
                    i32(3, ENCODING_RLE)
                    i32(4, ENCODING_RLE)
                }
            }
            val head = header.bytes()
            write(head)
            write(body)
            raw += head.size + plain.size
            stored += head.size + body.size
            first += count
        }
        return ChunkMeta(start, raw, stored)
    }

    private fun fileMetaData(t: Thrift) = t.struct {
        i32(1, 1)
        list(2, Thrift.STRUCT, columns.size + 1) {
            t.struct {
                string(4, "schema")
                i32(5, columns.size)
            }
            for (column in columns) t.struct {
                i32(1, column.type.code)
                i32(3, if (column.optional) 1 else 0)
                string(4, column.name)
                when (column.logical) {
                    Logical.STRING -> {
                        i32(6, 0) // UTF8
                        struct(10) { struct(1) {} }
                    }
                    Logical.TIMESTAMP_MILLIS_UTC -> {
                        i32(6, 9) // TIMESTAMP_MILLIS
                        struct(10) { struct(8) { bool(1, true); struct(2) { struct(1) {} } } }
                    }
                    null -> {}
                }
            }
        }
        i64(3, rows)
        list(4, Thrift.STRUCT, groups.size) {
            for (group in groups) t.struct {
                list(1, Thrift.STRUCT, columns.size) {
                    for ((i, column) in columns.withIndex()) {
                        val chunk = group.chunks[i]
                        t.struct {
                            i64(2, chunk.start)
                            struct(3) {
                                i32(1, column.type.code)
                                list(2, Thrift.I32, if (column.optional) 2 else 1) {
                                    t.writeVarint(zigzag(ENCODING_PLAIN.toLong()))
                                    if (column.optional) t.writeVarint(zigzag(ENCODING_RLE.toLong()))
                                }
                                list(3, Thrift.BINARY, 1) { t.writeBinary(column.name.toByteArray()) }
                                i32(4, if (gzip) 2 else 0)
                                i64(5, group.rows.toLong())
                                i64(6, chunk.raw)
                                i64(7, chunk.stored)
                                i64(9, chunk.start)
                            }
                        }
                    }
                }
                i64(2, group.chunks.sumOf { it.raw })
                i64(3, group.rows.toLong())
                i64(5, group.chunks.first().start)
                i64(6, group.chunks.sumOf { it.stored })
            }
        }
        if (metadata.isNotEmpty()) list(5, Thrift.STRUCT, metadata.size) {
            for ((key, value) in metadata) t.struct { string(1, key); string(2, value) }
        }
        string(6, CREATED_BY)
    }

    private class ChunkMeta(val start: Long, val raw: Long, val stored: Long)
    private class GroupMeta(val rows: Int, val chunks: List<ChunkMeta>)

    companion object {
        /** Values a page holds at most: a page is read whole, so it stays small enough for a phone. */
        const val PAGE_ROWS = 32_768
        const val CREATED_BY = "glucowatch parquet writer 1"
        private val MAGIC = "PAR1".toByteArray()
        private const val ENCODING_PLAIN = 0
        private const val ENCODING_RLE = 3

        private fun gzipped(bytes: ByteArray): ByteArray {
            val buffer = ByteArrayOutputStream(bytes.size / 2 + 64)
            GZIPOutputStream(buffer).use { it.write(bytes) }
            return buffer.toByteArray()
        }

        /**
         * Definition levels of an optional flat column, 1 present and 0 null, in the RLE/bit-packed hybrid at bit
         * width 1: runs of the same level as RLE runs, written as one header and one byte each.
         */
        internal fun definitionLevels(present: BooleanArray?, first: Int, count: Int): ByteArray {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < count) {
                val level = present == null || present[first + i]
                var run = 1
                while (i + run < count && (present == null || present[first + i + run]) == level) run++
                varint(out, (run.toLong() shl 1))
                out.write(if (level) 1 else 0)
                i += run
            }
            return out.toByteArray()
        }

        internal fun littleEndian32(out: OutputStream, value: Int) {
            out.write(value); out.write(value ushr 8); out.write(value ushr 16); out.write(value ushr 24)
        }

        internal fun littleEndian64(out: OutputStream, value: Long) {
            for (shift in 0 until 64 step 8) out.write((value ushr shift).toInt())
        }

        internal fun varint(out: OutputStream, value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }

        internal fun zigzag(value: Long) = (value shl 1) xor (value shr 63)
    }
}

/** The physical types the export writes, with their code in the format. */
enum class ParquetType(val code: Int) { INT32(1), INT64(2), FLOAT(4), DOUBLE(5), BYTE_ARRAY(6) }

/** What a column's values mean beyond their physical type. */
enum class Logical { STRING, TIMESTAMP_MILLIS_UTC }

/** One flat column: [optional] ones may hold nulls. */
data class ParquetColumn(val name: String, val type: ParquetType, val optional: Boolean = false, val logical: Logical? = null)

/** The values of one column in one row group. [present] marks which rows hold a value; null means all of them. */
sealed class ParquetValues(val type: ParquetType, val present: BooleanArray?) {
    abstract val size: Int

    internal abstract fun plain(out: OutputStream, first: Int, count: Int)

    protected fun has(row: Int) = present == null || present[row]

    class Longs(val values: LongArray, present: BooleanArray? = null) : ParquetValues(ParquetType.INT64, present) {
        override val size get() = values.size
        override fun plain(out: OutputStream, first: Int, count: Int) {
            val buffer = java.nio.ByteBuffer.allocate(8 * count).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in first until first + count) if (has(i)) buffer.putLong(values[i])
            out.write(buffer.array(), 0, buffer.position())
        }
    }

    class Ints(val values: IntArray, present: BooleanArray? = null) : ParquetValues(ParquetType.INT32, present) {
        override val size get() = values.size
        override fun plain(out: OutputStream, first: Int, count: Int) {
            val buffer = java.nio.ByteBuffer.allocate(4 * count).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in first until first + count) if (has(i)) buffer.putInt(values[i])
            out.write(buffer.array(), 0, buffer.position())
        }
    }

    class Floats(val values: FloatArray, present: BooleanArray? = null) : ParquetValues(ParquetType.FLOAT, present) {
        override val size get() = values.size
        override fun plain(out: OutputStream, first: Int, count: Int) {
            val buffer = java.nio.ByteBuffer.allocate(4 * count).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in first until first + count) if (has(i)) buffer.putFloat(values[i])
            out.write(buffer.array(), 0, buffer.position())
        }
    }

    class Doubles(val values: DoubleArray, present: BooleanArray? = null) : ParquetValues(ParquetType.DOUBLE, present) {
        override val size get() = values.size
        override fun plain(out: OutputStream, first: Int, count: Int) {
            val buffer = java.nio.ByteBuffer.allocate(8 * count).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in first until first + count) if (has(i)) buffer.putDouble(values[i])
            out.write(buffer.array(), 0, buffer.position())
        }
    }

    /** Text, kept as UTF-8. A null entry is a null value. */
    class Strings(val values: Array<String?>) :
        ParquetValues(ParquetType.BYTE_ARRAY, if (values.all { it != null }) null else BooleanArray(values.size) { values[it] != null }) {
        override val size get() = values.size
        override fun plain(out: OutputStream, first: Int, count: Int) {
            for (i in first until first + count) {
                val bytes = (values[i] ?: continue).toByteArray(Charsets.UTF_8)
                ParquetWriter.littleEndian32(out, bytes.size)
                out.write(bytes)
            }
        }
    }
}

/** Thrift's compact protocol, only what the footer and the page headers need. */
internal class Thrift {
    private val out = ByteArrayOutputStream()
    private val lastField = ArrayList<Int>()

    fun bytes(): ByteArray = out.toByteArray()

    fun struct(body: Thrift.() -> Unit) {
        lastField += 0
        body()
        out.write(0) // stop
        lastField.removeAt(lastField.size - 1)
    }

    fun struct(id: Int, body: Thrift.() -> Unit) { field(id, STRUCT); struct(body) }

    fun i32(id: Int, value: Int) { field(id, I32); writeVarint(ParquetWriter.zigzag(value.toLong())) }

    fun i64(id: Int, value: Long) { field(id, I64); writeVarint(ParquetWriter.zigzag(value)) }

    fun bool(id: Int, value: Boolean) = field(id, if (value) TRUE else FALSE)

    fun string(id: Int, value: String) { field(id, BINARY); writeBinary(value.toByteArray(Charsets.UTF_8)) }

    /** A list field of [size] elements of [type]; [body] writes the elements. */
    fun list(id: Int, type: Int, size: Int, body: () -> Unit) {
        field(id, LIST)
        if (size < 15) out.write((size shl 4) or type) else { out.write(0xF0 or type); writeVarint(size.toLong()) }
        body()
    }

    fun writeBinary(bytes: ByteArray) { writeVarint(bytes.size.toLong()); out.write(bytes) }

    fun writeVarint(value: Long) = ParquetWriter.varint(out, value)

    private fun field(id: Int, type: Int) {
        val last = lastField.last()
        val delta = id - last
        if (delta in 1..15) out.write((delta shl 4) or type) else { out.write(type); writeVarint(ParquetWriter.zigzag(id.toLong())) }
        lastField[lastField.size - 1] = id
    }

    companion object {
        const val TRUE = 1
        const val FALSE = 2
        const val I32 = 5
        const val I64 = 6
        const val BINARY = 8
        const val LIST = 9
        const val STRUCT = 12
    }
}
