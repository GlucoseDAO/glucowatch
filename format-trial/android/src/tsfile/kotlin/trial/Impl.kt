package trial

import java.io.File

/** Rows in a time window, by the format's own time filter; null where it has none. */
val WINDOW: ((java.io.File, Long, Long) -> Int)? = { file, from, until ->
    var n = 0
    org.apache.tsfile.read.TsFileSequenceReader(file.path).use { seq -> org.apache.tsfile.read.TsFileReader(seq).use { rd ->
        val filter = org.apache.tsfile.read.expression.impl.BinaryExpression.and(
            org.apache.tsfile.read.expression.impl.GlobalTimeExpression(org.apache.tsfile.read.filter.factory.TimeFilterApi.gtEq(from)),
            org.apache.tsfile.read.expression.impl.GlobalTimeExpression(org.apache.tsfile.read.filter.factory.TimeFilterApi.lt(until)))
        val data = rd.query(org.apache.tsfile.read.expression.QueryExpression.create(arrayListOf(org.apache.tsfile.read.common.Path("body", "v", true)), filter))
        while (data.hasNext()) { data.next(); n++ }
    } }
    n
}

val FORMAT: Format? = TsFileFormat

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

val DFORMAT: DFormat? = TsFileD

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
