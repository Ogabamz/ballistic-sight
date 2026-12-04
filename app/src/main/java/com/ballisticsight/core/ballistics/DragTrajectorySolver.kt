package com.ballisticsight.core.ballistics

import kotlin.math.*

data class ProjectileSpec(
    val name: String = "Standard Football",
    val massKg: Double = 0.43,
    val dragCoefficient: Double = 0.32,
    val diameterM: Double = 0.22,
    val muzzleSpeedMps: Double = 28.0
) {
    val crossSectionAreaM2: Double
        get() {
            val r = diameterM / 2.0
            return PI * r * r
        }
}

data class EnvironmentSpec(
    val airDensityKgPerM3: Double = 1.225,
    val gravityMps2: Double = 9.80665,
    val rangeWindMps: Double = 0.0
)

data class TrajectoryPoint(val x: Double, val z: Double)

data class TrajectorySolution(
    val launchAngleDeg: Double,
    val flightTimeSec: Double,
    val apexHeightM: Double,
    val simulatedRangeM: Double,
    val rangeErrorM: Double,
    val arcPoints: List<TrajectoryPoint> = emptyList()
)

sealed class SolveResult {
    data class Solved(val solution: TrajectorySolution) : SolveResult()
    data class OutOfRange(val maxReachableRangeM: Double, val bestAngleDeg: Double) : SolveResult()
    data class InvalidInput(val reason: String) : SolveResult()
}

class DragTrajectorySolver(
    private val dtSec: Double = 0.005,
    private val maxTimeSec: Double = 25.0
) {

    fun simulate(
        angleDeg: Double,
        projectile: ProjectileSpec,
        env: EnvironmentSpec,
        targetElevDeltaM: Double,
        recordPath: Boolean = false
    ): TrajectorySolution {
        val theta = Math.toRadians(angleDeg)
        var x = 0.0
        var z = 0.0
        var vx = projectile.muzzleSpeedMps * cos(theta)
        var vz = projectile.muzzleSpeedMps * sin(theta)
        var t = 0.0
        var apex = max(0.0, z)

        val path = if (recordPath) mutableListOf(TrajectoryPoint(0.0, 0.0)) else null
        var stepCount = 0

        val dragFactor = (0.5 * env.airDensityKgPerM3 * projectile.dragCoefficient * projectile.crossSectionAreaM2) /
            projectile.massKg

        var prevX = x
        var prevZ = z
        var prevT = t
        var passedApex = false

        while (t < maxTimeSec) {
            prevX = x
            prevZ = z
            prevT = t

            val k1 = deriv(vx, vz, dragFactor, env)
            val k2 = deriv(vx + 0.5 * dtSec * k1.ax, vz + 0.5 * dtSec * k1.az, dragFactor, env)
            val k3 = deriv(vx + 0.5 * dtSec * k2.ax, vz + 0.5 * dtSec * k2.az, dragFactor, env)
            val k4 = deriv(vx + dtSec * k3.ax, vz + dtSec * k3.az, dragFactor, env)

            val nextVx = vx + (dtSec / 6.0) * (k1.ax + 2 * k2.ax + 2 * k3.ax + k4.ax)
            val nextVz = vz + (dtSec / 6.0) * (k1.az + 2 * k2.az + 2 * k3.az + k4.az)
            val nextX = x + (dtSec / 6.0) * (vx + 2 * (vx + 0.5 * dtSec * k1.ax) + 2 * (vx + 0.5 * dtSec * k2.ax) + (vx + dtSec * k3.ax))
            val nextZ = z + (dtSec / 6.0) * (vz + 2 * (vz + 0.5 * dtSec * k1.az) + 2 * (vz + 0.5 * dtSec * k2.az) + (vz + dtSec * k3.az))

            if (nextZ > apex) apex = nextZ
            if (vz >= 0.0 && nextVz < 0.0) passedApex = true

            t += dtSec
            x = nextX
            z = nextZ
            vx = nextVx
            vz = nextVz
            stepCount++

            if (recordPath && stepCount % 4 == 0) {
                path?.add(TrajectoryPoint(x, z))
            }

            if (passedApex && prevZ >= targetElevDeltaM && z <= targetElevDeltaM) {
                val dz = prevZ - z
                val frac = if (abs(dz) > 1e-9) ((prevZ - targetElevDeltaM) / dz).coerceIn(0.0, 1.0) else 0.0
                val hitX = prevX + frac * (x - prevX)
                val hitT = prevT + frac * (t - prevT)
                path?.add(TrajectoryPoint(hitX, targetElevDeltaM))
                return TrajectorySolution(
                    launchAngleDeg = angleDeg,
                    flightTimeSec = hitT,
                    apexHeightM = apex,
                    simulatedRangeM = hitX,
                    rangeErrorM = 0.0,
                    arcPoints = path ?: emptyList()
                )
            }
        }

        return TrajectorySolution(
            launchAngleDeg = angleDeg,
            flightTimeSec = t,
            apexHeightM = apex,
            simulatedRangeM = x,
            rangeErrorM = x,
            arcPoints = path ?: emptyList()
        )
    }

    fun solveForRange(
        targetRangeM: Double,
        targetElevDeltaM: Double,
        projectile: ProjectileSpec,
        env: EnvironmentSpec,
        searchHighArc: Boolean = true,
        minAngleDeg: Double = 5.0,
        maxAngleDeg: Double = 80.0
    ): SolveResult {
        if (targetRangeM <= 0.5 || projectile.muzzleSpeedMps <= 0.5 || projectile.massKg <= 0.0) {
            return SolveResult.InvalidInput("Range, muzzle speed, and mass must be positive.")
        }

        val samples = 76
        val angles = DoubleArray(samples) { i ->
            minAngleDeg + (maxAngleDeg - minAngleDeg) * i.toDouble() / (samples - 1)
        }
        val ranges = DoubleArray(samples) { i ->
            simulate(angles[i], projectile, env, targetElevDeltaM, recordPath = false).simulatedRangeM
        }

        var maxRangeIdx = 0
        for (i in 1 until samples) {
            if (ranges[i] > ranges[maxRangeIdx]) {
                maxRangeIdx = i
            }
        }

        var lowAngle: Double? = null
        var highAngle: Double? = null
        var lowErr = 0.0

        val indices = if (searchHighArc) (samples - 2 downTo 0) else (0 until samples - 1)
        for (i in indices) {
            val e1 = ranges[i] - targetRangeM
            val e2 = ranges[i + 1] - targetRangeM
            if ((e1 <= 0.0 && e2 >= 0.0) || (e1 >= 0.0 && e2 <= 0.0)) {
                lowAngle = angles[i]
                highAngle = angles[i + 1]
                lowErr = e1
                break
            }
        }

        if (lowAngle == null || highAngle == null) {
            val maxR = ranges[maxRangeIdx]
            if (abs(maxR - targetRangeM) <= max(1.5, targetRangeM * 0.02)) {
                val sim = simulate(angles[maxRangeIdx], projectile, env, targetElevDeltaM, recordPath = true)
                return SolveResult.Solved(sim.copy(rangeErrorM = sim.simulatedRangeM - targetRangeM))
            }
            return SolveResult.OutOfRange(maxReachableRangeM = maxR, bestAngleDeg = angles[maxRangeIdx])
        }

        var lo: Double = lowAngle!!
        var hi: Double = highAngle!!
        var errLo = lowErr

        for (iter in 0 until 32) {
            val mid = 0.5 * (lo + hi)
            val errMid = simulate(mid, projectile, env, targetElevDeltaM, recordPath = false).simulatedRangeM - targetRangeM
            if (abs(errMid) < 0.02 || (hi - lo) < 1e-4) {
                val sim = simulate(mid, projectile, env, targetElevDeltaM, recordPath = true)
                return SolveResult.Solved(sim.copy(rangeErrorM = errMid))
            }
            if ((errLo <= 0.0 && errMid >= 0.0) || (errLo >= 0.0 && errMid <= 0.0)) {
                hi = mid
            } else {
                lo = mid
                errLo = errMid
            }
        }

        val finalAngle = 0.5 * (lo + hi)
        val finalSim = simulate(finalAngle, projectile, env, targetElevDeltaM, recordPath = true)
        return SolveResult.Solved(
            finalSim.copy(rangeErrorM = finalSim.simulatedRangeM - targetRangeM)
        )
    }

    private data class Accel(val ax: Double, val az: Double)

    private fun deriv(vx: Double, vz: Double, dragFactor: Double, env: EnvironmentSpec): Accel {
        val rvx = vx - env.rangeWindMps
        val rvz = vz
        val speed = sqrt(rvx * rvx + rvz * rvz)
        if (speed < 1e-6) {
            return Accel(0.0, -env.gravityMps2)
        }
        val aDrag = dragFactor * speed * speed
        val ax = -aDrag * (rvx / speed)
        val az = -env.gravityMps2 - aDrag * (rvz / speed)
        return Accel(ax, az)
    }
}
