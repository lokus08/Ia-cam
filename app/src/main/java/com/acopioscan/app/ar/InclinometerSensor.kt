package com.acopioscan.app.ar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Optical Inclinometer sensor returning smooth camera elevation pitch angle in degrees:
 *   0°   = camera aimed straight at horizon
 *  -30°  = camera aimed 30° downward (e.g., toe/base of a tall stockpile)
 *  +35°  = camera aimed 35° upward (e.g., peak/crest of a 6-15 m stockpile)
 * Uses TYPE_ROTATION_VECTOR with automatic fallback to TYPE_ACCELEROMETER.
 */
class InclinometerSensor(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val rotMatrix = FloatArray(9)
    private val remapped = FloatArray(9)
    private val orientation = FloatArray(3)
    private var smoothedPitchDeg = 0f
    private var initialized = false
    private var onAngleChanged: ((Float) -> Unit)? = null

    fun start(listener: (Float) -> Unit) {
        onAngleChanged = listener
        initialized = false
        val sensor = rotSensor ?: accelSensor ?: return
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        onAngleChanged = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rawDeg = when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                // Remap so camera back-face normal (-Z in device coords) maps to forward axis
                SensorManager.remapCoordinateSystem(
                    rotMatrix,
                    SensorManager.AXIS_X,
                    SensorManager.AXIS_Z,
                    remapped
                )
                SensorManager.getOrientation(remapped, orientation)
                // Negate pitch so pointing camera UP is positive (+) and DOWN is negative (-)
                -Math.toDegrees(orientation[1].toDouble()).toFloat()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0].toDouble()
                val ay = event.values[1].toDouble()
                val az = event.values[2].toDouble()
                // Portrait upright phone: +Y is up, +Z faces user, -Z faces scene
                val horiz = sqrt(ax * ax + ay * ay).coerceAtLeast(1e-4)
                Math.toDegrees(atan2(-az, horiz)).toFloat()
            }
            else -> return
        }

        val clamped = rawDeg.coerceIn(-85f, 85f)
        smoothedPitchDeg = if (!initialized) {
            initialized = true
            clamped
        } else {
            smoothedPitchDeg + 0.22f * (clamped - smoothedPitchDeg)
        }
        onAngleChanged?.invoke(smoothedPitchDeg)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
