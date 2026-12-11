package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import glucowatch.core.anymodel.SensorPrep
import java.io.File

/**
 * Records the phone's three-axis sensors a model asks for, at about its rate, while the person walks or moves.
 * Readings keep the sensor's own timestamps; [SensorPrep.resample] puts them on one clock afterwards.
 */
/** What records a model's input on this phone: its sensors, or its camera. */
internal interface Recorder {
    /** What this phone lacks for the model; empty when it has it all. */
    fun missing(): List<String>
    fun start()
    /** Stops and hands over the recording, by sensor name. */
    fun stop(): Map<String, List<SensorPrep.Sample>>
}

internal class SensorRecorder(context: Context, private val sensors: List<String>, private val rateHz: Int) : SensorEventListener, Recorder {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val samples = sensors.associateWith { ArrayList<SensorPrep.Sample>() }
    private val names = HashMap<Int, String>()
    @Volatile var startedAt = 0L
        private set

    /** The sensors this phone lacks, by the manifest's names; empty when it has them all. */
    override fun missing(): List<String> = sensors.filter { manager?.getDefaultSensor(TYPES.getValue(it)) == null }

    override fun start() {
        samples.values.forEach { it.clear() }
        startedAt = System.currentTimeMillis()
        // Ask a little faster than the model's clock, so interpolation never spans a long gap; Android may deliver faster.
        val periodUs = (1_000_000 / (rateHz * 2)).coerceAtLeast(5_000)
        sensors.forEach { name ->
            val sensor = manager.getDefaultSensor(TYPES.getValue(name)) ?: throw IllegalStateException("This phone has no $name")
            names[sensor.type] = name
            manager.registerListener(this, sensor, periodUs)
        }
    }

    /** Stops listening and hands over what was recorded. */
    override fun stop(): Map<String, List<SensorPrep.Sample>> {
        manager.unregisterListener(this)
        return synchronized(samples) { samples.mapValues { it.value.toList() } }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val name = names[event.sensor.type] ?: return
        val sample = SensorPrep.Sample(event.timestamp, event.values[0], event.values[1], event.values[2])
        synchronized(samples) { samples.getValue(name).add(sample) }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    companion object {
        private val TYPES = mapOf(
            "accelerometer" to Sensor.TYPE_ACCELEROMETER,
            "gyroscope" to Sensor.TYPE_GYROSCOPE,
            "linear_acceleration" to Sensor.TYPE_LINEAR_ACCELERATION,
            "gravity" to Sensor.TYPE_GRAVITY,
            "magnetic_field" to Sensor.TYPE_MAGNETIC_FIELD,
        )

        /** A recording saved as CSV (`timestamp_ns,sensor,x,y,z` with a header), as a model author's reference walk is. */
        fun read(file: File): Map<String, List<SensorPrep.Sample>> = file.readLines().drop(1).mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size < 5) return@mapNotNull null
            val time = parts[0].trim().toLongOrNull() ?: return@mapNotNull null
            parts[1].trim() to SensorPrep.Sample(time, parts[2].trim().toFloat(), parts[3].trim().toFloat(), parts[4].trim().toFloat())
        }.groupBy({ it.first }, { it.second })
    }
}
