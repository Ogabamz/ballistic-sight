package com.ballisticsight

import com.ballisticsight.core.ballistics.*
import com.ballisticsight.core.geo.GeoMath
import com.ballisticsight.core.geo.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class BallisticsAndGeoTest {

    @Test
    fun testGeodesicDistanceAndBearing() {
        val p1 = GeoPoint(9.0765, 7.3986)
        val p2 = GeoMath.destinationPoint(p1, 150.0, 45.0)
        val dist = GeoMath.distanceMeters(p1, p2)
        val brg = GeoMath.initialBearingDeg(p1, p2)

        assertEquals(150.0, dist, 0.25)
        assertEquals(45.0, brg, 0.1)
    }

    @Test
    fun testDragTrajectorySolverConverges() {
        val solver = DragTrajectorySolver()
        val proj = ProjectileSpec(massKg = 0.43, dragCoefficient = 0.30, diameterM = 0.22, muzzleSpeedMps = 35.0)
        val env = EnvironmentSpec()

        val result = solver.solveForRange(
            targetRangeM = 75.0,
            targetElevDeltaM = 0.0,
            projectile = proj,
            env = env,
            searchHighArc = true
        )

        assertTrue(result is SolveResult.Solved)
        val sol = (result as SolveResult.Solved).solution
        assertEquals(75.0, sol.simulatedRangeM, 0.2)
        assertTrue(sol.launchAngleDeg in 45.0..80.0)
    }
}
