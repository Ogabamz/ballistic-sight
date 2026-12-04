package com.ballisticsight.core.geo

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

data class GeoPoint(
    val latDeg: Double,
    val lonDeg: Double,
    val altM: Double? = null
)

data class TargetVector(
    val distanceM: Double,
    val bearingTrueDeg: Double,
    val bearingMagDeg: Double,
    val elevationDeltaM: Double,
    val hasSrtmElevation: Boolean
)

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_008.8

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latDeg)
        val lon1 = Math.toRadians(a.lonDeg)
        val lat2 = Math.toRadians(b.latDeg)
        val lon2 = Math.toRadians(b.lonDeg)

        val dLat = lat2 - lat1
        val dLon = lon2 - lon1

        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val h = sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon
        val c = 2.0 * atan2(sqrt(h.coerceIn(0.0, 1.0)), sqrt((1.0 - h).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    fun initialBearingDeg(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.latDeg)
        val lat2 = Math.toRadians(to.latDeg)
        val dLon = Math.toRadians(to.lonDeg - from.lonDeg)

        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return ((deg % 360.0) + 360.0) % 360.0
    }

    fun magneticBearingDeg(trueBearingDeg: Double, declinationDeg: Double): Double {
        val mag = trueBearingDeg - declinationDeg
        return ((mag % 360.0) + 360.0) % 360.0
    }

    fun destinationPoint(start: GeoPoint, distanceM: Double, bearingDeg: Double): GeoPoint {
        val angularDist = distanceM / EARTH_RADIUS_M
        val brng = Math.toRadians(bearingDeg)
        val lat1 = Math.toRadians(start.latDeg)
        val lon1 = Math.toRadians(start.lonDeg)

        val lat2 = asin(
            sin(lat1) * cos(angularDist) +
                cos(lat1) * sin(angularDist) * cos(brng)
        )
        val lon2 = lon1 + atan2(
            sin(brng) * sin(angularDist) * cos(lat1),
            cos(angularDist) - sin(lat1) * sin(lat2)
        )
        return GeoPoint(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }
}

class SrtmElevationProvider(private val tilesDir: File) {

    fun getElevationMeters(lat: Double, lon: Double): Double? {
        if (!tilesDir.exists()) return null
        val latFloor = floor(lat).toInt()
        val lonFloor = floor(lon).toInt()
        val file = tileFileFor(latFloor, lonFloor)
        if (!file.exists()) return null

        val samplesPerSide = inferSamplesPerSide(file.length()) ?: return null
        val intervals = samplesPerSide - 1

        val fracLat = ((lat - latFloor) * intervals).coerceIn(0.0, intervals.toDouble())
        val fracLon = ((lon - lonFloor) * intervals).coerceIn(0.0, intervals.toDouble())

        val r0 = floor(fracLat).toInt().coerceAtMost(intervals - 1)
        val c0 = floor(fracLon).toInt().coerceAtMost(intervals - 1)
        val r1 = (r0 + 1).coerceAtMost(intervals)
        val c1 = (c0 + 1).coerceAtMost(intervals)

        val wr = fracLat - r0
        val wc = fracLon - c0

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val h00 = readSample(raf, samplesPerSide, r0, c0)
                val h10 = readSample(raf, samplesPerSide, r1, c0)
                val h01 = readSample(raf, samplesPerSide, r0, c1)
                val h11 = readSample(raf, samplesPerSide, r1, c1)

                val valid = listOfNotNull(h00, h10, h01, h11)
                if (valid.isEmpty()) return null
                if (h00 == null || h10 == null || h01 == null || h11 == null) {
                    return valid.average()
                }

                val top = h00 * (1.0 - wc) + h01 * wc
                val bot = h10 * (1.0 - wc) + h11 * wc
                top * (1.0 - wr) + bot * wr
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun inferSamplesPerSide(bytes: Long): Int? {
        val totalSamples = bytes / 2L
        return when (totalSamples) {
            3601L * 3601L -> 3601
            1201L * 1201L -> 1201
            else -> null
        }
    }

    private fun readSample(raf: RandomAccessFile, n: Int, rowFromSouth: Int, colFromWest: Int): Double? {
        val rowFromNorth = (n - 1) - rowFromSouth
        val index = rowFromNorth.toLong() * n.toLong() + colFromWest.toLong()
        raf.seek(index * 2L)
        val buf = ByteArray(2)
        if (raf.read(buf) != 2) return null
        val raw = ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN).short.toInt()
        if (raw == -32768) return null
        return raw.toDouble()
    }

    private fun tileFileFor(latFloor: Int, lonFloor: Int): File {
        val ns = if (latFloor >= 0) "N" else "S"
        val ew = if (lonFloor >= 0) "E" else "W"
        val latStr = abs(latFloor).toString().padStart(2, '0')
        val lonStr = abs(lonFloor).toString().padStart(3, '0')
        return File(tilesDir, "$ns$latStr$ew$lonStr.hgt")
    }
}
