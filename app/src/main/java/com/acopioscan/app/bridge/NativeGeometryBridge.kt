package com.acopioscan.app.bridge

import com.acopioscan.app.data.GeometricShapeUi
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.data.VolumeSolveUi

data class DepthScaleFitUi(
    val valid: Boolean,
    val scaleA: Float,
    val shiftB: Float,
    val inlierCount: Int,
    val rmseM: Float,
)

data class GeometricCalcUi(
    val volumeM3: Float,
    val baseAreaM2: Float,
    val slopeAngleDeg: Float,
)

data class RawSceneClassification(
    val stockpileType: StockpileTypeUi,
    val recommendedTool: RecommendedToolUi,
    val detectedWalls: Int,
    val confidence: Float,
    val isIndoorShed: Boolean,
)

/**
 * JNI bridge to `libacopioscan_native.so` (C++20 Constrained Delaunay TIN, Bowditch Loop Closure,
 * RANSAC Inclined Base Plane, Bunker Cell Solver, Monocular Depth RANSAC, and Auto-Classifier).
 */
object NativeGeometryBridge {
    private val loaded: Boolean = runCatching {
        System.loadLibrary("acopioscan_native")
        true
    }.getOrDefault(false)

    val isNativeLoaded: Boolean get() = loaded

    fun solveFreeStockpileTin(
        perimeterXyz: FloatArray,
        surfaceXyzw: FloatArray,
        lastIsClosingShot: Boolean,
        metricScaleFactor: Float = 1.0f,
        reposeAngleDeg: Float = 36.0f,
        manualPeakHeightM: Float = 0.0f,
    ): VolumeSolveUi {
        if (!loaded || perimeterXyz.size < 9) return VolumeSolveUi(valid = false)
        val raw = nativeSolveFreeStockpileTin(
            perimeterXyz,
            surfaceXyzw,
            lastIsClosingShot,
            metricScaleFactor,
            reposeAngleDeg,
            manualPeakHeightM
        )
        return unpackVolumeResult(raw)
    }

    fun solveBunkerRapid(
        wallCount: Int,
        widthM: Float,
        depthM: Float,
        wallHeightM: Float,
        reposeDeg: Float,
        profile9: FloatArray,
    ): VolumeSolveUi {
        if (!loaded || profile9.size < 9) return VolumeSolveUi(valid = false)
        val raw = nativeSolveBunkerRapid(
            wallCount, widthM, depthM, wallHeightM, reposeDeg, profile9
        )
        return unpackVolumeResult(raw)
    }

    fun solveBunkerPointCloud(
        wallCount: Int,
        widthM: Float,
        depthM: Float,
        wallHeightM: Float,
        reposeDeg: Float,
        localXyzw: FloatArray,
    ): VolumeSolveUi {
        if (!loaded) return VolumeSolveUi(valid = false)
        val raw = nativeSolveBunkerPointCloud(
            wallCount, widthM, depthM, wallHeightM, reposeDeg, localXyzw
        )
        return unpackVolumeResult(raw)
    }

    fun alignMonocularDepthRansac(
        relDepth: FloatArray,
        metricDepthM: FloatArray,
    ): DepthScaleFitUi {
        if (!loaded || relDepth.size < 4 || metricDepthM.size < 4) {
            return DepthScaleFitUi(false, 1f, 0f, 0, 0f)
        }
        val out = nativeAlignMonocularDepthRansac(relDepth, metricDepthM)
        if (out.size < 5) return DepthScaleFitUi(false, 1f, 0f, 0, 0f)
        return DepthScaleFitUi(
            valid = out[0] > 0.5f,
            scaleA = out[1],
            shiftB = out[2],
            inlierCount = out[3].toInt(),
            rmseM = out[4],
        )
    }

    fun classifyScene(features14: FloatArray): RawSceneClassification {
        if (!loaded || features14.size < 14) {
            return RawSceneClassification(
                StockpileTypeUi.FREE_IRREGULAR,
                RecommendedToolUi.SMART_TIN_3D,
                0,
                0.7f,
                false
            )
        }
        val out = nativeClassifyScene(features14)
        return RawSceneClassification(
            stockpileType = StockpileTypeUi.fromId(out[0].toInt()),
            recommendedTool = RecommendedToolUi.fromId(out[1].toInt()),
            detectedWalls = out[2].toInt(),
            confidence = out[3],
            isIndoorShed = out[4] > 0.5f,
        )
    }

    fun solveGeometricShape(
        shape: GeometricShapeUi,
        p1: Float,
        p2: Float,
        p3: Float = 0f,
        p4: Float = 0f,
        p5: Float = 0f,
    ): GeometricCalcUi {
        if (!loaded) return GeometricCalcUi(0f, 0f, 0f)
        val out = nativeSolveGeometricShape(shape.id, p1, p2, p3, p4, p5)
        if (out.size < 3) return GeometricCalcUi(0f, 0f, 0f)
        return GeometricCalcUi(out[0], out[1], out[2])
    }

    fun computeInclinometerHeight(
        horizontalDistM: Float,
        alphaBaseDeg: Float,
        alphaPeakDeg: Float,
    ): Float {
        if (!loaded) return 0f
        return nativeComputeInclinometerHeight(horizontalDistM, alphaBaseDeg, alphaPeakDeg)
    }

    private fun unpackVolumeResult(raw: FloatArray): VolumeSolveUi {
        val headerAndMaps = 20 + 4096 + 64
        if (raw.size < headerAndMaps || raw[0] < 0.5f) {
            return VolumeSolveUi(valid = false)
        }
        val heatmap = raw.copyOfRange(20, 20 + 4096)
        val profile = raw.copyOfRange(20 + 4096, headerAndMaps)
        val vCount = raw[18].toInt().coerceAtLeast(0)
        val tCount = raw[19].toInt().coerceAtLeast(0)

        val vStart = headerAndMaps
        val vEnd = (vStart + vCount * 3).coerceAtMost(raw.size)
        val verts = if (vEnd > vStart) raw.copyOfRange(vStart, vEnd) else FloatArray(0)

        val tStart = vEnd
        val tEnd = (tStart + tCount * 3).coerceAtMost(raw.size)
        val tris = IntArray((tEnd - tStart).coerceAtLeast(0)) { i -> raw[tStart + i].toInt() }

        return VolumeSolveUi(
            valid = true,
            volumeM3 = raw[1],
            volumeMinM3 = raw[2],
            volumeMaxM3 = raw[3],
            uncertaintyPct = raw[4],
            baseAreaM2 = raw[5],
            perimeterM = raw[6],
            maxHeightM = raw[7],
            meanHeightM = raw[8],
            coveragePct = raw[9],
            closureDriftM = raw[10],
            baseSlopeDeg = raw[11],
            triangleCount = raw[12].toInt(),
            filteredPointCount = raw[13].toInt(),
            minX = raw[14],
            maxX = raw[15],
            minY = raw[16],
            maxY = raw[17],
            heatmap64x64 = heatmap,
            crossSection64 = profile,
            meshVerticesXyz = verts,
            meshTriangleIndices = tris,
        )
    }

    private external fun nativeSolveFreeStockpileTin(
        perimeterXyz: FloatArray,
        surfaceXyzw: FloatArray,
        lastIsClosingShot: Boolean,
        metricScaleFactor: Float,
        reposeAngleDeg: Float,
        manualPeakHeightM: Float,
    ): FloatArray

    private external fun nativeSolveBunkerRapid(
        wallCount: Int,
        widthM: Float,
        depthM: Float,
        wallHeightM: Float,
        reposeDeg: Float,
        profile9: FloatArray,
    ): FloatArray

    private external fun nativeSolveBunkerPointCloud(
        wallCount: Int,
        widthM: Float,
        depthM: Float,
        wallHeightM: Float,
        reposeDeg: Float,
        localXyzw: FloatArray,
    ): FloatArray

    private external fun nativeAlignMonocularDepthRansac(
        relDepth: FloatArray,
        metricDepthM: FloatArray,
    ): FloatArray

    private external fun nativeClassifyScene(features14: FloatArray): FloatArray

    private external fun nativeSolveGeometricShape(
        shapeId: Int,
        p1: Float,
        p2: Float,
        p3: Float,
        p4: Float,
        p5: Float,
    ): FloatArray

    private external fun nativeComputeInclinometerHeight(
        horizontalDistM: Float,
        alphaBaseDeg: Float,
        alphaPeakDeg: Float,
    ): Float
}
