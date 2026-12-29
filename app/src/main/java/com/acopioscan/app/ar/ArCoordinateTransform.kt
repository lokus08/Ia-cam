package com.acopioscan.app.ar

import com.acopioscan.app.data.Vec3F
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class CloudShapePcaMetrics(
    val widthM: Float,
    val lengthM: Float,
    val heightM: Float,
    val concavityRatio: Float,
    val multiCrestCount: Int,
)

data class BunkerAlignmentResult(
    val localXyzw: FloatArray,
    val measuredFrontWidthM: Float,
    val appliedScaleFactor: Float,
)

/**
 * Pure-Kotlin 3D Coordinate & Sensor Geometry Engine (zero Android runtime dependency -> 100% JVM unit-tested):
 * 1) Canonical right-handed orthonormal conversion from ARCore World Y-up (X_right, Y_up, Z_back)
 *    to Topographic Z-up (X_east = arX, Y_north = -arZ, Z_up = arY).
 * 2) Unified 3D vector dot-product Optical Inclinometer elevation angle (eliminates Euler gimbal lock
 *    and guarantees identical signs between TYPE_ROTATION_VECTOR and TYPE_ACCELEROMETER).
 * 3) Exact bijective 2D mapping between raw CameraIntrinsics sensor coordinates and upright rotated
 *    Portrait bitmaps for Depth-Anything-V2-Small and ADE20K neural inference.
 * 4) Rotation-invariant 2D PCA OBB + Convex-Hull concavity + multi-crest detector.
 * 5) 2-corner Box/Bunker front alignment transformer with automatic metric width calibration.
 */
object ArCoordinateTransform {

    /**
     * Converts a point from ARCore World Y-up `(arX, arY_up, arZ_south)`
     * to right-handed Topographic Z-up `(topoX = arX, topoY = -arZ, topoZ_up = arY)`.
     */
    fun arToTopo(arX: Float, arY: Float, arZ: Float): Vec3F =
        Vec3F(x = arX, y = -arZ, z = arY)

    fun arToTopo(pt: Vec3F): Vec3F = Vec3F(x = pt.x, y = -pt.z, z = pt.y)

    /** Converts packed ARCore `[arX, arY, arZ, ...]` into Topographic Z-up `[topoX, topoY, topoZ_up, ...]`. */
    fun arPackedXyzToTopo(arXyz: FloatArray): FloatArray {
        val out = FloatArray(arXyz.size)
        var i = 0
        while (i + 2 < arXyz.size) {
            out[i] = arXyz[i]
            out[i + 1] = -arXyz[i + 2]
            out[i + 2] = arXyz[i + 1]
            i += 3
        }
        return out
    }

    /** Converts packed ARCore `[arX, arY, arZ, w, ...]` into Topographic Z-up `[topoX, topoY, topoZ_up, w, ...]`. */
    fun arPackedXyzwToTopo(arXyzw: FloatArray): FloatArray {
        val out = FloatArray(arXyzw.size)
        var i = 0
        while (i + 3 < arXyzw.size) {
            out[i] = arXyzw[i]
            out[i + 1] = -arXyzw[i + 2]
            out[i + 2] = arXyzw[i + 1]
            out[i + 3] = arXyzw[i + 3]
            i += 4
        }
        return out
    }

    /**
     * Computes back-camera optical axis elevation angle in degrees (`+` aimed up, `-` aimed down)
     * directly from Android's 3x3 row-major device-to-ENU rotation matrix `R`.
     * Back camera optical axis in device coords is `(0, 0, -1)`, so in ENU world it is `(-R[2], -R[5], -R[8])`.
     */
    fun computeCameraElevationDegFromRotationMatrix(r9: FloatArray): Float {
        if (r9.size < 9) return 0f
        val fEast = -r9[2].toDouble()
        val fNorth = -r9[5].toDouble()
        val fUp = -r9[8].toDouble()
        val horiz = hypot(fEast, fNorth).coerceAtLeast(1e-6)
        return Math.toDegrees(atan2(fUp, horiz)).toFloat().coerceIn(-88f, 88f)
    }

    /**
     * Computes back-camera optical axis elevation angle in degrees (`+` aimed up, `-` aimed down)
     * from gravity/accelerometer proper acceleration `(ax, ay, az)` (which points toward Zenith/+Up at rest).
     */
    fun computeCameraElevationDegFromGravity(ax: Float, ay: Float, az: Float): Float {
        val horiz = hypot(ax.toDouble(), ay.toDouble()).coerceAtLeast(1e-6)
        return Math.toDegrees(atan2(-az.toDouble(), horiz)).toFloat().coerceIn(-88f, 88f)
    }

    /**
     * Maps normalized sensor coordinates `(uSensor, vSensor)` in `[0, 1]` to upright bitmap
     * normalized coordinates `(uUp, vUp)` after clockwise rotation by `rotCwDeg` (`0, 90, 180, 270`).
     */
    fun sensorNormToUpright(uSensor: Float, vSensor: Float, rotCwDeg: Int): Pair<Float, Float> {
        return when (((rotCwDeg % 360) + 360) % 360) {
            90 -> (1f - vSensor) to uSensor
            180 -> (1f - uSensor) to (1f - vSensor)
            270 -> vSensor to (1f - uSensor)
            else -> uSensor to vSensor
        }
    }

    /**
     * Inverse of [sensorNormToUpright]: maps upright bitmap normalized coordinates `(uUp, vUp)`
     * back to raw sensor normalized coordinates `(uSensor, vSensor)` for exact CameraIntrinsics unprojection.
     */
    fun uprightNormToSensor(uUp: Float, vUp: Float, rotCwDeg: Int): Pair<Float, Float> {
        return when (((rotCwDeg % 360) + 360) % 360) {
            90 -> vUp to (1f - uUp)
            180 -> (1f - uUp) to (1f - vUp)
            270 -> (1f - vUp) to uUp
            else -> uUp to vUp
        }
    }

    /**
     * Rotation-invariant 2D PCA oriented bounding box + convex-hull concavity ratio + multi-crest counter
     * operating on Topographic Z-up points `[x, y, z_up, ...]`.
     */
    fun analyzePointCloudPcaAndConcavity(topoXyz: FloatArray): CloudShapePcaMetrics {
        val n = topoXyz.size / 3
        if (n < 8) {
            return CloudShapePcaMetrics(3.5f, 3.5f, 1.8f, 0.05f, 1)
        }

        var meanX = 0.0
        var meanY = 0.0
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val x = topoXyz[i * 3]
            val y = topoXyz[i * 3 + 1]
            val z = topoXyz[i * 3 + 2]
            meanX += x
            meanY += y
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
        }
        meanX /= n
        meanY /= n

        var cxx = 0.0
        var cxy = 0.0
        var cyy = 0.0
        for (i in 0 until n) {
            val dx = topoXyz[i * 3] - meanX
            val dy = topoXyz[i * 3 + 1] - meanY
            cxx += dx * dx
            cxy += dx * dy
            cyy += dy * dy
        }
        val theta = 0.5 * atan2(2.0 * cxy, cxx - cyy)
        val ux = cos(theta).toFloat()
        val uy = sin(theta).toFloat()
        val vx = -uy
        val vy = ux

        val uVals = FloatArray(n)
        val vVals = FloatArray(n)
        for (i in 0 until n) {
            val dx = (topoXyz[i * 3] - meanX).toFloat()
            val dy = (topoXyz[i * 3 + 1] - meanY).toFloat()
            uVals[i] = dx * ux + dy * uy
            vVals[i] = dx * vx + dy * vy
        }
        val uSorted = uVals.copyOf().also { it.sort() }
        val vSorted = vVals.copyOf().also { it.sort() }

        // Trimmed 3%..97% quantiles eliminate isolated tracking outliers while keeping true OBB span
        val lo = ((n - 1) * 0.03f).toInt()
        val hi = ((n - 1) * 0.97f).toInt().coerceAtLeast(lo)
        val uMin = uSorted[lo]
        val uMax = uSorted[hi]
        val vMin = vSorted[lo]
        val vMax = vSorted[hi]

        val spanU = (uMax - uMin).coerceIn(0.6f, 60f)
        val spanV = (vMax - vMin).coerceIn(0.6f, 60f)
        val lengthM = max(spanU, spanV)
        val widthM = min(spanU, spanV)
        val heightM = (maxZ - minZ).coerceIn(0.3f, 20f)

        // 12x12 OBB occupancy grid vs 2D convex hull of occupied cells to detect concave loader bites
        val gDim = 12
        val occ = BooleanArray(gDim * gDim)
        val cellMaxZ = FloatArray(gDim * gDim) { Float.NEGATIVE_INFINITY }
        for (i in 0 until n) {
            val gu = (((uVals[i] - uMin) / max(0.2f, spanU)) * gDim).toInt()
            val gv = (((vVals[i] - vMin) / max(0.2f, spanV)) * gDim).toInt()
            if (gu in 0 until gDim && gv in 0 until gDim) {
                val idx = gv * gDim + gu
                occ[idx] = true
                val z = topoXyz[i * 3 + 2]
                if (z > cellMaxZ[idx]) cellMaxZ[idx] = z
            }
        }

        // Morphological 3x3 closing fills internal sparse pinhole gaps without filling real outer bites
        val closed = occ.copyOf()
        for (y in 0 until gDim) {
            for (x in 0 until gDim) {
                if (!occ[y * gDim + x]) {
                    var nb = 0
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val nx = x + dx
                            val ny = y + dy
                            if (nx in 0 until gDim && ny in 0 until gDim && occ[ny * gDim + nx]) nb++
                        }
                    }
                    if (nb >= 5) closed[y * gDim + x] = true
                }
            }
        }

        val pts2d = ArrayList<Pair<Float, Float>>()
        var occupiedCount = 0
        for (y in 0 until gDim) {
            for (x in 0 until gDim) {
                if (closed[y * gDim + x]) {
                    occupiedCount++
                    // Add 4 cell corners in normalized grid units so hull area & occupied area use identical units
                    pts2d.add(x.toFloat() to y.toFloat())
                    pts2d.add((x + 1).toFloat() to y.toFloat())
                    pts2d.add((x + 1).toFloat() to (y + 1).toFloat())
                    pts2d.add(x.toFloat() to (y + 1).toFloat())
                }
            }
        }

        val concavity = if (occupiedCount >= 6 && pts2d.size >= 4) {
            val hullArea = convexHullArea2D(pts2d)
            val occArea = occupiedCount.toFloat()
            if (hullArea > 1f) ((hullArea - occArea) / hullArea).coerceIn(0f, 0.65f) else 0.04f
        } else {
            0.05f
        }

        // Count distinct local elevation peaks above 65% of max height
        val crestThresh = minZ + 0.65f * heightM
        val peaks = ArrayList<Pair<Int, Int>>()
        for (y in 0 until gDim) {
            for (x in 0 until gDim) {
                val hz = cellMaxZ[y * gDim + x]
                if (hz < crestThresh) continue
                var isLocalMax = true
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        val ny = y + dy
                        if (nx in 0 until gDim && ny in 0 until gDim && cellMaxZ[ny * gDim + nx] > hz) {
                            isLocalMax = false
                        }
                    }
                }
                if (isLocalMax) peaks.add(x to y)
            }
        }

        return CloudShapePcaMetrics(
            widthM = widthM,
            lengthM = lengthM,
            heightM = heightM,
            concavityRatio = concavity,
            multiCrestCount = peaks.size.coerceAtLeast(1),
        )
    }

    /**
     * Transforms a Topographic Z-up weighted point cloud `[x, y, z_up, w, ...]` into a Box/Bunker's
     * local frame (`x in [0..boxWidthM]`, `y in [0 = back wall .. boxDepthM = front opening]`, `z = height`)
     * using two tapped front corners (`frontLeftTopo`, `frontRightTopo`) and auto-calibrating scale!
     */
    fun transformTopoCloudToBunkerLocal(
        topoXyzw: FloatArray,
        frontLeftTopo: Vec3F,
        frontRightTopo: Vec3F,
        inwardHintTopoXY: Pair<Float, Float>,
        boxWidthM: Float,
        boxDepthM: Float,
    ): BunkerAlignmentResult {
        val dxFront = frontRightTopo.x - frontLeftTopo.x
        val dyFront = frontRightTopo.y - frontLeftTopo.y
        val measuredW = hypot(dxFront.toDouble(), dyFront.toDouble()).toFloat()
        if (measuredW < 0.25f) {
            return BunkerAlignmentResult(FloatArray(0), measuredW, 1f)
        }

        val scale = (boxWidthM / measuredW).coerceIn(0.55f, 1.85f)
        val exX = dxFront / measuredW
        val exY = dyFront / measuredW

        // Perpendicular unit vector pointing INTO the bunker (from front opening toward back wall)
        var inX = -exY
        var inY = exX
        val dotHint = inX * inwardHintTopoXY.first + inY * inwardHintTopoXY.second
        if (dotHint < 0f) {
            inX = -inX
            inY = -inY
        }

        val floorZ = 0.5f * (frontLeftTopo.z + frontRightTopo.z)
        val out = ArrayList<Float>(topoXyzw.size)
        var i = 0
        while (i + 3 < topoXyzw.size) {
            val relX = topoXyzw[i] - frontLeftTopo.x
            val relY = topoXyzw[i + 1] - frontLeftTopo.y
            val relZ = topoXyzw[i + 2] - floorZ

            val localX = (relX * exX + relY * exY) * scale
            val distIntoBox = (relX * inX + relY * inY) * scale
            // BunkerCellSolver convention: y = 0 at back wall, y = boxDepthM at front opening
            val localY = boxDepthM - distIntoBox
            val localH = relZ * scale

            if (localX in -0.15f..(boxWidthM + 0.15f) &&
                localY in -0.25f..(boxDepthM + 1.5f) &&
                localH in -0.15f..15.0f
            ) {
                out.add(localX)
                out.add(localY)
                out.add(localH)
                out.add(topoXyzw[i + 3])
            }
            i += 4
        }
        return BunkerAlignmentResult(
            localXyzw = out.toFloatArray(),
            measuredFrontWidthM = measuredW,
            appliedScaleFactor = scale,
        )
    }

    private fun convexHullArea2D(points: List<Pair<Float, Float>>): Float {
        val sorted = points.sortedWith(compareBy<Pair<Float, Float>> { it.first }.thenBy { it.second })
        if (sorted.size < 3) return 0f

        fun cross(o: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)

        val lower = ArrayList<Pair<Float, Float>>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0f) {
                lower.removeAt(lower.lastIndex)
            }
            lower.add(p)
        }
        val upper = ArrayList<Pair<Float, Float>>()
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0f) {
                upper.removeAt(upper.lastIndex)
            }
            upper.add(p)
        }
        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        val hull = lower + upper
        if (hull.size < 3) return 0f

        var area2 = 0f
        for (i in hull.indices) {
            val a = hull[i]
            val b = hull[(i + 1) % hull.size]
            area2 += a.first * b.second - b.first * a.second
        }
        return 0.5f * kotlin.math.abs(area2)
    }
}
