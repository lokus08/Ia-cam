package com.acopioscan.app.ar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Optical Inclinometer sensor returning smooth camera elevation pitch angle in degrees:
 *   0°   = back camera aimed straight at horizon
 *  -25°  = back camera aimed 25° downward (e.g., toe/base of a stockpile)
 *  +35°  = back camera aimed 35° upward (e.g., peak/crest of a 6-15 m stockpile)
 *
 * Uses unified 3D optical-axis vector geometry ([ArCoordinateTransform]) across:
 *   TYPE_ROTATION_VECTOR -> TYPE_GEOMAGNETIC_ROTATION_VECTOR -> TYPE_GRAVITY -> TYPE_ACCELEROMETER
 * guaranteeing identical sign and roll-invariance on both Galaxy S25 Ultra and Galaxy A31.
 */
class InclinometerSensor(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val primarySensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val rotMatrix = FloatArray(9)
    private var smoothedPitchDeg = 0f
    private var initialized = false
    private var onAngleChanged: ((Float) -> Unit)? = null

    fun start(listener: (Float) -> Unit) {
        onAngleChanged = listener
        initialized = false
        val sensor = primarySensor ?: return
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        onAngleChanged = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rawDeg = when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                ArCoordinateTransform.computeCameraElevationDegFromRotationMatrix(rotMatrix)
            }
            Sensor.TYPE_GRAVITY,
            Sensor.TYPE_ACCELEROMETER -> {
                ArCoordinateTransform.computeCameraElevationDegFromGravity(
                    event.values[0],
                    event.values[1],
                    event.values[2]
                )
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
