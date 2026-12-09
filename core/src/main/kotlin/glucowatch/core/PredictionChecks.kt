package glucowatch.core

import java.io.File

/** A forecast saved at [savedAt], kept so it can be laid over the readings that followed. */
data class PredictionCheck(val savedAt: Long, val prediction: Prediction,
    val accountKey: String? = null, val originAt: Long? = null, val originMgdl: Int? = null,
    val modelRevision:String?=null,val readSequence:Long?=null)

/**
 * A short log of forecasts the user asked to keep. Versioned lines include the source
 * fingerprint and originating reading alongside [CacheFormat.encodePrediction]. Legacy
 * lines remain readable but unassigned. The file holds the newest [MAX_CHECKS].
 */
object PredictionChecks {
    const val FILE_NAME = "prediction-checks.txt"
    const val MAX_CHECKS = 40

    fun load(file: File): List<PredictionCheck> {
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull(::decode)
    }

    /** Appends [prediction]. A forecast with no points is not stored. */
    @Synchronized
    fun record(file: File, prediction: Prediction, now: Long = System.currentTimeMillis(),
               accountKey: String? = null, origin: GlucoseReading? = null): PredictionCheck? {
        if (prediction.points.isEmpty()) return null
        val kept = (load(file) + PredictionCheck(now, prediction, accountKey, origin?.timeMillis, origin?.mgdl)).takeLast(MAX_CHECKS)
        write(file, kept)
        return kept.last()
    }

    @Synchronized fun bind(file: File, savedAt: Long, accountKey: String) {
        write(file, load(file).map {if(it.savedAt==savedAt&&it.accountKey==null)it.copy(accountKey=accountKey)else it})
    }
    private fun write(file:File, kept:List<PredictionCheck>) {
        file.parentFile?.mkdirs()
        val temp=File(file.path+".tmp")
        java.io.FileOutputStream(temp).use {it.write((kept.joinToString("\n",postfix="\n",transform=::encode)).toByteArray(Charsets.UTF_8));it.fd.sync()}
        try {java.nio.file.Files.move(temp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE)}
        catch(_:java.nio.file.AtomicMoveNotSupportedException){java.nio.file.Files.move(temp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)}
    }

    fun encode(check: PredictionCheck): String =
        "v2\t${check.savedAt}\t${check.accountKey.orEmpty()}\t${check.originAt?:""}\t${check.originMgdl?:""}\t${CacheFormat.encodePrediction(check.prediction)}"

    fun decode(line: String): PredictionCheck? {
        if(line.startsWith("v2\t")) {
            val p=line.split('\t',limit=6);if(p.size!=6)return null
            val saved=p[1].toLongOrNull()?:return null
            val forecast=CacheFormat.decodePrediction(p[5])?.takeIf {it.points.isNotEmpty()}?:return null
            return PredictionCheck(saved,forecast,p[2].takeIf {it.isNotBlank()},p[3].toLongOrNull(),p[4].toIntOrNull())
        }
        val savedAt = line.substringBefore('\t').toLongOrNull() ?: return null
        val prediction = CacheFormat.decodePrediction(line.substringAfter('\t')) ?: return null
        if (prediction.points.isEmpty()) return null
        return PredictionCheck(savedAt, prediction)
    }
}
