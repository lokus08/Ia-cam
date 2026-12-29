package com.acopioscan.app.ui.screens

import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.acopioscan.app.ar.InclinometerSensor
import com.acopioscan.app.bridge.NativeGeometryBridge
import com.acopioscan.app.data.AggregateMaterial
import com.acopioscan.app.data.DeviceHardwareProfile
import com.acopioscan.app.data.GeometricShapeUi
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.data.VolumeSolveUi
import com.acopioscan.app.ui.theme.AcopioColors

@Composable
fun GeometricInclinometerScreen(
    materials: List<AggregateMaterial>,
    hardwareProfile: DeviceHardwareProfile,
    onReviewSolved: (PendingReviewMeasurement) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var shape by remember { mutableStateOf(GeometricShapeUi.CONE) }
    var p1 by remember { mutableStateOf("8.0") }
    var p2 by remember { mutableStateOf("3.0") }
    var p3 by remember { mutableStateOf("2.5") }
    var p4 by remember { mutableStateOf("1.5") }
    var p5 by remember { mutableStateOf("2.8") }

    // CameraX Optical Inclinometer state
    var showInclinometer by remember { mutableStateOf(false) }
    var pitchDeg by remember { mutableFloatStateOf(0f) }
    var distMText by remember { mutableStateOf("12.0") }
    var baseAngleDeg by remember { mutableStateOf<Float?>(null) }
    var peakAngleDeg by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(showInclinometer) {
        val sensor = if (showInclinometer) {
            InclinometerSensor(context).also { it.start { deg -> pitchDeg = deg } }
        } else {
            null
        }
        onDispose { sensor?.stop() }
    }

    val measuredInclHeight = remember(distMText, baseAngleDeg, peakAngleDeg) {
        val d = distMText.replace(',', '.').toFloatOrNull() ?: 0f
        val b = baseAngleDeg
        val pk = peakAngleDeg
        if (d > 0.2f && b != null && pk != null) {
            NativeGeometryBridge.computeInclinometerHeight(d, b, pk)
        } else {
            null
        }
    }

    val v1 = p1.replace(',', '.').toFloatOrNull() ?: 0f
    val v2 = p2.replace(',', '.').toFloatOrNull() ?: 0f
    val v3 = p3.replace(',', '.').toFloatOrNull() ?: 0f
    val v4 = p4.replace(',', '.').toFloatOrNull() ?: 0f
    val v5 = p5.replace(',', '.').toFloatOrNull() ?: 0f

    val calc = remember(shape, v1, v2, v3, v4, v5) {
        NativeGeometryBridge.solveGeometricShape(shape, v1, v2, v3, v4, v5)
    }
    val defaultMat = materials.firstOrNull() ?: AggregateMaterial(1L, "Arena gruesa / húmeda", 1.65f, 38f)
    val estTons = calc.volumeM3 * defaultMat.densityTnPerM3

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Geométrico + Inclinómetro Óptico", style = MaterialTheme.typography.titleLarge)
        Text(
            "100% sin ARCore · Ideal para sol extremo, pilas gigantes (> 5 m) o control rápido con cinta",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Toggle CameraX Optical Inclinometer
        OutlinedButton(
            onClick = { showInclinometer = !showInclinometer },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.CameraAlt, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (showInclinometer) "Ocultar Inclinómetro de Cámara" else "Medir Altura H con Cámara + Inclinómetro")
        }

        if (showInclinometer) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black)
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                PreviewView(ctx).also { pv ->
                                    val future = ProcessCameraProvider.getInstance(ctx)
                                    future.addListener({
                                        runCatching {
                                            val provider = future.get()
                                            val preview = Preview.Builder().build().also {
                                                it.surfaceProvider = pv.surfaceProvider
                                            }
                                            provider.unbindAll()
                                            provider.bindToLifecycle(
                                                lifecycleOwner,
                                                CameraSelector.DEFAULT_BACK_CAMERA,
                                                preview
                                            )
                                        }
                                    }, ContextCompat.getMainExecutor(ctx))
                                }
                            },
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cy = size.height * 0.5f
                            drawLine(AcopioColors.SolarAmber, Offset(0f, cy), Offset(size.width, cy), strokeWidth = 3f)
                            drawCircle(AcopioColors.TechCyan, radius = 14f, center = Offset(size.width * 0.5f, cy))
                        }
                        Text(
                            text = "Ángulo: ${"%.1f".format(pitchDeg)}°",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .background(Color(0xBB0A0F18), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = distMText,
                            onValueChange = { distMText = it },
                            label = { Text("Distancia horiz. (m)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { baseAngleDeg = pitchDeg }) {
                            Text(baseAngleDeg?.let { "Base ${"%.1f".format(it)}°" } ?: "1. Fijar Base")
                        }
                        Button(onClick = { peakAngleDeg = pitchDeg }) {
                            Text(peakAngleDeg?.let { "Cima ${"%.1f".format(it)}°" } ?: "2. Fijar Cima")
                        }
                    }

                    measuredInclHeight?.let { h ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Altura calculada: ${"%.2f".format(h)} m",
                                fontWeight = FontWeight.ExtraBold,
                                color = AcopioColors.SignalEmerald,
                                fontSize = 15.sp,
                            )
                            Button(onClick = {
                                val hStr = "%.2f".format(h)
                                when (shape) {
                                    GeometricShapeUi.CONE -> p2 = hStr
                                    GeometricShapeUi.CONE_FRUSTUM -> p3 = hStr
                                    GeometricShapeUi.PYRAMID_FRUSTUM,
                                    GeometricShapeUi.TRAPEZOIDAL_RIDGE -> p5 = hStr
                                    GeometricShapeUi.PRISMOIDAL_SECTIONS -> Unit
                                }
                            }) {
                                Text("Usar H = ${"%.2f".format(h)} m")
                            }
                        }
                    }
                }
            }
        }

        // Shape selector chips
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GeometricShapeUi.entries.forEach { s ->
                FilterChip(
                    selected = shape == s,
                    onClick = { shape = s },
                    label = { Text(s.label) },
                )
            }
        }

        // Live KPI result card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("VOLUMEN ANALÍTICO", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${"%.2f".format(calc.volumeM3)} m³",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Área base: ${"%.1f".format(calc.baseAreaM2)} m² · Talud: ${"%.1f".format(calc.slopeAngleDeg)}°",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("PESO REF.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${"%.1f".format(estTons)} tn",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        // Parameter fields per selected geometric shape
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (shape) {
                    GeometricShapeUi.CONE -> {
                        OutlinedTextField(p1, { p1 = it }, label = { Text("Diámetro base D (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p2, { p2 = it }, label = { Text("Altura H (m)") }, modifier = Modifier.fillMaxWidth())
                    }
                    GeometricShapeUi.CONE_FRUSTUM -> {
                        OutlinedTextField(p1, { p1 = it }, label = { Text("Diámetro base D (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p2, { p2 = it }, label = { Text("Diámetro corona superior d (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p3, { p3 = it }, label = { Text("Altura H (m)") }, modifier = Modifier.fillMaxWidth())
                    }
                    GeometricShapeUi.PYRAMID_FRUSTUM -> {
                        OutlinedTextField(p1, { p1 = it }, label = { Text("Largo base L (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p2, { p2 = it }, label = { Text("Ancho base W (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p3, { p3 = it }, label = { Text("Largo corona l (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p4, { p4 = it }, label = { Text("Ancho corona w (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p5, { p5 = it }, label = { Text("Altura H (m)") }, modifier = Modifier.fillMaxWidth())
                    }
                    GeometricShapeUi.TRAPEZOIDAL_RIDGE -> {
                        OutlinedTextField(p1, { p1 = it }, label = { Text("Largo total base L (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p2, { p2 = it }, label = { Text("Ancho base W (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p3, { p3 = it }, label = { Text("Largo cresta superior l (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p4, { p4 = it }, label = { Text("Ancho cresta superior w (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p5, { p5 = it }, label = { Text("Altura H (m)") }, modifier = Modifier.fillMaxWidth())
                    }
                    GeometricShapeUi.PRISMOIDAL_SECTIONS -> {
                        OutlinedTextField(p1, { p1 = it }, label = { Text("Longitud total L (m)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p2, { p2 = it }, label = { Text("Área sección inicial A1 (m²)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p3, { p3 = it }, label = { Text("Área sección media Am (m²)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p4, { p4 = it }, label = { Text("Área sección final A2 (m²)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p5, { p5 = it }, label = { Text("Ancho medio base (m)") }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        Button(
            onClick = {
                val maxH = when (shape) {
                    GeometricShapeUi.CONE -> v2
                    GeometricShapeUi.CONE_FRUSTUM -> v3
                    GeometricShapeUi.PYRAMID_FRUSTUM, GeometricShapeUi.TRAPEZOIDAL_RIDGE -> v5
                    GeometricShapeUi.PRISMOIDAL_SECTIONS -> if (v5 > 0.1f) v3 / v5 else 2.0f
                }
                val solve = VolumeSolveUi(
                    valid = calc.volumeM3 > 0.01f,
                    volumeM3 = calc.volumeM3,
                    volumeMinM3 = calc.volumeM3 * 0.94f,
                    volumeMaxM3 = calc.volumeM3 * 1.06f,
                    uncertaintyPct = 6.0f,
                    baseAreaM2 = calc.baseAreaM2,
                    perimeterM = 0f,
                    maxHeightM = maxH,
                    meanHeightM = if (calc.baseAreaM2 > 0.1f) calc.volumeM3 / calc.baseAreaM2 else 0f,
                    coveragePct = 100f,
                    closureDriftM = 0f,
                    baseSlopeDeg = 0f,
                    triangleCount = 0,
                )
                val stType = when (shape) {
                    GeometricShapeUi.CONE, GeometricShapeUi.CONE_FRUSTUM -> StockpileTypeUi.FREE_CONE
                    GeometricShapeUi.TRAPEZOIDAL_RIDGE, GeometricShapeUi.PRISMOIDAL_SECTIONS -> StockpileTypeUi.FREE_RIDGE
                    GeometricShapeUi.PYRAMID_FRUSTUM -> StockpileTypeUi.LARGE_STOCKPILE
                }
                onReviewSolved(
                    PendingReviewMeasurement(
                        solve = solve,
                        stockpileType = stType,
                        toolUsed = RecommendedToolUi.GEOMETRIC_QUICK,
                        defaultTitle = shape.label,
                        defaultSite = "Obra / Playón",
                        suggestedMaterialName = defaultMat.name,
                        deviceSummary = hardwareProfile.tierLabel,
                    )
                )
            },
            enabled = calc.volumeM3 > 0.01f,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Default.Check, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Revisar / Guardar / PDF WhatsApp", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
    }
}
