package com.acopioscan.app.ui.screens

import android.content.Context
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.acopioscan.app.ai.LiteRtVisionEngine
import com.acopioscan.app.ar.ArCoreStockpileRenderer
import com.acopioscan.app.ar.ArHudTelemetry
import com.acopioscan.app.ar.InclinometerSensor
import com.acopioscan.app.bridge.NativeGeometryBridge
import com.acopioscan.app.data.AggregateMaterial
import com.acopioscan.app.data.DeviceHardwareProfile
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.SavedBunkerBox
import com.acopioscan.app.data.SceneDiagnosisUi
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.ui.theme.AcopioColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SmartScannerScreen(
    hardwareProfile: DeviceHardwareProfile,
    visionEngine: LiteRtVisionEngine,
    materials: List<AggregateMaterial>,
    savedBoxes: List<SavedBunkerBox>,
    deviceScaleCalibration: Float,
    solarDaylightMode: Boolean,
    onToggleSolarMode: () -> Unit,
    volumeKeyTriggerTick: Int,
    onRouteToBunkerTab: (boxId: Long?) -> Unit,
    onRouteToGeometricTab: () -> Unit,
    onScanSolved: (PendingReviewMeasurement) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    if (!hardwareProfile.arCoreAvailable) {
        ArUnavailableFallbackView(
            hardwareProfile = hardwareProfile,
            onOpenBunkers = { onRouteToBunkerTab(null) },
            onOpenGeometric = onRouteToGeometricTab,
        )
        return
    }

    var telemetry by remember { mutableStateOf(ArHudTelemetry()) }
    var diagnosis by remember { mutableStateOf<SceneDiagnosisUi?>(null) }
    var activeStockpileType by remember { mutableStateOf(StockpileTypeUi.FREE_IRREGULAR) }
    var activeTool by remember { mutableStateOf(RecommendedToolUi.SMART_TIN_3D) }
    var suggestedMaterial by remember { mutableStateOf("Arena gruesa / húmeda") }
    var analyzingScene by remember { mutableStateOf(false) }
    var solvingProgress by remember { mutableStateOf<Pair<Float, String>?>(null) }
    var errorBanner by remember { mutableStateOf<String?>(null) }

    // Optional manual optical-inclinometer peak height for large >4.5 m stockpiles
    var showInclinometerBar by remember { mutableStateOf(false) }
    var manualPeakHeightM by remember { mutableFloatStateOf(0f) }
    var inclPitchDeg by remember { mutableFloatStateOf(0f) }
    var inclBaseDeg by remember { mutableStateOf<Float?>(null) }
    var inclDistText by remember { mutableStateOf("10.0") }

    val renderer = remember {
        ArCoreStockpileRenderer(context) { hud ->
            telemetry = hud
        }
    }
    var glSurfaceView by remember { mutableStateOf<GLSurfaceView?>(null) }

    // Start/stop inclinometer only when large-pile inclinometer sheet is expanded
    DisposableEffect(showInclinometerBar) {
        val sensor = if (showInclinometerBar) {
            InclinometerSensor(context).also { it.start { deg -> inclPitchDeg = deg } }
        } else {
            null
        }
        onDispose { sensor?.stop() }
    }

    // Lifecycle sync for ARCore + GLSurfaceView
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val err = renderer.resumeSession()
                    if (err != null) errorBanner = err
                    glSurfaceView?.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    glSurfaceView?.onPause()
                    renderer.pauseSession()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glSurfaceView?.onPause()
            renderer.closeSession()
        }
    }

    // Enable automatic background depth/keyframe harvesting once first perimeter point is placed
    LaunchedEffect(telemetry.perimeterCount) {
        renderer.autoCaptureActive = telemetry.perimeterCount >= 1
    }

    // Glove-friendly physical Volume +/- trigger captures perimeter vertex!
    LaunchedEffect(volumeKeyTriggerTick) {
        if (volumeKeyTriggerTick > 0 && solvingProgress == null) {
            if (renderer.addPerimeterPointAtCenter()) {
                vibrateShort(context)
            }
        }
    }

    fun triggerAutoDetect() {
        if (analyzingScene) return
        analyzingScene = true
        errorBanner = null
        renderer.requestPreScanSnapshot { snap ->
            if (snap == null) {
                analyzingScene = false
                errorBanner = "Aún no hay imagen lista de cámara AR; mové el teléfono 1 segundo y reintentá."
                return@requestPreScanSnapshot
            }
            scope.launch(Dispatchers.Default) {
                val diag = visionEngine.analyzePreScanFrame(snap.uprightBitmap, snap.arMetrics, savedBoxes)
                snap.uprightBitmap.recycle()
                withContext(Dispatchers.Main) {
                    diagnosis = diag
                    activeStockpileType = diag.stockpileType
                    activeTool = diag.recommendedTool
                    suggestedMaterial = diag.suggestedMaterialName
                    analyzingScene = false
                    vibrateShort(context)
                }
            }
        }
    }

    fun solveAndOpenReview() {
        if (solvingProgress != null) return
        val bundle = renderer.harvestCaptureBundle()
        if (bundle.perimeterXyz.size < 9) {
            errorBanner = "Marcá al menos 3 vértices del perímetro del acopio antes de calcular."
            return
        }
        errorBanner = null
        solvingProgress = 0.05f to "Preparando nubes 3D..."
        scope.launch(Dispatchers.Default) {
            // 1. Run Depth-Anything-V2-Small RANSAC metric reconstruction on captured multi-view keyframes
            val depthV2Points = if (bundle.keyframes.isNotEmpty() && visionEngine.isDepthV2Available) {
                visionEngine.reconstructMetricCloudFromKeyframes(bundle.keyframes) { frac ->
                    solvingProgress = (0.10f + frac * 0.65f) to
                        "IA Depth-Anything-V2 (${bundle.keyframes.size} vistas): ${(frac * 100).toInt()}%"
                }
            } else {
                FloatArray(0)
            }

            // 2. Merge native ARCore (S25 Raw Depth + Sparse + Manual Crests) with Depth-Anything-V2 points
            solvingProgress = 0.80f to "Triangulando TIN Delaunay C++20 + Cierre Bowditch..."
            val mergedSurface = FloatArray(bundle.surfaceXyzw.size + depthV2Points.size)
            bundle.surfaceXyzw.copyInto(mergedSurface, 0)
            depthV2Points.copyInto(mergedSurface, bundle.surfaceXyzw.size)

            val mat = materials.firstOrNull { it.name.equals(suggestedMaterial, ignoreCase = true) }
                ?: materials.firstOrNull()
            val reposeDeg = mat?.reposeAngleDeg ?: 36f

            val solve = NativeGeometryBridge.solveFreeStockpileTin(
                perimeterXyz = bundle.perimeterXyz,
                surfaceXyzw = mergedSurface,
                lastIsClosingShot = bundle.loopClosed,
                metricScaleFactor = deviceScaleCalibration,
                reposeAngleDeg = reposeDeg,
                manualPeakHeightM = manualPeakHeightM,
            )

            withContext(Dispatchers.Main) {
                solvingProgress = null
                if (!solve.valid || solve.baseAreaM2 < 0.05f) {
                    errorBanner = "No se pudo cerrar el polígono 3D. Verificá que los vértices rodeen el acopio sin cruzarse."
                } else {
                    vibrateShort(context)
                    onScanSolved(
                        PendingReviewMeasurement(
                            solve = solve,
                            stockpileType = activeStockpileType,
                            toolUsed = activeTool,
                            defaultTitle = "${activeStockpileType.shortLabel} ${suggestedMaterial.substringBefore(" ")}",
                            defaultSite = "Obra / Playón",
                            suggestedMaterialName = suggestedMaterial,
                            bunkerBoxId = null,
                            photoPath = bundle.referencePhotoPath,
                            deviceSummary = hardwareProfile.tierLabel,
                        )
                    )
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Live OpenGL ES + ARCore camera & 3D overlay surface
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    preserveEGLContextOnPause = true
                    setEGLContextClientVersion(2)
                    setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                    setRenderer(renderer)
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    glSurfaceView = this
                    renderer.resumeSession()
                }
            },
        )

        // Center targeting crosshair reticle
        Box(
            modifier = Modifier.align(Alignment.Center),
            contentAlignment = Alignment.Center,
        ) {
            val lockedColor = if (telemetry.hasCenterHit) AcopioColors.SignalEmerald else AcopioColors.SolarAmber
            Canvas(modifier = Modifier.size(64.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = lockedColor, radius = 22.dp.toPx(), center = c, style = Stroke(width = 3f))
                drawLine(lockedColor, Offset(c.x - 10f, c.y), Offset(c.x + 10f, c.y), strokeWidth = 2.5f)
                drawLine(lockedColor, Offset(c.x, c.y - 10f), Offset(c.x, c.y + 10f), strokeWidth = 2.5f)
            }
            if (telemetry.hasCenterHit) {
                Text(
                    text = "${"%.2f".format(telemetry.centerHitDistanceM)} m",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 80.dp)
                        .background(Color(0xBB0A0F18), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        // Top HUD bar: Hardware profile + live counters + Solar contrast toggle
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC0A0F18), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    if (telemetry.trackingOk) AcopioColors.SignalEmerald
                                    else AcopioColors.SolarAmber
                                )
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (telemetry.rawDepthActive) "S25 Raw Depth + DepthV2" else "A31 6DoF + DepthV2 IA",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = "Vértices: ${telemetry.perimeterCount} · Perím: ${"%.1f".format(telemetry.perimeterLengthM)} m · Pts 3D: ${telemetry.surfacePointCount} · Vistas: ${telemetry.keyframeCount}",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                    )
                }
                IconButton(onClick = onToggleSolarMode) {
                    Icon(
                        imageVector = Icons.Default.WbSunny,
                        contentDescription = "Modo Sol Directo",
                        tint = if (solarDaylightMode) AcopioColors.SolarAmber else Color.White,
                    )
                }
            }

            // Guidance banner
            Text(
                text = errorBanner ?: telemetry.trackingHint,
                color = if (errorBanner != null) Color(0xFFFFD6D6) else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (errorBanner != null) Color(0xDD991B1B) else Color(0xBB0F172A),
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )

            // Diagnosis Card after 3-second AI Pre-Scan
            diagnosis?.let { diag ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE111B2E)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AcopioColors.SolarAmber, RoundedCornerShape(14.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "IA: ${diag.stockpileType.displayName} (${(diag.confidence * 100).toInt()}%)",
                                color = AcopioColors.SolarAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                            Text(
                                diag.suggestedMaterialName,
                                color = AcopioColors.TechCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(diag.summaryReason, color = Color(0xFFE2E8F0), fontSize = 11.5.sp)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    when (diag.recommendedTool) {
                                        RecommendedToolUi.BUNKER_CELL_SCAN -> onRouteToBunkerTab(diag.matchedBoxId)
                                        RecommendedToolUi.GEOMETRIC_QUICK -> onRouteToGeometricTab()
                                        RecommendedToolUi.LARGE_PILE_HYBRID -> {
                                            showInclinometerBar = true
                                            diagnosis = null
                                        }
                                        RecommendedToolUi.SMART_TIN_3D -> diagnosis = null
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
                            ) {
                                Text("Usar: ${diag.recommendedTool.title.substringBefore(" (")}", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { diagnosis = null },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Cerrar", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Optional Hybrid Inclinometer Height Panel for tall >4.5 m stockpiles
            if (showInclinometerBar) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE131C2B)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Altura Cima (Inclinómetro): ${"%.1f".format(inclPitchDeg)}°",
                                color = AcopioColors.TechCyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                            )
                            Text(
                                if (manualPeakHeightM > 0f) "H fija: ${"%.2f".format(manualPeakHeightM)} m" else "Sin fijar",
                                color = AcopioColors.SolarAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = inclDistText,
                                onValueChange = { inclDistText = it },
                                label = { Text("Dist (m)", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.width(84.dp),
                            )
                            OutlinedButton(
                                onClick = { inclBaseDeg = inclPitchDeg },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    inclBaseDeg?.let { "Base ${"%.0f".format(it)}°" } ?: "1. Base",
                                    fontSize = 11.sp,
                                    color = Color.White,
                                )
                            }
                            Button(
                                onClick = {
                                    val d = inclDistText.replace(',', '.').toFloatOrNull() ?: 10f
                                    val b = inclBaseDeg ?: -8f
                                    manualPeakHeightM = NativeGeometryBridge.computeInclinometerHeight(d, b, inclPitchDeg)
                                    vibrateShort(context)
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("2. Cima", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Bottom glove-friendly capture controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xDD0A0F18))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Secondary quick-tools row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (telemetry.perimeterCount == 0) {
                    Button(
                        onClick = { triggerAutoDetect() },
                        enabled = !analyzingScene,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AcopioColors.TechCyan,
                            contentColor = AcopioColors.Obsidian,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (analyzingScene) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Detectar Acopio (IA)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                } else {
                    FilterChip(
                        selected = false,
                        onClick = { renderer.undoLastPerimeterPoint() },
                        label = { Text("Deshacer", fontSize = 11.sp, color = Color.White) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(15.dp), tint = Color.White) },
                    )
                    FilterChip(
                        selected = telemetry.crestCount > 0,
                        onClick = {
                            if (renderer.addCrestPointAtCenter()) vibrateShort(context)
                        },
                        label = { Text("Cima (${telemetry.crestCount})", fontSize = 11.sp, color = Color.White) },
                        leadingIcon = { Icon(Icons.Default.Terrain, null, Modifier.size(15.dp), tint = AcopioColors.TechCyan) },
                    )
                    FilterChip(
                        selected = telemetry.isLoopClosed,
                        onClick = {
                            if (renderer.closeLoopNow()) vibrateShort(context)
                        },
                        label = { Text(if (telemetry.isLoopClosed) "Cerrado" else "Cerrar", fontSize = 11.sp, color = Color.White) },
                        leadingIcon = { Icon(Icons.Default.CheckCircle, null, Modifier.size(15.dp), tint = AcopioColors.SignalEmerald) },
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { showInclinometerBar = !showInclinometerBar }) {
                        Icon(
                            Icons.Default.Height,
                            contentDescription = "Altura Inclinómetro",
                            tint = if (showInclinometerBar || manualPeakHeightM > 0f) AcopioColors.SolarAmber else Color.White,
                        )
                    }
                    IconButton(onClick = {
                        renderer.clearScan()
                        manualPeakHeightM = 0f
                        errorBanner = null
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reiniciar", tint = Color.White)
                    }
                }
            }

            // Giant glove-friendly primary trigger + Solve button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        if (renderer.addPerimeterPointAtCenter()) {
                            vibrateShort(context)
                            errorBanner = null
                        } else {
                            errorBanner = "Apuntá al suelo o borde del acopio hasta que la mira quede verde."
                        }
                    },
                    enabled = telemetry.trackingOk && !telemetry.isLoopClosed,
                    modifier = Modifier.weight(1.25f).height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AcopioColors.SolarAmber,
                        contentColor = AcopioColors.Obsidian,
                    ),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (telemetry.isLoopClosed) "Lazo Cerrado" else "Vértice (o Vol+)",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                    )
                }

                Button(
                    onClick = { solveAndOpenReview() },
                    enabled = telemetry.perimeterCount >= 3 && solvingProgress == null,
                    modifier = Modifier.weight(1f).height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AcopioColors.SignalEmerald,
                        contentColor = AcopioColors.Obsidian,
                    ),
                ) {
                    Icon(Icons.Default.Calculate, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Calcular 3D", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
            }
        }

        // Modal solving progress overlay
        solvingProgress?.let { (pct, label) ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC0A0F18)),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AcopioColors.SlateSurface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.padding(24.dp).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Resolviendo Cubicación 3D", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        LinearProgressIndicator(
                            progress = { pct.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = AcopioColors.SolarAmber,
                        )
                        Text(label, color = AcopioColors.TextMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArUnavailableFallbackView(
    hardwareProfile: DeviceHardwareProfile,
    onOpenBunkers: () -> Unit,
    onOpenGeometric: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Servicios ARCore no instalados", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Equipo detectado: ${hardwareProfile.deviceModel} (${hardwareProfile.androidVersion}). " +
                "Para escaneo 3D libre instalá 'Servicios de Google Play para RA' (gratuito). " +
                "Mientras tanto, podés cubicar al 100% offline con Boxes/Celdas o el Modo Geométrico + Inclinómetro:",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenBunkers, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Medir Box / Celda (1–3 Paredes)")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onOpenGeometric, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Abrir Geométrico + Inclinómetro Óptico")
        }
    }
}

@Suppress("DEPRECATION")
private fun vibrateShort(context: Context) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            v?.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
