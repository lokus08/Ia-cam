package com.acopioscan.app.ar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix as AndroidMatrix
import android.media.Image
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.Surface
import android.view.WindowManager
import com.acopioscan.app.ai.ArCapturedKeyframe
import com.acopioscan.app.ai.ArPreScanGeometryMetrics
import com.acopioscan.app.data.Vec3F
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class ArHudTelemetry(
    val trackingOk: Boolean = false,
    val trackingHint: String = "Mové el teléfono despacio apuntando al suelo...",
    val hasCenterHit: Boolean = false,
    val centerHitDistanceM: Float = 0f,
    val perimeterCount: Int = 0,
    val perimeterLengthM: Float = 0f,
    val closingDistToStartM: Float = 0f,
    val crestCount: Int = 0,
    val surfacePointCount: Int = 0,
    val keyframeCount: Int = 0,
    val rawDepthActive: Boolean = false,
    val detectedVerticalWalls: Int = 0,
    val detectedHorizontalPlanes: Int = 0,
    val isLoopClosed: Boolean = false,
    val errorMessage: String? = null,
)

data class ArPreScanSnapshot(
    val uprightBitmap: Bitmap,
    val arMetrics: ArPreScanGeometryMetrics,
)

data class ArCaptureBundle(
    val perimeterXyz: FloatArray,
    val surfaceXyzw: FloatArray,
    val keyframes: List<ArCapturedKeyframe>,
    val loopClosed: Boolean,
    val referencePhotoPath: String?,
)

/**
 * Adaptive OpenGL ES + ARCore 6DoF Stockpile Renderer:
 * - Samsung Galaxy S25 Ultra: enables Config.DepthMode.RAW_DEPTH_ONLY (0.4..4.0 m, conf >= 180)
 *   + sparse feature points + automatic Depth-Anything-V2 keyframes beyond 4 m.
 * - Samsung Galaxy A31: runs ARCore 6DoF Tracking + sparse feature points + automatic multi-view
 *   keyframes every 0.85 m walked so Depth-Anything-V2-Small generates a dense 3D stockpile cloud.
 */
class ArCoreStockpileRenderer(
    private val context: Context,
    private val onTelemetry: (ArHudTelemetry) -> Unit,
) : GLSurfaceView.Renderer {

    private val dataLock = Any()

    private var session: Session? = null
    private var rawDepthEnabled = false
    private var viewportW = 1
    private var viewportH = 1
    private var viewportChanged = false

    // OpenGL handles
    private var cameraTextureId = 0
    private var bgProgram = 0
    private var overlayProgram = 0

    private val quadCoords: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }
    private val texCoordsBuffer: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val camToWorld = FloatArray(16)

    // Captured stockpile geometry (guarded by dataLock)
    private val perimeterPoints = mutableListOf<Vec3F>()
    private val crestPoints = mutableListOf<Vec3F>()
    private val surfacePointsXyzw = ArrayList<Float>(16_000)
    private val capturedKeyframes = mutableListOf<ArCapturedKeyframe>()
    private var isLoopClosed = false
    private var lastCenterHit: Vec3F? = null
    private var lastCenterHitDistM = 0f
    private var lastKeyframePos: Vec3F? = null
    private var lastSurfaceHarvestMs = 0L
    private var lastTelemetryMs = 0L
    private var referencePhotoPath: String? = null

    // Pending one-shot callbacks requested by UI thread
    @Volatile
    private var pendingPreScanCallback: ((ArPreScanSnapshot?) -> Unit)? = null

    @Volatile
    private var pendingPhotoRequested = false

    @Volatile
    var autoCaptureActive: Boolean = false

    fun resumeSession(): String? {
        if (session == null) {
            val created = runCatching { Session(context) }
            if (created.isFailure) {
                val msg = created.exceptionOrNull()?.localizedMessage ?: "ARCore no disponible en este equipo"
                onTelemetry(ArHudTelemetry(errorMessage = msg, trackingHint = msg))
                return msg
            }
            val s = created.getOrThrow()
            val cfg = Config(s).apply {
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                focusMode = Config.FocusMode.AUTO
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                rawDepthEnabled = s.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY)
                depthMode = if (rawDepthEnabled) {
                    Config.DepthMode.RAW_DEPTH_ONLY
                } else {
                    Config.DepthMode.DISABLED
                }
            }
            s.configure(cfg)
            session = s
        }
        return runCatching {
            session?.resume()
            null
        }.getOrElse { ex ->
            val msg = ex.localizedMessage ?: "No se pudo reanudar la sesión AR"
            onTelemetry(ArHudTelemetry(errorMessage = msg, trackingHint = msg))
            msg
        }
    }

    fun pauseSession() {
        runCatching { session?.pause() }
    }

    fun closeSession() {
        runCatching { session?.close() }
        session = null
        clearScan()
    }

    fun clearScan() = synchronized(dataLock) {
        perimeterPoints.clear()
        crestPoints.clear()
        surfacePointsXyzw.clear()
        capturedKeyframes.forEach { it.bitmap.recycle() }
        capturedKeyframes.clear()
        isLoopClosed = false
        lastKeyframePos = null
        referencePhotoPath = null
    }

    fun addPerimeterPointAtCenter(): Boolean = synchronized(dataLock) {
        val hit = lastCenterHit ?: return false
        if (isLoopClosed) return false
        if (perimeterPoints.size >= 3) {
            val distStart = dist3(hit, perimeterPoints.first())
            if (distStart <= 0.55f) {
                // Closing shot back on vertex 0 for Bowditch loop closure
                perimeterPoints.add(hit)
                isLoopClosed = true
                pendingPhotoRequested = true
                return true
            }
        }
        if (perimeterPoints.isNotEmpty() && dist3(hit, perimeterPoints.last()) < 0.12f) {
            return false
        }
        perimeterPoints.add(hit)
        if (perimeterPoints.size == 1) {
            pendingPhotoRequested = true
        }
        true
    }

    fun closeLoopNow(): Boolean = synchronized(dataLock) {
        if (perimeterPoints.size < 3 || isLoopClosed) return false
        val closing = lastCenterHit?.takeIf { dist3(it, perimeterPoints.first()) < 1.5f }
            ?: perimeterPoints.first()
        perimeterPoints.add(closing)
        isLoopClosed = true
        true
    }

    fun undoLastPerimeterPoint() = synchronized(dataLock) {
        if (perimeterPoints.isNotEmpty()) {
            perimeterPoints.removeAt(perimeterPoints.lastIndex)
            isLoopClosed = false
        }
    }

    fun addCrestPointAtCenter(): Boolean = synchronized(dataLock) {
        val hit = lastCenterHit ?: return false
        crestPoints.add(hit)
        // Manual crest taps carry strong weight (2.5) in the TIN Delaunay solver
        surfacePointsXyzw.add(hit.x)
        surfacePointsXyzw.add(hit.y)
        surfacePointsXyzw.add(hit.z)
        surfacePointsXyzw.add(2.5f)
        true
    }

    fun requestPreScanSnapshot(callback: (ArPreScanSnapshot?) -> Unit) {
        pendingPreScanCallback = callback
    }

    fun harvestCaptureBundle(): ArCaptureBundle = synchronized(dataLock) {
        val perim = FloatArray(perimeterPoints.size * 3)
        perimeterPoints.forEachIndexed { idx, p ->
            perim[idx * 3] = p.x
            perim[idx * 3 + 1] = p.y
            perim[idx * 3 + 2] = p.z
        }
        // Snapshot keyframes list (keep bitmaps alive until solver finishes)
        val kfs = capturedKeyframes.toList()
        return ArCaptureBundle(
            perimeterXyz = perim,
            surfaceXyzw = surfacePointsXyzw.toFloatArray(),
            keyframes = kfs,
            loopClosed = isLoopClosed,
            referencePhotoPath = referencePhotoPath,
        )
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.04f, 0.06f, 0.09f, 1.0f)
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        cameraTextureId = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)

        bgProgram = createProgram(BG_VERTEX_SHADER, BG_FRAGMENT_SHADER)
        overlayProgram = createProgram(OVERLAY_VERTEX_SHADER, OVERLAY_FRAGMENT_SHADER)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewportW = width.coerceAtLeast(1)
        viewportH = height.coerceAtLeast(1)
        viewportChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return

        if (viewportChanged) {
            val rot = getDisplayRotation()
            s.setDisplayGeometry(rot, viewportW, viewportH)
            viewportChanged = false
        }

        val frame = runCatching {
            s.setCameraTextureName(cameraTextureId)
            s.update()
        }.getOrNull() ?: return

        drawCameraBackground(frame)

        val camera = frame.camera
        val trackingOk = camera.trackingState == TrackingState.TRACKING
        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projMatrix, 0, 0.1f, 80.0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)
        camera.pose.toMatrix(camToWorld, 0)

        val planes = s.getAllTrackables(Plane::class.java)
        var horizPlanes = 0
        var vertPlanes = 0
        val vertNormals = mutableListOf<FloatArray>()
        for (pl in planes) {
            if (pl.trackingState != TrackingState.TRACKING || pl.subsumedBy != null) continue
            if (pl.type == Plane.Type.VERTICAL) {
                vertPlanes++
                vertNormals.add(pl.centerPose.yAxis)
            } else {
                horizPlanes++
            }
        }

        if (trackingOk) {
            updateCenterHit(frame, camera.pose.tx(), camera.pose.ty(), camera.pose.tz())
            val now = System.currentTimeMillis()
            if (autoCaptureActive && now - lastSurfaceHarvestMs >= 260L) {
                lastSurfaceHarvestMs = now
                harvestSurfaceSamples(frame, camera)
            }
            if (pendingPhotoRequested) {
                pendingPhotoRequested = false
                captureReferencePhoto(frame)
            }
        }

        // One-shot 3-second pre-scan capture request
        val preScanCb = pendingPreScanCallback
        if (preScanCb != null) {
            pendingPreScanCallback = null
            handlePreScanCapture(frame, trackingOk, vertPlanes, vertNormals, preScanCb)
        }

        if (trackingOk) {
            draw3dOverlays()
        }

        val now = System.currentTimeMillis()
        if (now - lastTelemetryMs >= 110L) {
            lastTelemetryMs = now
            publishTelemetry(trackingOk, camera.trackingFailureReason, vertPlanes, horizPlanes)
        }
    }

    private fun updateCenterHit(frame: Frame, camX: Float, camY: Float, camZ: Float) {
        val cx = viewportW * 0.5f
        val cy = viewportH * 0.5f
        val hits = runCatching { frame.hitTest(cx, cy) }.getOrDefault(emptyList())

        var chosen: Vec3F? = null
        var chosenDist = 0f

        // Priority 1: Tracked horizontal/vertical Plane hit inside polygon
        for (h in hits) {
            val t = h.trackable
            if (t is Plane && t.isPoseInPolygon(h.hitPose)) {
                val p = h.hitPose
                chosen = Vec3F(p.tx(), p.ty(), p.tz())
                chosenDist = dist3(chosen, Vec3F(camX, camY, camZ))
                break
            }
        }
        // Priority 2: Depth point or oriented feature point hit
        if (chosen == null) {
            for (h in hits) {
                val t = h.trackable
                if (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL) {
                    val p = h.hitPose
                    chosen = Vec3F(p.tx(), p.ty(), p.tz())
                    chosenDist = dist3(chosen, Vec3F(camX, camY, camZ))
                    break
                }
            }
        }
        // Priority 3: Any hit test result within realistic field range (0.4..14 m)
        if (chosen == null && hits.isNotEmpty()) {
            val p = hits.first().hitPose
            val d = dist3(Vec3F(p.tx(), p.ty(), p.tz()), Vec3F(camX, camY, camZ))
            if (d in 0.4f..14.0f) {
                chosen = Vec3F(p.tx(), p.ty(), p.tz())
                chosenDist = d
            }
        }

        synchronized(dataLock) {
            lastCenterHit = chosen
            lastCenterHitDistM = chosenDist
        }
    }

    private fun harvestSurfaceSamples(frame: Frame, camera: com.google.ar.core.Camera) {
        val camPos = Vec3F(camera.pose.tx(), camera.pose.ty(), camera.pose.tz())
        val camWorldMat = FloatArray(16)
        camera.pose.toMatrix(camWorldMat, 0)

        // 1. Always harvest sparse ARCore feature points (works on BOTH Galaxy A31 & S25 Ultra)
        val sparseForKeyframe = ArrayList<Float>(300)
        runCatching {
            frame.acquirePointCloud().use { pc ->
                val buf = pc.points
                buf.rewind()
                synchronized(dataLock) {
                    var added = 0
                    while (buf.remaining() >= 4 && added < 180) {
                        val x = buf.get()
                        val y = buf.get()
                        val z = buf.get()
                        val conf = buf.get()
                        if (conf >= 0.35f) {
                            val d = dist3(Vec3F(x, y, z), camPos)
                            if (d in 0.45f..10.5f) {
                                sparseForKeyframe.add(x)
                                sparseForKeyframe.add(y)
                                sparseForKeyframe.add(z)
                                if (surfacePointsXyzw.size < MAX_SURFACE_FLOATS) {
                                    val w = (conf / max(0.5f, d * d)).coerceIn(0.05f, 1.5f)
                                    surfacePointsXyzw.add(x)
                                    surfacePointsXyzw.add(y)
                                    surfacePointsXyzw.add(z)
                                    surfacePointsXyzw.add(w)
                                    added++
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. S25 Ultra: Harvest high-confidence ARCore Raw Depth (0.40..4.00 m, conf >= 180/255)
        if (rawDepthEnabled) {
            harvestRawDepth(frame, camera, camWorldMat)
        }

        // 3. Auto-capture multi-view Keyframes every 0.85 m walked (powers Depth-Anything-V2 on A31 & >4 m S25)
        val shouldCaptureKf = synchronized(dataLock) {
            capturedKeyframes.size < MAX_KEYFRAMES &&
                sparseForKeyframe.size >= 18 &&
                (lastKeyframePos == null || dist3(camPos, lastKeyframePos!!) >= 0.85f)
        }
        if (shouldCaptureKf) {
            runCatching {
                frame.acquireCameraImage().use { img ->
                    val intrinsics = camera.imageIntrinsics
                    val dims = intrinsics.imageDimensions
                    val fl = intrinsics.focalLength
                    val pp = intrinsics.principalPoint
                    val bmp = yuv420ToRgbBitmap(img, targetMaxDim = 686)
                    val scaleX = bmp.width.toFloat() / dims[0].coerceAtLeast(1)
                    val scaleY = bmp.height.toFloat() / dims[1].coerceAtLeast(1)
                    val kf = ArCapturedKeyframe(
                        bitmap = bmp,
                        cameraToWorldMatrix16 = camWorldMat,
                        fx = fl[0] * scaleX,
                        fy = fl[1] * scaleY,
                        cx = pp[0] * scaleX,
                        cy = pp[1] * scaleY,
                        sensorWidth = bmp.width,
                        sensorHeight = bmp.height,
                        sparseWorldPointsXyz = sparseForKeyframe.toFloatArray(),
                    )
                    synchronized(dataLock) {
                        capturedKeyframes.add(kf)
                        lastKeyframePos = camPos
                    }
                }
            }
        }
    }

    private fun harvestRawDepth(frame: Frame, camera: com.google.ar.core.Camera, camWorldMat: FloatArray) {
        var depthImg: Image? = null
        var confImg: Image? = null
        try {
            depthImg = frame.acquireRawDepthImage16Bits()
            confImg = frame.acquireRawDepthConfidenceImage()

            val dW = depthImg.width
            val dH = depthImg.height
            val depthPlane = depthImg.planes[0]
            val confPlane = confImg.planes[0]
            val dBuf = depthPlane.buffer.order(ByteOrder.LITTLE_ENDIAN)
            val cBuf = confPlane.buffer
            val dRowStride = depthPlane.rowStride
            val cRowStride = confPlane.rowStride

            val intr = camera.imageIntrinsics
            val imgDims = intr.imageDimensions
            val sx = dW.toFloat() / imgDims[0].coerceAtLeast(1)
            val sy = dH.toFloat() / imgDims[1].coerceAtLeast(1)
            val fx = intr.focalLength[0] * sx
            val fy = intr.focalLength[1] * sy
            val cx = intr.principalPoint[0] * sx
            val cy = intr.principalPoint[1] * sy

            val stepX = max(1, dW / 24)
            val stepY = max(1, dH / 18)
            val localPt = FloatArray(4)
            val worldPt = FloatArray(4)

            synchronized(dataLock) {
                var y = stepY
                while (y < dH - stepY) {
                    var x = stepX
                    while (x < dW - stepX) {
                        if (surfacePointsXyzw.size >= MAX_SURFACE_FLOATS) return
                        val conf = cBuf.get(y * cRowStride + x).toInt() and 0xFF
                        if (conf >= 180) {
                            val depthMm = dBuf.getShort(y * dRowStride + x * 2).toInt() and 0xFFFF
                            if (depthMm in 400..4000) {
                                val zM = depthMm * 0.001f
                                localPt[0] = (x - cx) * zM / fx
                                localPt[1] = -(y - cy) * zM / fy
                                localPt[2] = -zM
                                localPt[3] = 1f
                                Matrix.multiplyMV(worldPt, 0, camWorldMat, 0, localPt, 0)
                                val w = ((conf / 255f) / max(0.35f, zM * zM)).coerceIn(0.1f, 3.0f)
                                surfacePointsXyzw.add(worldPt[0])
                                surfacePointsXyzw.add(worldPt[1])
                                surfacePointsXyzw.add(worldPt[2])
                                surfacePointsXyzw.add(w)
                            }
                        }
                        x += stepX
                    }
                    y += stepY
                }
            }
        } catch (_: Throwable) {
            // Raw Depth frame not yet ready on this tick; safe to skip
        } finally {
            runCatching { depthImg?.close() }
            runCatching { confImg?.close() }
        }
    }

    private fun handlePreScanCapture(
        frame: Frame,
        trackingOk: Boolean,
        vertPlanes: Int,
        vertNormals: List<FloatArray>,
        callback: (ArPreScanSnapshot?) -> Unit,
    ) {
        var ortho = false
        for (i in vertNormals.indices) {
            for (j in i + 1 until vertNormals.size) {
                val n1 = vertNormals[i]
                val n2 = vertNormals[j]
                val dot = abs(n1[0] * n2[0] + n1[1] * n2[1] + n1[2] * n2[2])
                if (dot < 0.30f) ortho = true
            }
        }

        // Estimate sparse 3D bounding box + mean distance for Auto-Classifier
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var distSum = 0f
        var cnt = 0
        val camPos = Vec3F(frame.camera.pose.tx(), frame.camera.pose.ty(), frame.camera.pose.tz())
        runCatching {
            frame.acquirePointCloud().use { pc ->
                val b = pc.points
                b.rewind()
                while (b.remaining() >= 4) {
                    val x = b.get()
                    val y = b.get()
                    val z = b.get()
                    val c = b.get()
                    if (c >= 0.3f) {
                        val d = dist3(Vec3F(x, y, z), camPos)
                        if (d in 0.5f..18f) {
                            minX = min(minX, x); maxX = max(maxX, x)
                            minY = min(minY, y); maxY = max(maxY, y)
                            minZ = min(minZ, z); maxZ = max(maxZ, z)
                            distSum += d
                            cnt++
                        }
                    }
                }
            }
        }
        val estW = if (cnt >= 10) (maxX - minX).coerceIn(0.8f, 40f) else 3.5f
        val estL = if (cnt >= 10) (maxZ - minZ).coerceIn(0.8f, 40f) else 3.5f
        val estH = if (cnt >= 10) (maxY - minY).coerceIn(0.4f, 15f) else 1.8f
        val meanD = if (cnt >= 5) distSum / cnt else 3.2f

        val uprightBmp = runCatching {
            frame.acquireCameraImage().use { img ->
                val landscape = yuv420ToRgbBitmap(img, targetMaxDim = 512)
                rotateBitmapUpright(landscape)
            }
        }.getOrNull()

        if (uprightBmp == null) {
            callback(null)
            return
        }

        val metrics = ArPreScanGeometryMetrics(
            arVerticalPlanes = vertPlanes,
            arOrthogonalWalls = ortho,
            arTrackingStable = trackingOk,
            estimatedWidthM = estW,
            estimatedLengthM = estL,
            estimatedHeightM = estH,
            meanDistanceM = meanD,
            concavityRatio = 0.08f,
        )
        callback(ArPreScanSnapshot(uprightBmp, metrics))
    }

    private fun captureReferencePhoto(frame: Frame) {
        runCatching {
            frame.acquireCameraImage().use { img ->
                val landscape = yuv420ToRgbBitmap(img, targetMaxDim = 720)
                val upright = rotateBitmapUpright(landscape)
                val dir = File(context.filesDir, "photos").apply { mkdirs() }
                val f = File(dir, "acopio_${System.currentTimeMillis()}.jpg")
                FileOutputStream(f).use { upright.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                upright.recycle()
                synchronized(dataLock) { referencePhotoPath = f.absolutePath }
            }
        }
    }

    private fun publishTelemetry(
        trackingOk: Boolean,
        reason: TrackingFailureReason,
        vertPlanes: Int,
        horizPlanes: Int,
    ) {
        val hint = if (trackingOk) {
            when {
                perimeterPoints.isEmpty() -> "Apuntá al borde del acopio y tocá '+' (o Vol+) para marcar vértices"
                !isLoopClosed && perimeterPoints.size < 3 -> "Seguí rodeando el borde (${perimeterPoints.size}/3+ puntos)"
                !isLoopClosed -> "Volvé al primer punto (verde) o tocá 'Cerrar Lazo' para corrección Bowditch"
                else -> "Lazo cerrado · Tocá 'Calcular 3D' o marcá cimas adicionales"
            }
        } else {
            when (reason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Poca luz: iluminá o cambiá a modo Geométrico"
                TrackingFailureReason.EXCESSIVE_MOTION -> "Mové el teléfono más despacio"
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Poca textura visual: apuntá hacia los bordes del árido"
                else -> "Calibrando tracking 6DoF... mové lateralmente 30 cm"
            }
        }

        val snapshot = synchronized(dataLock) {
            var perimLen = 0f
            for (i in 1 until perimeterPoints.size) {
                perimLen += dist3(perimeterPoints[i - 1], perimeterPoints[i])
            }
            val closeDist = if (perimeterPoints.isNotEmpty() && lastCenterHit != null) {
                dist3(perimeterPoints.first(), lastCenterHit!!)
            } else {
                0f
            }
            ArHudTelemetry(
                trackingOk = trackingOk,
                trackingHint = hint,
                hasCenterHit = lastCenterHit != null,
                centerHitDistanceM = lastCenterHitDistM,
                perimeterCount = perimeterPoints.size,
                perimeterLengthM = perimLen,
                closingDistToStartM = closeDist,
                crestCount = crestPoints.size,
                surfacePointCount = surfacePointsXyzw.size / 4,
                keyframeCount = capturedKeyframes.size,
                rawDepthActive = rawDepthEnabled,
                detectedVerticalWalls = vertPlanes,
                detectedHorizontalPlanes = horizPlanes,
                isLoopClosed = isLoopClosed,
                errorMessage = null,
            )
        }
        onTelemetry(snapshot)
    }

    private fun drawCameraBackground(frame: Frame) {
        frame.transformCoordinates2d(
            Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
            quadCoords,
            Coordinates2d.TEXTURE_NORMALIZED,
            texCoordsBuffer
        )
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(bgProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)

        val posLoc = GLES20.glGetAttribLocation(bgProgram, "a_Position")
        val texLoc = GLES20.glGetAttribLocation(bgProgram, "a_TexCoord")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glEnableVertexAttribArray(texLoc)
        quadCoords.position(0)
        texCoordsBuffer.position(0)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quadCoords)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordsBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun draw3dOverlays() {
        val perimCopy: List<Vec3F>
        val crestCopy: List<Vec3F>
        val hitCopy: Vec3F?
        val closedCopy: Boolean
        synchronized(dataLock) {
            perimCopy = perimeterPoints.toList()
            crestCopy = crestPoints.toList()
            hitCopy = lastCenterHit
            closedCopy = isLoopClosed
        }

        GLES20.glUseProgram(overlayProgram)
        val mvpLoc = GLES20.glGetUniformLocation(overlayProgram, "u_Mvp")
        val colLoc = GLES20.glGetUniformLocation(overlayProgram, "u_Color")
        val szLoc = GLES20.glGetUniformLocation(overlayProgram, "u_PointSize")
        val posLoc = GLES20.glGetAttribLocation(overlayProgram, "a_Position")
        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, vpMatrix, 0)
        GLES20.glEnableVertexAttribArray(posLoc)

        // Draw perimeter polyline (Solar Amber)
        if (perimCopy.size >= 2) {
            val arr = FloatArray(perimCopy.size * 3)
            perimCopy.forEachIndexed { i, p ->
                arr[i * 3] = p.x; arr[i * 3 + 1] = p.y; arr[i * 3 + 2] = p.z
            }
            val fb = toFloatBuffer(arr)
            GLES20.glLineWidth(8f)
            GLES20.glUniform4f(colLoc, 1.0f, 0.72f, 0.0f, 1.0f)
            GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, fb)
            GLES20.glDrawArrays(if (closedCopy) GLES20.GL_LINE_LOOP else GLES20.GL_LINE_STRIP, 0, perimCopy.size)
        }

        // Draw perimeter vertices (Start vertex bright Emerald, others Amber)
        if (perimCopy.isNotEmpty()) {
            val startBuf = toFloatBuffer(floatArrayOf(perimCopy[0].x, perimCopy[0].y, perimCopy[0].z))
            GLES20.glUniform1f(szLoc, 28f)
            GLES20.glUniform4f(colLoc, 0.0f, 0.90f, 0.46f, 1.0f)
            GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, startBuf)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1)

            if (perimCopy.size > 1) {
                val rest = FloatArray((perimCopy.size - 1) * 3)
                for (i in 1 until perimCopy.size) {
                    rest[(i - 1) * 3] = perimCopy[i].x
                    rest[(i - 1) * 3 + 1] = perimCopy[i].y
                    rest[(i - 1) * 3 + 2] = perimCopy[i].z
                }
                val restBuf = toFloatBuffer(rest)
                GLES20.glUniform1f(szLoc, 20f)
                GLES20.glUniform4f(colLoc, 1.0f, 0.78f, 0.1f, 1.0f)
                GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, restBuf)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, perimCopy.size - 1)
            }
        }

        // Draw crest markers (Cyan)
        if (crestCopy.isNotEmpty()) {
            val arr = FloatArray(crestCopy.size * 3)
            crestCopy.forEachIndexed { i, p ->
                arr[i * 3] = p.x; arr[i * 3 + 1] = p.y; arr[i * 3 + 2] = p.z
            }
            val fb = toFloatBuffer(arr)
            GLES20.glUniform1f(szLoc, 24f)
            GLES20.glUniform4f(colLoc, 0.0f, 0.90f, 1.0f, 1.0f)
            GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, fb)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, crestCopy.size)
        }

        // Draw live target reticle point on surface
        if (hitCopy != null) {
            val fb = toFloatBuffer(floatArrayOf(hitCopy.x, hitCopy.y, hitCopy.z))
            GLES20.glUniform1f(szLoc, 22f)
            GLES20.glUniform4f(colLoc, 0.15f, 1.0f, 0.55f, 0.95f)
            GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, fb)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1)
        }

        GLES20.glDisableVertexAttribArray(posLoc)
    }

    @Suppress("DEPRECATION")
    private fun getDisplayRotation(): Int {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        return runCatching { wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0 }.getOrDefault(Surface.ROTATION_0)
    }

    private fun rotateBitmapUpright(src: Bitmap): Bitmap {
        val deg = when (getDisplayRotation()) {
            Surface.ROTATION_0 -> 90f
            Surface.ROTATION_90 -> 0f
            Surface.ROTATION_180 -> 270f
            Surface.ROTATION_270 -> 180f
            else -> 90f
        }
        if (deg == 0f) return src
        val m = AndroidMatrix().apply { postRotate(deg) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (rotated !== src) src.recycle()
        return rotated
    }

    companion object {
        private const val MAX_SURFACE_FLOATS = 18_000 * 4
        private const val MAX_KEYFRAMES = 12

        private fun dist3(a: Vec3F, b: Vec3F): Float {
            val dx = a.x - b.x
            val dy = a.y - b.y
            val dz = a.z - b.z
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        private fun toFloatBuffer(arr: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(arr)
                position(0)
            }

        /**
         * Stride-safe YUV_420_888 to RGB Bitmap conversion (safe on Galaxy A31 MediaTek & S25 Ultra Snapdragon).
         */
        fun yuv420ToRgbBitmap(image: Image, targetMaxDim: Int = 686): Bitmap {
            val w = image.width
            val h = image.height
            val step = max(1, max(w, h) / targetMaxDim)
            val outW = max(1, w / step)
            val outH = max(1, h / step)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yBuf = yPlane.buffer
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer
            val yRowStride = yPlane.rowStride
            val yPixStride = yPlane.pixelStride
            val uRowStride = uPlane.rowStride
            val uPixStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixStride = vPlane.pixelStride

            val argb = IntArray(outW * outH)
            for (oy in 0 until outH) {
                val iy = oy * step
                val uvY = iy shr 1
                val yRowOff = iy * yRowStride
                val uRowOff = uvY * uRowStride
                val vRowOff = uvY * vRowStride
                val outRow = oy * outW
                for (ox in 0 until outW) {
                    val ix = ox * step
                    val uvX = ix shr 1
                    val yVal = (yBuf.get(yRowOff + ix * yPixStride).toInt() and 0xFF)
                    val uVal = (uBuf.get(uRowOff + uvX * uPixStride).toInt() and 0xFF) - 128
                    val vVal = (vBuf.get(vRowOff + uvX * vPixStride).toInt() and 0xFF) - 128

                    val r = (yVal + (1.370705f * vVal).toInt()).coerceIn(0, 255)
                    val g = (yVal - (0.337633f * uVal).toInt() - (0.698001f * vVal).toInt()).coerceIn(0, 255)
                    val b = (yVal + (1.732446f * uVal).toInt()).coerceIn(0, 255)
                    argb[outRow + ox] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            return Bitmap.createBitmap(argb, outW, outH, Bitmap.Config.ARGB_8888)
        }

        private fun createProgram(vSrc: String, fSrc: String): Int {
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vSrc)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fSrc)
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
            return prog
        }

        private fun compileShader(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            return sh
        }

        private const val BG_VERTEX_SHADER = """
            attribute vec4 a_Position;
            attribute vec2 a_TexCoord;
            varying vec2 v_TexCoord;
            void main() {
                gl_Position = a_Position;
                v_TexCoord = a_TexCoord;
            }
        """

        private const val BG_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 v_TexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, v_TexCoord);
            }
        """

        private const val OVERLAY_VERTEX_SHADER = """
            uniform mat4 u_Mvp;
            uniform float u_PointSize;
            attribute vec3 a_Position;
            void main() {
                gl_Position = u_Mvp * vec4(a_Position, 1.0);
                gl_PointSize = u_PointSize;
            }
        """

        private const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 u_Color;
            void main() {
                gl_FragColor = u_Color;
            }
        """
    }
}
