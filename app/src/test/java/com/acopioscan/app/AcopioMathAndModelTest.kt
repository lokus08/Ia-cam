package com.acopioscan.app

import com.acopioscan.app.ai.AggregateMaterialClassifier
import com.acopioscan.app.ar.ArCoordinateTransform
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.StockpileMeasurementRecord
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.data.Vec3F
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class AcopioMathAndModelTest {

    @Test
    fun arWorldYUpConvertsCleanlyToRightHandedTopographicZUp() {
        // Horizontal ground circle of radius 3.0 m in ARCore Y-up (arY = -1.45 m constant floor)
        val n = 16
        val r = 3.0f
        val arPacked = FloatArray(n * 3)
        for (i in 0 until n) {
            val ang = (2.0 * PI * i) / n
            arPacked[i * 3] = (r * cos(ang)).toFloat()       // arX (right)
            arPacked[i * 3 + 1] = -1.45f                     // arY (vertical floor height)
            arPacked[i * 3 + 2] = -(r * sin(ang)).toFloat()  // arZ (-Z is north)
        }
        val topo = ArCoordinateTransform.arPackedXyzToTopo(arPacked)
        var signedArea2 = 0.0
        for (i in 0 until n) {
            val x0 = topo[i * 3].toDouble()
            val y0 = topo[i * 3 + 1].toDouble()
            val z0 = topo[i * 3 + 2].toDouble()
            assertEquals(-1.45, z0, 1e-5)
            val j = (i + 1) % n
            val x1 = topo[j * 3].toDouble()
            val y1 = topo[j * 3 + 1].toDouble()
            signedArea2 += (x0 * y1 - x1 * y0)
        }
        val area = 0.5 * signedArea2
        // Positive CCW area ~ pi * 3^2 = 28.27 m^2 (16-gon = 16 * 0.5 * 9 * sin(2pi/16) = 27.55 m^2)
        assertEquals(27.55, area, 0.15)
    }

    @Test
    fun inclinometerRotationMatrixAndGravityFormulasAgreeInSignAndRoll() {
        // Test elevation angles from -35° (aimed down at base) to +45° (aimed up at crest), with 30° phone roll!
        val rollRad = Math.toRadians(30.0)
        val cr = cos(rollRad)
        val sr = sin(rollRad)

        for (elevDeg in listOf(-35.0, -12.5, 0.0, 18.0, 42.0)) {
            val a = Math.toRadians(elevDeg)
            val ca = cos(a)
            val sa = sin(a)

            // Build orthonormal device-to-ENU matrix R = R_pitch_cam(a) * R_roll(roll):
            // Unrolled device facing North at elevation `a`:
            //   +X_dev = (1, 0, 0)
            //   +Y_dev = (0, -sin a, cos a)
            //   +Z_dev = (0, -cos a, -sin a)  [since back camera -Z_dev = (0, cos a, sin a)]
            val x0 = Vec3F(1f, 0f, 0f)
            val y0 = Vec3F(0f, (-sa).toFloat(), ca.toFloat())
            val zdev = Vec3F(0f, (-ca).toFloat(), (-sa).toFloat())

            // Apply roll around Z_dev optical axis: X' = cr*X0 + sr*Y0, Y' = -sr*X0 + cr*Y0, Z' = Z_dev
            val xDev = Vec3F(
                (cr * x0.x + sr * y0.x).toFloat(),
                (cr * x0.y + sr * y0.y).toFloat(),
                (cr * x0.z + sr * y0.z).toFloat(),
            )
            val yDev = Vec3F(
                (-sr * x0.x + cr * y0.x).toFloat(),
                (-sr * x0.y + cr * y0.y).toFloat(),
                (-sr * x0.z + cr * y0.z).toFloat(),
            )

            // Row-major R whose columns are xDev, yDev, zdev in ENU
            val r9 = floatArrayOf(
                xDev.x, yDev.x, zdev.x,
                xDev.y, yDev.y, zdev.y,
                xDev.z, yDev.z, zdev.z,
            )
            // Proper acceleration in device frame = R^T * (0, 0, +g) = g * Row2(R)
            val g = 9.81f
            val ax = g * r9[6]
            val ay = g * r9[7]
            val az = g * r9[8]

            val degFromRot = ArCoordinateTransform.computeCameraElevationDegFromRotationMatrix(r9)
            val degFromGrav = ArCoordinateTransform.computeCameraElevationDegFromGravity(ax, ay, az)

            assertEquals("RotMatrix mismatch at $elevDeg", elevDeg.toFloat(), degFromRot, 0.02f)
            assertEquals("Gravity mismatch at $elevDeg", elevDeg.toFloat(), degFromGrav, 0.02f)
        }
    }

    @Test
    fun uprightAndSensorIntrinsicsMappingIsExactBijectionForAllRotations() {
        for (rot in listOf(0, 90, 180, 270)) {
            for ((u, v) in listOf(0.12f to 0.83f, 0.50f to 0.50f, 0.91f to 0.24f)) {
                val (uUp, vUp) = ArCoordinateTransform.sensorNormToUpright(u, v, rot)
                val (uBack, vBack) = ArCoordinateTransform.uprightNormToSensor(uUp, vUp, rot)
                assertEquals("u roundtrip failed at rot=$rot", u, uBack, 1e-5f)
                assertEquals("v roundtrip failed at rot=$rot", v, vBack, 1e-5f)
            }
        }
    }

    @Test
    fun pcaAndConcavityDetectRotatedRidgeAndConcaveLoaderBite() {
        // 1. 10m x 3m ridge rotated 45° in XY -> must still report ~10m length and ~3m width (aspect > 2.5)
        val ridgePts = ArrayList<Float>()
        val c45 = cos(PI / 4.0).toFloat()
        val s45 = sin(PI / 4.0).toFloat()
        for (iu in 0..20) {
            val u = -5f + 10f * (iu / 20f)
            for (iv in 0..10) {
                val v = -1.5f + 3.0f * (iv / 10f)
                val x = u * c45 - v * s45
                val y = u * s45 + v * c45
                val z = 1.8f * (1f - abs(v) / 1.5f)
                ridgePts.add(x); ridgePts.add(y); ridgePts.add(z)
            }
        }
        val ridgePca = ArCoordinateTransform.analyzePointCloudPcaAndConcavity(ridgePts.toFloatArray())
        assertTrue("Expected rotated ridge length > 8.5m, got ${ridgePca.lengthM}", ridgePca.lengthM > 8.5f)
        assertTrue("Expected rotated ridge width < 3.5m, got ${ridgePca.widthM}", ridgePca.widthM < 3.5f)
        assertTrue("Convex ridge should have low concavity, got ${ridgePca.concavityRatio}", ridgePca.concavityRatio < 0.12f)

        // 2. Concave L-shaped stockpile (loader bite removing a large quadrant) -> concavityRatio >= 0.14
        val lPts = ArrayList<Float>()
        for (ix in 0..15) {
            for (iy in 0..15) {
                val x = 6f * (ix / 15f)
                val y = 6f * (iy / 15f)
                if (x > 2.4f && y > 2.4f) continue // excavated loader bite!
                lPts.add(x); lPts.add(y); lPts.add(1.5f)
            }
        }
        val lPca = ArCoordinateTransform.analyzePointCloudPcaAndConcavity(lPts.toFloatArray())
        assertTrue("Concave L-shape should yield concavity >= 0.14, got ${lPca.concavityRatio}", lPca.concavityRatio >= 0.14f)
    }

    @Test
    fun bunkerFrontAlignmentAutoScalesAndMapsBackWallToZero() {
        // Real box is 6.0m wide x 8.0m deep. AR measured front corners 4.8m apart -> scale = 1.25x
        val frontL = Vec3F(0f, 0f, -1.2f)
        val frontR = Vec3F(4.8f, 0f, -1.2f)
        // Point 6.4m inward in raw AR (+Y) = 6.4 * 1.25 = 8.0m inward -> back wall (localY = 0.0m)!
        // Height 1.6m above floor in raw AR -> 1.6 * 1.25 = 2.0m scaled height!
        val cloud = floatArrayOf(
            2.4f, 6.4f, -1.2f + 1.6f, 1.0f,  // center of back wall
            2.4f, 0.0f, -1.2f + 0.0f, 1.0f,  // center of front opening
        )
        val res = ArCoordinateTransform.transformTopoCloudToBunkerLocal(
            topoXyzw = cloud,
            frontLeftTopo = frontL,
            frontRightTopo = frontR,
            inwardHintTopoXY = 0f to 1f,
            boxWidthM = 6.0f,
            boxDepthM = 8.0f,
        )
        assertEquals(1.25f, res.appliedScaleFactor, 1e-4f)
        assertEquals(8, res.localXyzw.size)
        // Point 0: localX = 3.0m, localY = 0.0m (back wall), localH = 2.0m
        assertEquals(3.0f, res.localXyzw[0], 1e-3f)
        assertEquals(0.0f, res.localXyzw[1], 1e-3f)
        assertEquals(2.0f, res.localXyzw[2], 1e-3f)
        // Point 1: localX = 3.0m, localY = 8.0m (front opening), localH = 0.0m
        assertEquals(3.0f, res.localXyzw[4], 1e-3f)
        assertEquals(8.0f, res.localXyzw[5], 1e-3f)
        assertEquals(0.0f, res.localXyzw[6], 1e-3f)
    }

    @Test
    fun ade20kSceneStatsDetectsIndoorThreeWallBunkerAndObstacleMasks() {
        val w = 128
        val h = 128
        val seg = FloatArray(w * h) { AggregateMaterialClassifier.CLASS_EARTH.toFloat() }

        for (y in 0 until 38) {
            for (x in 0 until w) seg[y * w + x] = AggregateMaterialClassifier.CLASS_CEILING.toFloat()
        }
        for (y in 38 until 96) {
            for (x in 0 until w) seg[y * w + x] = AggregateMaterialClassifier.CLASS_WALL.toFloat()
        }
        for (y in 96 until 120) {
            for (x in 0 until 24) seg[y * w + x] = AggregateMaterialClassifier.CLASS_PERSON.toFloat()
            for (x in 24 until 48) seg[y * w + x] = AggregateMaterialClassifier.CLASS_CAR.toFloat()
        }

        val stats = AggregateMaterialClassifier.computeAde20kSceneStats(seg, w, h)
        assertTrue(stats.ceilingRatio > 0.70f)
        assertEquals(0f, stats.skyRatio, 0.01f)
        assertTrue(stats.wallLeftRatio > 0.60f)
        assertTrue(stats.wallCenterRatio > 0.60f)
        assertTrue(stats.wallRightRatio > 0.60f)
        assertTrue(stats.obstacleMaskRatio > 0.04f)
        assertTrue(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_PERSON))
        assertTrue(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_CAR))
        assertTrue(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_SKY))
        assertFalse(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_EARTH))
    }

    @Test
    fun cielabMaterialClassifierSeparatesSandStoneAndTopsoil() {
        val w = 64
        val h = 64

        val fineSand = IntArray(w * h) { argb(214, 186, 134) }
        assertEquals("Arena fina seca", AggregateMaterialClassifier.classifyAggregatePatch(fineSand, w, h).materialName)

        val crushedStone = IntArray(w * h) { idx ->
            val v = if (((idx % w) + (idx / w)) % 2 == 0) 152 else 112
            argb(v, v, v + 2)
        }
        assertTrue(AggregateMaterialClassifier.classifyAggregatePatch(crushedStone, w, h).materialName.startsWith("Piedra partida"))

        val topsoil = IntArray(w * h) { argb(56, 46, 38) }
        assertEquals("Tierra negra / vegetal", AggregateMaterialClassifier.classifyAggregatePatch(topsoil, w, h).materialName)
    }

    @Test
    fun separatedBulkingBankVolumeAndMoistureTonnageArePhysicallyExact() {
        // 100 m^3 of loose demolished concrete (density 1.35 tn/m^3, bulking 1.30x, moisture 1.00x)
        // -> Weight MUST be 135.0 tn (not 175.5 tn!), and bank volume = 100 / 1.30 = 76.92 m^3!
        val rec = StockpileMeasurementRecord(
            title = "Acopio Escombro",
            stockpileType = StockpileTypeUi.FREE_IRREGULAR,
            toolUsed = RecommendedToolUi.SMART_TIN_3D,
            materialName = "Escombro / Hormigón demolido",
            densityTnPerM3 = 1.35f,
            moistureCorrectionFactor = 1.00f,
            bulkingFactor = 1.30f,
            volumeM3 = 100.0f,
            volumeMinM3 = 96.0f,
            volumeMaxM3 = 104.0f,
            uncertaintyPct = 4.0f,
            weightTons = 135.0f,
            baseAreaM2 = 55.0f,
            perimeterM = 28.0f,
            maxHeightM = 3.2f,
            coveragePct = 92f,
            closureDriftM = 0.08f,
            baseSlopeDeg = 1.5f,
            previousVolumeM3 = 120.0f,
        )

        assertEquals(76.923f, rec.bankVolumeM3, 0.01f)
        assertEquals(12.5f, rec.trucks8m3, 0.01f)
        assertEquals(4.545f, rec.bateas22m3, 0.01f)
        assertNotNull(rec.deltaVolumeM3)
        assertEquals(-20.0f, rec.deltaVolumeM3!!, 1e-4f)
        assertEquals(-27.0f, rec.deltaTons!!, 1e-3f)
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}
