package com.ballisticsight.core.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.sqrt

data class OrientationReading(
    val azimuthDeg: Double = 0.0,
    val elevationDeg: Double = 0.0,
    val rollDeg: Double = 0.0,
    val magneticFieldMicroTesla: Float = 0f,
    val isMagLowAccuracy: Boolean = false,
    val isMagAnomaly: Boolean = false
)

data class CalibrationOffsets(
    val elevationOffsetDeg: Double = 0.0,
    val rollOffsetDeg: Double = 0.0,
    val azimuthOffsetDeg: Double = 0.0
)

class OrientationSensorController(
    context: Context,
    private val smoothingAlpha: Double = 0.22
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val magSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val _reading = MutableStateFlow(OrientationReading())
    val reading: StateFlow<OrientationReading> = _reading.asStateFlow()

    var offsets: CalibrationOffsets = CalibrationOffsets()

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var hasSmoothed = false
    private var smoothElev = 0.0
    private var smoothRoll = 0.0
    private var smoothAzimuth = 0.0
    private var latestMagUT = 0f
    private var magLowAcc = false

    private var lastRawElev = 0.0
    private var lastRawRoll = 0.0
    private var lastRawAz = 0.0

    fun start() {
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        magSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    fun tareElevationAndRoll() {
        offsets = offsets.copy(
            elevationOffsetDeg = lastRawElev,
            rollOffsetDeg = lastRawRoll
        )
    }

    fun resetOffsets() {
        offsets = CalibrationOffsets()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            magLowAcc = (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_MAGNETIC_FIELD -> {
                val mx = event.values[0]
                val my = event.values[1]
                val mz = event.values[2]
                latestMagUT = sqrt(mx * mx + my * my + mz * mz)
            }
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)

                // orientationAngles: [0]=azimuth, [1]=pitch (-pi/2..pi/2, negative when top tilts up), [2]=roll
                lastRawAz = ((Math.toDegrees(orientationAngles[0].toDouble()) % 360.0) + 360.0) % 360.0
                // Invert pitch sign so tilting top of phone upward = positive elevation (0..90 deg)
                lastRawElev = -Math.toDegrees(orientationAngles[1].toDouble())
                lastRawRoll = Math.toDegrees(orientationAngles[2].toDouble())

                val calAz = ((lastRawAz + offsets.azimuthOffsetDeg) % 360.0 + 360.0) % 360.0
                val calElev = lastRawElev - offsets.elevationOffsetDeg
                val calRoll = lastRawRoll - offsets.rollOffsetDeg

                if (!hasSmoothed) {
                    smoothAzimuth = calAz
                    smoothElev = calElev
                    smoothRoll = calRoll
                    hasSmoothed = true
                } else {
                    smoothAzimuth = circularLerpDeg(smoothAzimuth, calAz, smoothingAlpha)
                    smoothElev += smoothingAlpha * (calElev - smoothElev)
                    smoothRoll += smoothingAlpha * (calRoll - smoothRoll)
                }

                val anomaly = latestMagUT > 0f && (latestMagUT < 18f || latestMagUT > 80f)

                _reading.value = OrientationReading(
                    azimuthDeg = smoothAzimuth,
                    elevationDeg = smoothElev,
                    rollDeg = smoothRoll,
                    magneticFieldMicroTesla = latestMagUT,
                    isMagLowAccuracy = magLowAcc,
                    isMagAnomaly = anomaly
                )
            }
        }
    }

    private fun circularLerpDeg(current: Double, target: Double, alpha: Double): Double {
        val diff = ((target - current + 540.0) % 360.0) - 180.0
        val next = current + alpha * diff
        return ((next % 360.0) + 360.0) % 360.0
    }
}
