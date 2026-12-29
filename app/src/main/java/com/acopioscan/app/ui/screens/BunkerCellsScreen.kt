package com.acopioscan.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acopioscan.app.bridge.NativeGeometryBridge
import com.acopioscan.app.data.AggregateMaterial
import com.acopioscan.app.data.DeviceHardwareProfile
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.SavedBunkerBox
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.ui.components.InteractiveTinMeshViewer

@Composable
fun BunkerCellsScreen(
    boxes: List<SavedBunkerBox>,
    materials: List<AggregateMaterial>,
    initialSelectedBoxId: Long?,
    hardwareProfile: DeviceHardwareProfile,
    onUpsertBox: (SavedBunkerBox) -> Unit,
    onDeleteBox: (Long) -> Unit,
    onReviewSolved: (PendingReviewMeasurement) -> Unit,
) {
    var activeBox by remember { mutableStateOf<SavedBunkerBox?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }

    LaunchedEffect(initialSelectedBoxId, boxes) {
        if (initialSelectedBoxId != null && activeBox == null) {
            activeBox = boxes.firstOrNull { it.id == initialSelectedBoxId }
        }
    }

    val selected = activeBox
    if (selected != null) {
        BunkerRapidMeasurePane(
            box = selected,
            materials = materials,
            hardwareProfile = hardwareProfile,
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
                    "Plantillas reutilizables para corralones, galpones y plantas hormigoneras",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = { showCreateDialog = true }) {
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
                    IconButton(onClick = { onDeleteBox(box.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Eliminar Box")
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showCreateDialog) {
        CreateBoxDialog(
            materials = materials,
            onDismiss = { showCreateDialog = false },
            onSave = { newBox ->
                onUpsertBox(newBox)
                showCreateDialog = false
            }
        )
    }
}

@Composable
private fun BunkerRapidMeasurePane(
    box: SavedBunkerBox,
    materials: List<AggregateMaterial>,
    hardwareProfile: DeviceHardwareProfile,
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
    val tons = solve.volumeM3 * mat.densityTnPerM3 * mat.defaultBulkingFactor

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

        // Live KPI card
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

        // Quick 1-tap fill presets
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

        // Sliders for back wall, mid-section, and front toe profile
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

@Composable
private fun CreateBoxDialog(
    materials: List<AggregateMaterial>,
    onDismiss: () -> Unit,
    onSave: (SavedBunkerBox) -> Unit,
) {
    var name by remember { mutableStateOf("Box Nuevo") }
    var site by remember { mutableStateOf("Corralón / Obra") }
    var walls by remember { mutableIntStateOf(3) }
    var widthText by remember { mutableStateOf("5.0") }
    var depthText by remember { mutableStateOf("7.0") }
    var heightText by remember { mutableStateOf("2.5") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nueva Plantilla de Box / Celda") },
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
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    SavedBunkerBox(
                        name = name.ifBlank { "Box $walls Paredes" },
                        siteName = site.ifBlank { "Obra" },
                        wallCount = walls,
                        widthM = widthText.replace(',', '.').toFloatOrNull() ?: 5f,
                        depthM = depthText.replace(',', '.').toFloatOrNull() ?: 7f,
                        wallHeightM = heightText.replace(',', '.').toFloatOrNull() ?: 2.5f,
                        defaultMaterialId = materials.firstOrNull()?.id ?: 1L,
                    )
                )
            }) { Text("Guardar Box") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
