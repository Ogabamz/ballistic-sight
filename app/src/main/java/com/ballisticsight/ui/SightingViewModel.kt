package com.ballisticsight.ui

import android.app.Application
import android.hardware.GeomagneticField
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ballisticsight.core.ballistics.*
import com.ballisticsight.core.geo.*
import com.ballisticsight.core.sensors.OrientationReading
import com.ballisticsight.core.sensors.OrientationSensorController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class SightingUiState(
    val launcherPoint: GeoPoint = GeoPoint(9.0765, 7.3986, 480.0), // Default Abuja coordinates until GPS lock
    val targetPoint: GeoPoint = GeoPoint(9.0772, 7.3992, 480.0),
    val hasGpsFix: Boolean = false,
    val gpsAccuracyM: Float? = null,
    val targetVector: TargetVector = TargetVector(102.0, 40.2, 41.5, 0.0, false),
    val projectile: ProjectileSpec = ProjectileSpec(),
    val environment: EnvironmentSpec = EnvironmentSpec(),
    val searchHighArc: Boolean = true,
    val solveResult: SolveResult = SolveResult.Solved(
        TrajectorySolution(47.0, 4.1, 26.5, 102.0, 0.0)
    ),
    val orientation: OrientationReading = OrientationReading(),
    val isElevationLocked: Boolean = false,
    val isAzimuthLocked: Boolean = false,
    val isCantLevel: Boolean = true,
    val offlineMapPath: String? = null,
    val srtmTileCount: Int = 0
)

class SightingViewModel(application: Application) : AndroidViewModel(application) {

    private val solver = DragTrajectorySolver()
    val sensorController = OrientationSensorController(application)

    private val baseFilesDir = application.getExternalFilesDir(null) ?: application.filesDir
    private val srtmDir = File(baseFilesDir, "srtm").apply { mkdirs() }
    private val mapsDir = File(baseFilesDir, "maps").apply { mkdirs() }
    private val srtmProvider = SrtmElevationProvider(srtmDir)

    private val _uiState = MutableStateFlow(SightingUiState())
    val uiState: StateFlow<SightingUiState> = _uiState.asStateFlow()

    init {
        scanOfflineAssets()
        recomputeTrajectory()

        viewModelScope.launch {
            sensorController.reading.collect { reading ->
                updateLockState(reading)
            }
        }
    }

    fun scanOfflineAssets() {
        val mbtiles = File(mapsDir, "offline.mbtiles")
        val hgtCount = srtmDir.listFiles { f -> f.extension.equals("hgt", ignoreCase = true) }?.size ?: 0
        _uiState.update {
            it.copy(
                offlineMapPath = if (mbtiles.exists()) mbtiles.absolutePath else null,
                srtmTileCount = hgtCount
            )
        }
    }

    fun updateLauncherLocation(lat: Double, lon: Double, alt: Double?, accuracy: Float?) {
        _uiState.update { state ->
            state.copy(
                launcherPoint = GeoPoint(lat, lon, alt),
                hasGpsFix = true,
                gpsAccuracyM = accuracy
            )
        }
        recomputeTrajectory()
    }

    fun setTargetPoint(lat: Double, lon: Double) {
        _uiState.update { state ->
            state.copy(targetPoint = GeoPoint(lat, lon, null))
        }
        recomputeTrajectory()
    }

    fun updateProjectile(spec: ProjectileSpec) {
        _uiState.update { it.copy(projectile = spec) }
        recomputeTrajectory()
    }

    fun updateEnvironment(env: EnvironmentSpec) {
        _uiState.update { it.copy(environment = env) }
        recomputeTrajectory()
    }

    fun setHighArc(highArc: Boolean) {
        _uiState.update { it.copy(searchHighArc = highArc) }
        recomputeTrajectory()
    }

    fun tareSensors() {
        sensorController.tareElevationAndRoll()
    }

    fun resetSensorCalibration() {
        sensorController.resetOffsets()
    }

    private fun recomputeTrajectory() {
        val snapshot = _uiState.value
        viewModelScope.launch {
            val resultPair = withContext(Dispatchers.Default) {
                val p1 = snapshot.launcherPoint
                val p2 = snapshot.targetPoint

                val dist = GeoMath.distanceMeters(p1, p2)
                val trueBrg = GeoMath.initialBearingDeg(p1, p2)

                val declination = try {
                    GeomagneticField(
                        p1.latDeg.toFloat(),
                        p1.lonDeg.toFloat(),
                        (p1.altM ?: 0.0).toFloat(),
                        System.currentTimeMillis()
                    ).declination.toDouble()
                } catch (_: Exception) {
                    0.0
                }
                val magBrg = GeoMath.magneticBearingDeg(trueBrg, declination)

                val h1 = srtmProvider.getElevationMeters(p1.latDeg, p1.lonDeg)
                val h2 = srtmProvider.getElevationMeters(p2.latDeg, p2.lonDeg)
                val hasSrtm = (h1 != null && h2 != null)
                val deltaH = if (hasSrtm) (h2!! - h1!!) else 0.0

                val vec = TargetVector(
                    distanceM = dist,
                    bearingTrueDeg = trueBrg,
                    bearingMagDeg = magBrg,
                    elevationDeltaM = deltaH,
                    hasSrtmElevation = hasSrtm
                )

                val solved = solver.solveForRange(
                    targetRangeM = dist,
                    targetElevDeltaM = deltaH,
                    projectile = snapshot.projectile,
                    env = snapshot.environment,
                    searchHighArc = snapshot.searchHighArc
                )
                Pair(vec, solved)
            }

            _uiState.update { state ->
                state.copy(
                    targetVector = resultPair.first,
                    solveResult = resultPair.second
                )
            }
            updateLockState(_uiState.value.orientation)
        }
    }

    private fun updateLockState(reading: OrientationReading) {
        val state = _uiState.value
        val solved = state.solveResult as? SolveResult.Solved
        if (solved == null) {
            _uiState.update {
                it.copy(
                    orientation = reading,
                    isElevationLocked = false,
                    isAzimuthLocked = false,
                    isCantLevel = abs(reading.rollDeg) <= 1.5
                )
            }
            return
        }

        val targetElev = solved.solution.launchAngleDeg
        val targetAz = state.targetVector.bearingMagDeg

        val elevErr = abs(reading.elevationDeg - targetElev)
        val azDiff = abs(((reading.azimuthDeg - targetAz + 540.0) % 360.0) - 180.0)

        // Hysteresis thresholds
        val elevLocked = if (state.isElevationLocked) elevErr <= 0.6 else elevErr <= 0.4
        val azLocked = if (state.isAzimuthLocked) azDiff <= 1.5 else azDiff <= 1.0
        val cantOk = abs(reading.rollDeg) <= 1.5

        _uiState.update {
            it.copy(
                orientation = reading,
                isElevationLocked = elevLocked,
                isAzimuthLocked = azLocked,
                isCantLevel = cantOk
            )
        }
    }
}
