package com.acopioscan.app

import com.acopioscan.app.ai.AggregateMaterialClassifier
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.StockpileMeasurementRecord
import com.acopioscan.app.data.StockpileTypeUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AcopioMathAndModelTest {

    @Test
    fun ade20kSceneStatsDetectsIndoorThreeWallBunkerAndObstacleMasks() {
        val w = 128
        val h = 128
        val seg = FloatArray(w * h) { AggregateMaterialClassifier.CLASS_EARTH.toFloat() }

        // Top 30% ceiling (galpón/shed)
        for (y in 0 until 38) {
            for (x in 0 until w) {
                seg[y * w + x] = AggregateMaterialClassifier.CLASS_CEILING.toFloat()
            }
        }
        // Mid band: left wall, center back wall, right wall
        for (y in 38 until 96) {
            for (x in 0 until w) {
                seg[y * w + x] = AggregateMaterialClassifier.CLASS_WALL.toFloat()
            }
        }
        // Add a worker (class 13) and truck (class 21) in bottom corner
        for (y in 96 until 120) {
            for (x in 0 until 24) {
                seg[y * w + x] = AggregateMaterialClassifier.CLASS_PERSON.toFloat()
            }
            for (x in 24 until 48) {
                seg[y * w + x] = AggregateMaterialClassifier.CLASS_CAR.toFloat()
            }
        }

        val stats = AggregateMaterialClassifier.computeAde20kSceneStats(seg, w, h)
        assertTrue("Ceiling should be detected", stats.ceilingRatio > 0.70f)
        assertEquals(0f, stats.skyRatio, 0.01f)
        assertTrue("Left wall should be high", stats.wallLeftRatio > 0.60f)
        assertTrue("Center wall should be high", stats.wallCenterRatio > 0.60f)
        assertTrue("Right wall should be high", stats.wallRightRatio > 0.60f)
        assertTrue("Workers & trucks must register in obstacle mask", stats.obstacleMaskRatio > 0.04f)
        assertTrue(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_PERSON))
        assertTrue(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_CAR))
        assertTrue(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_SKY))
        assertFalse(AggregateMaterialClassifier.isExcludedObstacleClass(AggregateMaterialClassifier.CLASS_EARTH))
    }

    @Test
    fun cielabMaterialClassifierSeparatesSandStoneAndTopsoil() {
        val w = 64
        val h = 64

        // 1. Bright smooth golden sand -> Arena fina seca
        val fineSand = IntArray(w * h) { argb(214, 186, 134) }
        val sandRes = AggregateMaterialClassifier.classifyAggregatePatch(fineSand, w, h)
        assertEquals("Arena fina seca", sandRes.materialName)

        // 2. Rough neutral gray checkerboard -> Piedra partida
        val crushedStone = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val v = if ((x + y) % 2 == 0) 152 else 112
            argb(v, v, v + 2)
        }
        val stoneRes = AggregateMaterialClassifier.classifyAggregatePatch(crushedStone, w, h)
        assertTrue(
            "Expected crushed stone, got ${stoneRes.materialName}",
            stoneRes.materialName.startsWith("Piedra partida")
        )

        // 3. Very dark soil -> Tierra negra / vegetal
        val topsoil = IntArray(w * h) { argb(56, 46, 38) }
        val soilRes = AggregateMaterialClassifier.classifyAggregatePatch(topsoil, w, h)
        assertEquals("Tierra negra / vegetal", soilRes.materialName)
    }

    @Test
    fun measurementDeltaVolumeAndTonnageAreExact() {
        val rec = StockpileMeasurementRecord(
            title = "Box 1 — Arena Gruesa",
            stockpileType = StockpileTypeUi.BUNKER_3_WALL,
            toolUsed = RecommendedToolUi.BUNKER_CELL_SCAN,
            materialName = "Arena gruesa / húmeda",
            densityTnPerM3 = 1.65f,
            moistureCorrectionFactor = 1.0f,
            volumeM3 = 48.0f,
            volumeMinM3 = 46.5f,
            volumeMaxM3 = 49.5f,
            uncertaintyPct = 3.1f,
            weightTons = 79.2f,
            baseAreaM2 = 35.0f,
            perimeterM = 24.0f,
            maxHeightM = 2.4f,
            coveragePct = 95f,
            closureDriftM = 0f,
            baseSlopeDeg = 0f,
            previousVolumeM3 = 60.0f,
        )

        assertNotNull(rec.deltaVolumeM3)
        assertTrue(abs(rec.deltaVolumeM3!! - (-12.0f)) < 1e-4f)
        assertTrue(abs(rec.deltaTons!! - (-19.8f)) < 1e-3f)
        val formatted = rec.formattedDelta()
        assertNotNull(formatted)
        assertTrue("Expected negative delta string, got $formatted", formatted!!.startsWith("-12.0 m³"))
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}
