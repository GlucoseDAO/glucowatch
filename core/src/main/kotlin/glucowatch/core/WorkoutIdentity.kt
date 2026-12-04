package glucowatch.core

import java.io.DataOutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** A source ID or an exact native-observation match; approximate overlapping sessions stay separate. */
object WorkoutIdentity {
    fun sourceKey(w: Workout) = w.sourceActivityId?.takeIf { it.matches(Regex("[0-9]{1,24}")) }?.let { "strava:$it:${w.startMillis}" }
    fun fingerprint(w: Workout): String? {
        if (w.samples.isEmpty() && w.lengths.isEmpty()) return null
        val hash = MessageDigest.getInstance("SHA-256")
        DataOutputStream(DigestOutputStream(object : java.io.OutputStream() { override fun write(value: Int) {} }, hash)).use { out ->
            fun number(v: Double?) { out.writeBoolean(v != null); if (v != null) out.writeDouble(v) }
            out.writeUTF("native-workout-v1"); out.writeUTF(w.sport.trim().lowercase(java.util.Locale.ROOT))
            out.writeLong(w.startMillis); out.writeLong(w.endMillis)
            listOf(w.elapsedSeconds, w.timerSeconds, w.distanceM, w.ascentM, w.descentM, w.poolLengthM).forEach(::number)
            out.writeInt(w.samples.size)
            w.samples.sortedBy { it.timeMillis }.forEach { s ->
                out.writeLong(s.timeMillis); out.writeInt(s.heartRate ?: -1); number(s.speedMps); number(s.elevationM); number(s.distanceM)
            }
            out.writeInt(w.lengths.size)
            w.lengths.sortedBy { it.startMillis }.forEach { s -> out.writeLong(s.startMillis); out.writeLong(s.endMillis); number(s.timerSeconds); number(s.speedMps); out.writeBoolean(s.active) }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}
