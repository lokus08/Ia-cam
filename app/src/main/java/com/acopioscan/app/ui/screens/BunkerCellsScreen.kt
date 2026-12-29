package com.acopioscan.app.ui.screens

import android.opengl.GLSurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import com.acopioscan.app.ar.ArCoordinateTransform
import com.acopioscan.app.ar.ArCoreStockpileRenderer
import com.acopioscan.app.ar.ArHudTelemetry
import com.acopioscan.app.bridge.NativeGeometryBridge
import com.acopioscan.app.data.AggregateMaterial
import com.acopioscan.app.data.DeviceHardwareProfile
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.SavedBunkerBox
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.data.Vec3F
import com.acopioscan.app.ui.components.InteractiveTinMeshViewer
import com.acopioscan.app.ui.theme.AcopioColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BunkerCellsScreen(
    boxes: List<SavedBunkerBox>,
    materials: List<AggregateMaterial>,
    initialSelectedBoxId: Long?,
    hardwareProfile: DeviceHardwareProfile,
    visionEngine: LiteRtVisionEngine,
    cameraGranted: Boolean,
    volumeKeyTriggerTick: Int,
    onUpsertBox: (SavedBunkerBox) -> Unit,
    onDeleteBox: (Long) -> Unit,
    onReviewSolved: (PendingReviewMeasurement) -> Unit,
) {
    var activeBox by remember { mutableStateOf<SavedBunkerBox?>(null) }
    var editingBox by remember { mutableStateOf<SavedBunkerBox?>(null) }
    var showBoxDialog by remember { mutableStateOf(false) }

    LaunchedEffect(initialSelectedBoxId, boxes) {
        if (initialSelectedBoxId != null && activeBox == null) {
            activeBox = boxes.firstOrNull { it.id == initialSelectedBoxId }
        }
    }

    val selected = activeBox
    if (selected != null) {
        BunkerMeasureContainer(
            box = selected,
            materials = materials,
            hardwareProfile = hardwareProfile,
            visionEngine = visionEngine,
            cameraGranted = cameraGranted,
            volumeKeyTriggerTick = volumeKeyTriggerTick,
            onBack = { activeBox = null },
            onReviewSolved = onReviewSolved,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Boxes y Celdas (1–3 Paredes)", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Medición rápida 20 s o Escaneo AR 3D desde el frente abierto del Box",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = {
                editingBox = null
                showBoxDialog = true
            }) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Nuevo Box")
            }
        }

        boxes.forEach { box ->
            val mat = materials.firstOrNull { it.id == box.defaultMaterialId } ?: materials.firstOrNull()
            val maxCap = box.widthM * box.depthM * box.wallHeightM
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { activeBox = box },
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(box.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${box.siteName} · ${box.wallCount} paredes · ${"%.1f".format(box.widthM)}×${"%.1f".format(box.depthM)}×${"%.1f".format(box.wallHeightM)} m",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Árido: ${mat?.name ?: "Arena"} · Cap. geométrica: ${"%.0f".format(maxCap)} m³",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    IconButton(onClick = {
                        editingBox = box
                        showBoxDialog = true
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = "Editar Box")
                    }
                    IconButton(onClick = { onDeleteBox(box.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Eliminar Box")
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showBoxDialog) {
        EditOrCreateBoxDialog(
            initial = editingBox,
            materials = materials,
            onDismiss = { showBoxDialog = false },
            onSave = { saved ->
                onUpsertBox(saved)
                showBoxDialog = false
            }
        )
    }
}

@Composable
private fun BunkerMeasureContainer(
    box: SavedBunkerBox,
    materials: List<AggregateMaterial>,
    hardwareProfile: DeviceHardwareProfile,
    visionEngine: LiteRtVisionEngine,
    cameraGranted: Boolean,
    volumeKeyTriggerTick: Int,
    onBack: () -> Unit,
    onReviewSolved: (PendingReviewMeasurement) -> Unit,
) {
    // 0 = Perfil Rápido (20 s Sliders), 1 = Escaneo AR Frente 3D (2 esquinas + barrido)
    var mode by remember { mutableIntStateOf(0) }
    val arFrontAvailable = hardwareProfile.arCoreAvailable && cameraGranted

    if (mode == 1 && arFrontAvailable) {
        BunkerArFrontScannerPane(
            box = box,
            materials = materials,
            hardwareProfile = hardwareProfile,
            visionEngine = visionEngine,
            volumeKeyTriggerTick = volumeKeyTriggerTick,
            onSwitchToRapid = { mode = 0 },
            onBack = onBack,
            onReviewSolved = onReviewSolved,
        )
    } else {
        BunkerRapidMeasurePane(
            box = box,
            materials = materials,
            hardwareProfile = hardwareProfile,
            arFrontAvailable = arFrontAvailable,
            onSwitchToArFront = { mode = 1 },
            onBack = onBack,
            onReviewSolved = onReviewSolved,
        )
    }
}

@Composable
private fun BunkerArFrontScannerPane(
    box: SavedBunkerBox,
    materials: List<AggregateMaterial>,
    hardwareProfile: DeviceHardwareProfile,
    visionEngine: LiteRtVisionEngine,
    volumeKeyTriggerTick: Int,
    onSwitchToRapid: () -> Unit,
    onBack: () -> Unit,
    onReviewSolved: (PendingReviewMeasurement) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val mat = remember(box, materials) {
        materials.firstOrNull { it.id == box.defaultMaterialId }
            ?: materials.firstOrNull()
            ?: AggregateMaterial(1L, "Arena gruesa / húmeda", 1.65f, 38f)
    }

    var telemetry by remember { mutableStateOf(ArHudTelemetry()) }
    var solvingProgress by remember { mutableStateOf<Pair<Float, String>?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val renderer = remember {
        ArCoreStockpileRenderer(context, bunkerFrontMode = true) { hud ->
            telemetry = hud
        }
    }
    var glSurfaceView by remember { mutableStateOf<GLSurfaceView?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val err = renderer.resumeSession()
                    if (err != null) errorMsg = err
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

    // Start harvesting 3D depth/keyframes automatically as soon as Front-Left corner is marked!
    LaunchedEffect(telemetry.perimeterCount) {
        renderer.autoCaptureActive = telemetry.perimeterCount >= 1
    }

    LaunchedEffect(volumeKeyTriggerTick) {
        if (volumeKeyTriggerTick > 0 && solvingProgress == null) {
            val ok = if (telemetry.perimeterCount < 2) {
                renderer.addPerimeterPointAtCenter()
            } else {
                renderer.addCrestPointAtCenter()
            }
            if (ok) vibrateShortScan(context)
        }
    }

    fun solveBunker3D() {
        if (solvingProgress != null) return
        val bundle = renderer.harvestCaptureBundle()
        if (bundle.perimeterTopoXyz.size < 6) {
            errorMsg = "Marcá las 2 esquinas frontales (Izquierda y Derecha) del Box."
            return
        }
        errorMsg = null
        solvingProgress = 0.08f to "Procesando barrido frontal del Box..."
        scope.launch(Dispatchers.Default) {
            val depthV2Topo = if (bundle.keyframes.isNotEmpty() && visionEngine.isDepthV2Available) {
                visionEngine.reconstructMetricTopoCloudFromKeyframes(bundle.keyframes) { frac ->
                    solvingProgress = (0.12f + frac * 0.63f) to
                        "IA Depth-Anything-V2 (${bundle.keyframes.size} vistas): ${(frac * 100).toInt()}%"
                }
            } else {
                FloatArray(0)
            }

            solvingProgress = 0.80f to "Alineando Box ${"%.1f".format(box.widthM)}×${"%.1f".format(box.depthM)} m + TIN C++20..."
            val mergedTopo = FloatArray(bundle.surfaceTopoXyzw.size + depthV2Topo.size)
            bundle.surfaceTopoXyzw.copyInto(mergedTopo, 0)
            depthV2Topo.copyInto(mergedTopo, bundle.surfaceTopoXyzw.size)

            val frontLeft = Vec3F(
                bundle.perimeterTopoXyz[0],
                bundle.perimeterTopoXyz[1],
                bundle.perimeterTopoXyz[2]
            )
            val frontRight = Vec3F(
                bundle.perimeterTopoXyz[3],
                bundle.perimeterTopoXyz[4],
                bundle.perimeterTopoXyz[5]
            )

            val aligned = ArCoordinateTransform.transformTopoCloudToBunkerLocal(
                topoXyzw = mergedTopo,
                frontLeftTopo = frontLeft,
                frontRightTopo = frontRight,
                inwardHintTopoXY = bundle.cameraInwardHintTopoXY,
                boxWidthM = box.widthM,
                boxDepthM = box.depthM,
            )

            if (aligned.localXyzw.size < 16) {
                withContext(Dispatchers.Main) {
                    solvingProgress = null
                    errorMsg = "Pocos puntos 3D dentro del Box (${aligned.localXyzw.size / 4}). Apuntá al talud interior 5 s o tocá 'Cima'."
                }
                return@launch
            }

            val solve = NativeGeometryBridge.solveBunkerPointCloud(
                wallCount = box.wallCount,
                widthM = box.widthM,
                depthM = box.depthM,
                wallHeightM = box.wallHeightM,
                reposeDeg = mat.reposeAngleDeg,
                localXyzw = aligned.localXyzw,
            )

            withContext(Dispatchers.Main) {
                solvingProgress = null
                if (!solve.valid) {
                    errorMsg = "No se pudo triangular el interior del Box. Probá agregar 2–3 toques en 'Cima' o usar Perfil Rápido."
                } else {
                    vibrateShortScan(context)
                    val stockType = when (box.wallCount) {
                        1 -> StockpileTypeUi.BUNKER_1_WALL
                        2 -> StockpileTypeUi.BUNKER_2_WALL
                        else -> StockpileTypeUi.BUNKER_3_WALL
                    }
                    onReviewSolved(
                        PendingReviewMeasurement(
                            solve = solve,
                            stockpileType = stockType,
                            toolUsed = RecommendedToolUi.BUNKER_CELL_SCAN,
                            defaultTitle = box.name,
                            defaultSite = box.siteName,
                            suggestedMaterialName = mat.name,
                            bunkerBoxId = box.id,
                            photoPath = bundle.referencePhotoPath,
                            deviceSummary = "${hardwareProfile.tierLabel} · Escala Box ${"%.3f".format(aligned.appliedScaleFactor)}×",
                        )
                    )
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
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

        // Reticle
        Box(modifier = Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
            val col = if (telemetry.hasCenterHit) AcopioColors.SignalEmerald else AcopioColors.SolarAmber
            Canvas(modifier = Modifier.size(60.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = col, radius = 20.dp.toPx(), center = c, style = Stroke(width = 3f))
                drawLine(col, Offset(c.x - 10f, c.y), Offset(c.x + 10f, c.y), strokeWidth = 2.5f)
                drawLine(col, Offset(c.x, c.y - 10f), Offset(c.x, c.y + 10f), strokeWidth = 2.5f)
            }
        }

        // Top Box Header
        Column(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xDD0A0F18), RoundedCornerShape(14.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("${box.name} (${box.wallCount} paredes)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(
                        "Ancho real ${"%.1f".format(box.widthM)} m (medido: ${"%.2f".format(telemetry.firstSegmentLengthM)} m) · Pts 3D: ${telemetry.surfacePointCount} · Vistas: ${telemetry.keyframeCount}",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                    )
                }
                TextButton(onClick = onSwitchToRapid) {
                    Text("Sliders 20s", color = AcopioColors.TechCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Text(
                text = errorMsg ?: telemetry.trackingHint,
                color = if (errorMsg != null) Color(0xFFFFD6D6) else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (errorMsg != null) Color(0xDD991B1B) else Color(0xBB0F172A),
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }

        // Bottom Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xDD0A0F18))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = false,
                    onClick = { renderer.undoLastPerimeterPoint() },
                    label = { Text("Atrás", color = Color.White, fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(15.dp), tint = Color.White) },
                )
                FilterChip(
                    selected = telemetry.crestCount > 0,
                    onClick = { if (renderer.addCrestPointAtCenter()) vibrateShortScan(context) },
                    label = { Text("Punto Talud/Cima (${telemetry.crestCount})", color = Color.White, fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Default.Terrain, null, Modifier.size(15.dp), tint = AcopioColors.TechCyan) },
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    renderer.clearScan()
                    errorMsg = null
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reiniciar", tint = Color.White)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        val ok = if (telemetry.perimeterCount < 2) {
                            renderer.addPerimeterPointAtCenter()
                        } else {
                            renderer.addCrestPointAtCenter()
                        }
                        if (ok) {
                            vibrateShortScan(context)
                            errorMsg = null
                        } else {
                            errorMsg = "Apuntá a la esquina en el piso hasta que la mira quede verde."
                        }
                    },
                    enabled = telemetry.trackingOk,
                    modifier = Modifier.weight(1.2f).height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AcopioColors.SolarAmber,
                        contentColor = AcopioColors.Obsidian,
                    ),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        when (telemetry.perimeterCount) {
                            0 -> "1. Esq. Izq"
                            1 -> "2. Esq. Der"
                            else -> "+ Punto Talud"
                        },
                        fontWeight = FontWeight.ExtraBold,
                    )
                }

                Button(
                    onClick = { solveBunker3D() },
                    enabled = telemetry.perimeterCount >= 2 && solvingProgress == null,
                    modifier = Modifier.weight(1f).height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AcopioColors.SignalEmerald,
                        contentColor = AcopioColors.Obsidian,
                    ),
                ) {
                    Icon(Icons.Default.Calculate, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Calcular Box", fontWeight = FontWeight.ExtraBold)
                }
            }
        }

        solvingProgress?.let { (pct, label) ->
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0xCC0A0F18)),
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
                        Text("Cubicando Box 3D", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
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
private fun BunkerRapidMeasurePane(
    box: SavedBunkerBox,
    materials: List<AggregateMaterial>,
    hardwareProfile: DeviceHardwareProfile,
    arFrontAvailable: Boolean,
    onSwitchToArFront: () -> Unit,
    onBack: () -> Unit,
    onReviewSolved: (PendingReviewMeasurement) -> Unit,
) {
    val mat = remember(box, materials) {
        materials.firstOrNull { it.id == box.defaultMaterialId }
            ?: materials.firstOrNull()
            ?: AggregateMaterial(1L, "Arena gruesa / húmeda", 1.65f, 38f)
    }

    var backL by remember(box.id) { mutableFloatStateOf(box.wallHeightM * 0.85f) }
    var backC by remember(box.id) { mutableFloatStateOf(box.wallHeightM * 0.92f) }
    var backR by remember(box.id) { mutableFloatStateOf(box.wallHeightM * 0.85f) }
    var midL by remember(box.id) { mutableFloatStateOf(box.wallHeightM * 0.45f) }
    var midC by remember(box.id) { mutableFloatStateOf(box.wallHeightM * 0.55f) }
    var midR by remember(box.id) { mutableFloatStateOf(box.wallHeightM * 0.45f) }
    var toeL by remember(box.id) { mutableFloatStateOf(box.depthM * 0.82f) }
    var toeC by remember(box.id) { mutableFloatStateOf(box.depthM * 0.92f) }
    var toeR by remember(box.id) { mutableFloatStateOf(box.depthM * 0.82f) }

    val solve = remember(box, backL, backC, backR, midL, midC, midR, toeL, toeC, toeR) {
        NativeGeometryBridge.solveBunkerRapid(
            wallCount = box.wallCount,
            widthM = box.widthM,
            depthM = box.depthM,
            wallHeightM = box.wallHeightM,
            reposeDeg = mat.reposeAngleDeg,
            profile9 = floatArrayOf(backL, backC, backR, midL, midC, midR, toeL, toeC, toeR),
        )
    }
    // Loose apparent bulk density directly converts loose m³ -> metric tons
    val tons = solve.volumeM3 * mat.densityTnPerM3

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(box.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${box.wallCount} paredes · Ancho ${"%.1f".format(box.widthM)} m × Prof ${"%.1f".format(box.depthM)} m · Muro ${"%.1f".format(box.wallHeightM)} m",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (arFrontAvailable) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = true, onClick = {}, label = { Text("Perfil Rápido (20 s)") })
                FilterChip(selected = false, onClick = onSwitchToArFront, label = { Text("Escaneo AR Frente 3D") })
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(14.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("VOLUMEN EN BOX (TIN 3D)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${"%.2f".format(solve.volumeM3)} m³",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Rango: ${"%.1f".format(solve.volumeMinM3)} – ${"%.1f".format(solve.volumeMaxM3)} m³",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(mat.name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${"%.1f".format(tons)} tn",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        if (solve.valid && solve.triangleCount > 0) {
            InteractiveTinMeshViewer(
                solve = solve,
                modifier = Modifier.fillMaxWidth().height(190.dp),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = false,
                onClick = {
                    val h = box.wallHeightM
                    backL = h * 0.95f; backC = h * 1.05f; backR = h * 0.95f
                    midL = h * 0.72f; midC = h * 0.80f; midR = h * 0.72f
                    toeL = box.depthM * 0.96f; toeC = box.depthM * 1.0f; toeR = box.depthM * 0.96f
                },
                label = { Text("Lleno", fontSize = 12.sp) }
            )
            FilterChip(
                selected = false,
                onClick = {
                    val h = box.wallHeightM
                    backL = h * 0.80f; backC = h * 0.85f; backR = h * 0.80f
                    midL = h * 0.42f; midC = h * 0.48f; midR = h * 0.42f
                    toeL = box.depthM * 0.80f; toeC = box.depthM * 0.88f; toeR = box.depthM * 0.80f
                },
                label = { Text("Cuña 50%", fontSize = 12.sp) }
            )
            FilterChip(
                selected = false,
                onClick = {
                    val h = box.wallHeightM
                    backL = h * 0.45f; backC = h * 0.55f; backR = h * 0.45f
                    midL = h * 0.15f; midC = h * 0.22f; midR = h * 0.15f
                    toeL = box.depthM * 0.50f; toeC = box.depthM * 0.58f; toeR = box.depthM * 0.50f
                },
                label = { Text("Bajo 25%", fontSize = 12.sp) }
            )
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("1. Altura sobre pared del fondo (m)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                val maxH = box.wallHeightM + 1.5f
                LabeledSlider("Fondo Izq", backL, 0f..maxH) { backL = it }
                LabeledSlider("Fondo Centro", backC, 0f..maxH) { backC = it }
                LabeledSlider("Fondo Der", backR, 0f..maxH) { backR = it }

                Spacer(Modifier.height(6.dp))
                Text("2. Altura en zona media del box (m)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                LabeledSlider("Medio Izq", midL, 0f..maxH) { midL = it }
                LabeledSlider("Medio Centro", midC, 0f..maxH) { midC = it }
                LabeledSlider("Medio Der", midR, 0f..maxH) { midR = it }

                Spacer(Modifier.height(6.dp))
                Text("3. Alcance del talud frontal desde el fondo (m)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                val maxD = box.depthM + 1.5f
                LabeledSlider("Pie Izq", toeL, 0.3f..maxD) { toeL = it }
                LabeledSlider("Pie Centro", toeC, 0.3f..maxD) { toeC = it }
                LabeledSlider("Pie Der", toeR, 0.3f..maxD) { toeR = it }
            }
        }

        Button(
            onClick = {
                val stockType = when (box.wallCount) {
                    1 -> StockpileTypeUi.BUNKER_1_WALL
                    2 -> StockpileTypeUi.BUNKER_2_WALL
                    else -> StockpileTypeUi.BUNKER_3_WALL
                }
                onReviewSolved(
                    PendingReviewMeasurement(
                        solve = solve,
                        stockpileType = stockType,
                        toolUsed = RecommendedToolUi.BUNKER_CELL_SCAN,
                        defaultTitle = box.name,
                        defaultSite = box.siteName,
                        suggestedMaterialName = mat.name,
                        bunkerBoxId = box.id,
                        deviceSummary = hardwareProfile.tierLabel,
                    )
                )
            },
            enabled = solve.valid,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Default.Check, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Revisar 3D / Guardar / PDF WhatsApp", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 12.sp, modifier = Modifier.width(96.dp))
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text("${"%.2f".format(value)} m", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditOrCreateBoxDialog(
    initial: SavedBunkerBox?,
    materials: List<AggregateMaterial>,
    onDismiss: () -> Unit,
    onSave: (SavedBunkerBox) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "Box Nuevo") }
    var site by remember { mutableStateOf(initial?.siteName ?: "Corralón / Obra") }
    var walls by remember { mutableIntStateOf(initial?.wallCount ?: 3) }
    var widthText by remember { mutableStateOf(initial?.widthM?.toString() ?: "5.0") }
    var depthText by remember { mutableStateOf(initial?.depthM?.toString() ?: "7.0") }
    var heightText by remember { mutableStateOf(initial?.wallHeightM?.toString() ?: "2.5") }

    val initMat = remember(initial, materials) {
        materials.firstOrNull { it.id == initial?.defaultMaterialId }
            ?: materials.firstOrNull()
            ?: AggregateMaterial(1L, "Arena gruesa / húmeda", 1.65f, 38f)
    }
    var selectedMat by remember { mutableStateOf(initMat) }
    var matMenuOpen by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Nueva Plantilla de Box / Celda" else "Editar Box / Celda") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nombre") }, singleLine = true)
                OutlinedTextField(value = site, onValueChange = { site = it }, label = { Text("Obra / Sitio") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 2, 3).forEach { w ->
                        FilterChip(
                            selected = walls == w,
                            onClick = { walls = w },
                            label = { Text("$w pared${if (w > 1) "es" else ""}") }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = widthText, onValueChange = { widthText = it }, label = { Text("Ancho m") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = depthText, onValueChange = { depthText = it }, label = { Text("Prof m") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = heightText, onValueChange = { heightText = it }, label = { Text("Alto m") }, modifier = Modifier.weight(1f))
                }
                ExposedDropdownMenuBox(
                    expanded = matMenuOpen,
                    onExpandedChange = { matMenuOpen = !matMenuOpen },
                ) {
                    OutlinedTextField(
                        value = selectedMat.name,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Árido habitual") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = matMenuOpen) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = matMenuOpen,
                        onDismissRequest = { matMenuOpen = false },
                    ) {
                        materials.forEach { m ->
                            DropdownMenuItem(
                                text = { Text("${m.name} (${m.densityTnPerM3} tn/m³)") },
                                onClick = {
                                    selectedMat = m
                                    matMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    SavedBunkerBox(
                        id = initial?.id ?: 0L,
                        name = name.ifBlank { "Box $walls Paredes" },
                        siteName = site.ifBlank { "Obra" },
                        wallCount = walls,
                        widthM = widthText.replace(',', '.').toFloatOrNull() ?: 5f,
                        depthM = depthText.replace(',', '.').toFloatOrNull() ?: 7f,
                        wallHeightM = heightText.replace(',', '.').toFloatOrNull() ?: 2.5f,
                        defaultMaterialId = selectedMat.id,
                        notes = initial?.notes ?: "",
                    )
                )
            }) { Text("Guardar Box") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
