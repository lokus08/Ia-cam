package com.acopioscan.app.ai

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.opengl.Matrix
import com.acopioscan.app.bridge.NativeGeometryBridge
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.SavedBunkerBox
import com.acopioscan.app.data.SceneDiagnosisUi
import com.acopioscan.app.data.StockpileTypeUi
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ArPreScanGeometryMetrics(
    val arVerticalPlanes: Int = 0,
    val arOrthogonalWalls: Boolean = false,
    val arTrackingStable: Boolean = false,
    val estimatedWidthM: Float = 3.0f,
    val estimatedLengthM: Float = 3.0f,
    val estimatedHeightM: Float = 1.6f,
    val meanDistanceM: Float = 3.0f,
    val concavityRatio: Float = 0.05f,
)

/**
 * Captured ARCore camera keyframe in NATIVE SENSOR orientation so CameraIntrinsics (fx, fy, cx, cy)
 * align 1:1 with bitmap pixels during Depth-Anything-V2-Small metric RANSAC unprojection.
 */
data class ArCapturedKeyframe(
    val bitmap: Bitmap,
    val cameraToWorldMatrix16: FloatArray,
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    val sensorWidth: Int,
    val sensorHeight: Int,
    val sparseWorldPointsXyz: FloatArray,
)

/**
 * 100% Offline On-Device LiteRT 2.5 AI Engine ($0 cost):
 * 1) Google DeepLabV3+ EdgeTPU-XS ADE20K (32-class INT8, 3.9 MB):
 *    - Detects bunker retaining walls (left/center/right), shed ceiling, open sky, ground/pile
 *    - Masks out workers (class 13), trucks/loaders (class 21), and sky (class 3) from 3D depth
 * 2) Depth-Anything-V2-Small (WI8/AFP32, 27.7 MB):
 *    - Turns Samsung Galaxy A31 (no Raw Depth) into a dense 3D stockpile scanner via multi-view
 *      keyframe RANSAC metric alignment against ARCore sparse 3D points!
 *    - Also extends Galaxy S25 Ultra depth coverage cleanly beyond the 4 m Raw Depth limit.
 */
class LiteRtVisionEngine(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    private var adeInterpreter: Interpreter? = null
    private var depthInterpreter: Interpreter? = null

    val isAde20kAvailable: Boolean
        get() = runCatching { ensureAdeLoaded() != null }.getOrDefault(false)

    val isDepthV2Available: Boolean
        get() = runCatching { ensureDepthLoaded() != null }.getOrDefault(false)

    private val recommendedThreads: Int by lazy {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val totalGb = mi.totalMem / (1024L * 1024L * 1024L)
        // S25 Ultra (12 GB) uses 6 XNNPACK threads; Galaxy A31 (4-6 GB) uses 4 threads for low thermal load
        if (totalGb >= 8L) 6 else 4
    }

    private fun loadMappedAsset(assetPath: String): MappedByteBuffer {
        appContext.assets.openFd(assetPath).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                return fis.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    afd.startOffset,
                    afd.declaredLength
                )
            }
        }
    }

    private fun ensureAdeLoaded(): Interpreter? = synchronized(lock) {
        if (adeInterpreter != null) return adeInterpreter
        adeInterpreter = runCatching {
            val opts = Interpreter.Options()
                .setNumThreads(recommendedThreads)
                .setUseXNNPACK(true)
            Interpreter(loadMappedAsset(ADE_MODEL_ASSET), opts)
        }.getOrNull()
        return adeInterpreter
    }

    private fun ensureDepthLoaded(): Interpreter? = synchronized(lock) {
        if (depthInterpreter != null) return depthInterpreter
        depthInterpreter = runCatching {
            val opts = Interpreter.Options()
                .setNumThreads(recommendedThreads)
                .setUseXNNPACK(true)
            Interpreter(loadMappedAsset(DEPTH_MODEL_ASSET), opts)
        }.getOrNull()
        return depthInterpreter
    }

    /**
     * Runs ADE20K 512x512 INT8 segmentation on a bitmap.
     * Exact verified model contract:
     *   Input 0:  INT8 [1, 512, 512, 3], scale=1/127.5, zero_point=-1 -> byte = (rgb - 128).toByte()
     *   Output 0: FLOAT32 [1, 512, 512] argmax class IDs 0..31
     */
    fun runAde20kSegmentation(bitmap: Bitmap): FloatArray? {
        val interp = ensureAdeLoaded() ?: return null
        val scaled = if (bitmap.width == ADE_SIZE && bitmap.height == ADE_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, ADE_SIZE, ADE_SIZE, true)
        }
        val pixels = IntArray(ADE_SIZE * ADE_SIZE)
        scaled.getPixels(pixels, 0, ADE_SIZE, 0, 0, ADE_SIZE, ADE_SIZE)
        if (scaled !== bitmap) scaled.recycle()

        val inputBuf = ByteBuffer.allocateDirect(ADE_SIZE * ADE_SIZE * 3).order(ByteOrder.nativeOrder())
        for (px in pixels) {
            val r = ((px ushr 16) and 0xFF) - 128
            val g = ((px ushr 8) and 0xFF) - 128
            val b = (px and 0xFF) - 128
            inputBuf.put(r.toByte())
            inputBuf.put(g.toByte())
            inputBuf.put(b.toByte())
        }
        inputBuf.rewind()

        val outputBuf = ByteBuffer.allocateDirect(ADE_SIZE * ADE_SIZE * 4).order(ByteOrder.nativeOrder())
        synchronized(lock) {
            interp.run(inputBuf, outputBuf)
        }
        outputBuf.rewind()
        val out = FloatArray(ADE_SIZE * ADE_SIZE)
        outputBuf.asFloatBuffer().get(out)
        return out
    }

    /**
     * Runs Depth-Anything-V2-Small on a landscape camera frame.
     * Exact verified model contract:
     *   Input 0:  FLOAT32 [1, 3, 518, 686] (NCHW RGB, ImageNet mean/std normalized)
     *   Output 0: FLOAT32 [1, 518, 686] relative inverse depth (larger = closer)
     */
    fun runDepthAnythingV2(bitmap: Bitmap): FloatArray? {
        val interp = ensureDepthLoaded() ?: return null
        val scaled = if (bitmap.width == DEPTH_W && bitmap.height == DEPTH_H) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, DEPTH_W, DEPTH_H, true)
        }
        val planeSize = DEPTH_W * DEPTH_H
        val pixels = IntArray(planeSize)
        scaled.getPixels(pixels, 0, DEPTH_W, 0, 0, DEPTH_W, DEPTH_H)
        if (scaled !== bitmap) scaled.recycle()

        val inputBuf = ByteBuffer.allocateDirect(3 * planeSize * 4).order(ByteOrder.nativeOrder())
        val fb = inputBuf.asFloatBuffer()

        // NCHW layout: channel R, then G, then B
        val rPlane = FloatArray(planeSize)
        val gPlane = FloatArray(planeSize)
        val bPlane = FloatArray(planeSize)
        val inv255 = 1f / 255f
        for (i in 0 until planeSize) {
            val px = pixels[i]
            rPlane[i] = (((px ushr 16) and 0xFF) * inv255 - 0.485f) / 0.229f
            gPlane[i] = (((px ushr 8) and 0xFF) * inv255 - 0.456f) / 0.224f
            bPlane[i] = ((px and 0xFF) * inv255 - 0.406f) / 0.225f
        }
        fb.put(rPlane)
        fb.put(gPlane)
        fb.put(bPlane)
        inputBuf.rewind()

        val outputBuf = ByteBuffer.allocateDirect(planeSize * 4).order(ByteOrder.nativeOrder())
        synchronized(lock) {
            interp.run(inputBuf, outputBuf)
        }
        outputBuf.rewind()
        val out = FloatArray(planeSize)
        outputBuf.asFloatBuffer().get(out)
        return out
    }

    /**
     * 3-Second Smart Pre-Scan: fuses ADE20K segmentation + ARCore 3D geometry + CIELAB material
     * classification to auto-identify the stockpile type, suggest material, and choose the best tool.
     */
    fun analyzePreScanFrame(
        uprightBitmap: Bitmap,
        arMetrics: ArPreScanGeometryMetrics,
        savedBoxes: List<SavedBunkerBox>,
    ): SceneDiagnosisUi {
        val segMap = runCatching { runAde20kSegmentation(uprightBitmap) }.getOrNull()
        val stats = if (segMap != null) {
            AggregateMaterialClassifier.computeAde20kSceneStats(segMap, ADE_SIZE, ADE_SIZE)
        } else {
            Ade20kSceneStats(0f, 0f, 0f, 0f, 0.25f, 0.50f, 0f)
        }

        // Material suggestion from center pile patch (downsampled to 128x128 for speed)
        val small = Bitmap.createScaledBitmap(uprightBitmap, 128, 128, true)
        val argb = IntArray(128 * 128)
        small.getPixels(argb, 0, 128, 0, 0, 128, 128)
        small.recycle()
        val matSuggestion = AggregateMaterialClassifier.classifyAggregatePatch(argb, 128, 128)

        val features14 = floatArrayOf(
            stats.wallLeftRatio,
            stats.wallCenterRatio,
            stats.wallRightRatio,
            stats.ceilingRatio,
            stats.skyRatio,
            stats.groundPileRatio,
            arMetrics.arVerticalPlanes.toFloat(),
            if (arMetrics.arOrthogonalWalls) 1f else 0f,
            if (arMetrics.arTrackingStable) 1f else 0f,
            arMetrics.estimatedWidthM,
            arMetrics.estimatedLengthM,
            arMetrics.estimatedHeightM,
            arMetrics.meanDistanceM,
            arMetrics.concavityRatio,
        )
        val raw = NativeGeometryBridge.classifyScene(features14)

        val matchedBox = if (raw.detectedWalls >= 1) {
            savedBoxes.firstOrNull { it.wallCount == raw.detectedWalls } ?: savedBoxes.firstOrNull()
        } else {
            null
        }

        val reason = buildString {
            when (raw.recommendedTool) {
                RecommendedToolUi.BUNKER_CELL_SCAN -> {
                    append("Se detectaron ${raw.detectedWalls} muro(s) de contención")
                    if (raw.isIndoorShed) append(" bajo galpón/techo")
                    append(". El modo Box/Celda calcula el volumen desde el frente abierto sin caminar detrás.")
                }
                RecommendedToolUi.LARGE_PILE_HYBRID -> {
                    append("Acopio de gran porte (~${"%.1f".format(arMetrics.estimatedHeightM)} m o distancia > 6 m). ")
                    append("Combinar perímetro 3D + inclinómetro óptico reduce el error de cima.")
                }
                RecommendedToolUi.GEOMETRIC_QUICK -> {
                    append("Tracking AR inestable o no disponible. Se recomienda cálculo Geométrico + Inclinómetro.")
                }
                RecommendedToolUi.SMART_TIN_3D -> {
                    append("Acopio libre a cielo abierto (${raw.stockpileType.shortLabel}). ")
                    append("TIN Delaunay 3D + cierre Bowditch logra la mayor precisión.")
                }
            }
        }

        return SceneDiagnosisUi(
            stockpileType = raw.stockpileType,
            recommendedTool = raw.recommendedTool,
            detectedWalls = raw.detectedWalls,
            confidence = raw.confidence,
            isIndoorShed = raw.isIndoorShed,
            wallLeftRatio = stats.wallLeftRatio,
            wallCenterRatio = stats.wallCenterRatio,
            wallRightRatio = stats.wallRightRatio,
            skyRatio = stats.skyRatio,
            ceilingRatio = stats.ceilingRatio,
            suggestedMaterialName = matSuggestion.materialName,
            suggestedMaterialConfidence = matSuggestion.confidence,
            matchedBoxId = matchedBox?.id,
            summaryReason = reason,
        )
    }

    /**
     * Multi-view monocular dense 3D reconstruction using Depth-Anything-V2-Small calibrated
     * metrically per keyframe via C++20 RANSAC against ARCore sparse 3D points, with ADE20K
     * automatic masking of workers, trucks, and sky.
     *
     * Returns packed world-space weighted points [x, y, z, w, ...].
     */
    fun reconstructMetricCloudFromKeyframes(
        keyframes: List<ArCapturedKeyframe>,
        onProgress: (Float) -> Unit = {},
    ): FloatArray {
        if (keyframes.isEmpty() || ensureDepthLoaded() == null) return FloatArray(0)

        val worldPoints = ArrayList<Float>(keyframes.size * 48 * 36 * 4)
        val invPose = FloatArray(16)
        val worldPt = FloatArray(4)
        val camPt = FloatArray(4)
        val outWorldPt = FloatArray(4)

        val total = keyframes.size.toFloat()
        keyframes.forEachIndexed { idx, kf ->
            onProgress(idx / total)
            if (!Matrix.invertM(invPose, 0, kf.cameraToWorldMatrix16, 0)) return@forEachIndexed

            val depthMap = runCatching { runDepthAnythingV2(kf.bitmap) }.getOrNull() ?: return@forEachIndexed
            val segMask = runCatching { runAde20kSegmentation(kf.bitmap) }.getOrNull()

            // 1. Pair ARCore sparse 3D points with Depth-Anything-V2 relative inverse depth pixels
            val relList = ArrayList<Float>(256)
            val metList = ArrayList<Float>(256)
            val sparse = kf.sparseWorldPointsXyz
            val sx = DEPTH_W.toFloat() / kf.sensorWidth.coerceAtLeast(1)
            val sy = DEPTH_H.toFloat() / kf.sensorHeight.coerceAtLeast(1)

            var p = 0
            while (p + 2 < sparse.size) {
                worldPt[0] = sparse[p]
                worldPt[1] = sparse[p + 1]
                worldPt[2] = sparse[p + 2]
                worldPt[3] = 1f
                Matrix.multiplyMV(camPt, 0, invPose, 0, worldPt, 0)
                // ARCore camera convention: +X right, +Y up, -Z forward
                val metricZ = -camPt[2]
                if (metricZ in 0.45f..12.0f) {
                    val uSensor = kf.fx * (camPt[0] / metricZ) + kf.cx
                    val vSensor = kf.fy * (-camPt[1] / metricZ) + kf.cy
                    val uDepth = (uSensor * sx).toInt()
                    val vDepth = (vSensor * sy).toInt()
                    if (uDepth in 4 until (DEPTH_W - 4) && vDepth in 4 until (DEPTH_H - 4)) {
                        val rel = depthMap[vDepth * DEPTH_W + uDepth]
                        if (rel.isFinite() && rel > 1e-4f) {
                            relList.add(rel)
                            metList.add(metricZ)
                        }
                    }
                }
                p += 3
            }

            if (relList.size < 6) return@forEachIndexed
            val fit = NativeGeometryBridge.alignMonocularDepthRansac(
                relList.toFloatArray(),
                metList.toFloatArray()
            )
            if (!fit.valid || fit.inlierCount < 4) return@forEachIndexed

            // 2. Unproject a clean 48x36 metric grid ignoring workers (13), cars/trucks (21), and sky (3)
            val gridCols = 48
            val gridRows = 36
            val marginX = (DEPTH_W * 0.06f).toInt()
            val marginY = (DEPTH_H * 0.08f).toInt()
            val spanW = DEPTH_W - 2 * marginX
            val spanH = DEPTH_H - 2 * marginY

            for (gy in 0 until gridRows) {
                val vd = marginY + (gy * spanH) / max(1, gridRows - 1)
                val vSensor = vd / sy
                val vSeg = ((vd.toFloat() / DEPTH_H) * ADE_SIZE).toInt().coerceIn(0, ADE_SIZE - 1)

                for (gx in 0 until gridCols) {
                    val ud = marginX + (gx * spanW) / max(1, gridCols - 1)
                    if (segMask != null) {
                        val uSeg = ((ud.toFloat() / DEPTH_W) * ADE_SIZE).toInt().coerceIn(0, ADE_SIZE - 1)
                        val cls = segMask[vSeg * ADE_SIZE + uSeg].toInt()
                        if (AggregateMaterialClassifier.isExcludedObstacleClass(cls)) continue
                    }

                    val rel = depthMap[vd * DEPTH_W + ud]
                    val invZ = fit.scaleA * rel + fit.shiftB
                    if (!invZ.isFinite() || invZ <= 0.08f) continue
                    val zMetric = 1f / invZ
                    if (zMetric !in 0.45f..9.5f) continue

                    val uSensor = ud / sx
                    camPt[0] = (uSensor - kf.cx) * zMetric / kf.fx
                    camPt[1] = -(vSensor - kf.cy) * zMetric / kf.fy
                    camPt[2] = -zMetric
                    camPt[3] = 1f

                    Matrix.multiplyMV(outWorldPt, 0, kf.cameraToWorldMatrix16, 0, camPt, 0)
                    if (abs(outWorldPt[0]) < 200f && abs(outWorldPt[1]) < 200f && abs(outWorldPt[2]) < 200f) {
                        // Inverse-square distance weight, slightly lower than native S25 Raw Depth
                        val weight = (0.70f / max(0.5f, zMetric * zMetric)).coerceIn(0.02f, 2.0f)
                        worldPoints.add(outWorldPt[0])
                        worldPoints.add(outWorldPt[1])
                        worldPoints.add(outWorldPt[2])
                        worldPoints.add(weight)
                    }
                }
            }
        }
        onProgress(1f)
        return worldPoints.toFloatArray()
    }

    fun close() = synchronized(lock) {
        runCatching { adeInterpreter?.close() }
        runCatching { depthInterpreter?.close() }
        adeInterpreter = null
        depthInterpreter = null
    }

    companion object {
        private const val ADE_MODEL_ASSET = "models/deeplab_ade20k_xs_int8.tflite"
        private const val DEPTH_MODEL_ASSET = "models/depth_anything_v2_small_wi8_afp32.tflite"
        private const val ADE_SIZE = 512
        private const val DEPTH_W = 686
        private const val DEPTH_H = 518
    }
}
