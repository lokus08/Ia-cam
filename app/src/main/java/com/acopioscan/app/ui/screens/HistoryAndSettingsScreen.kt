package com.acopioscan.app.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acopioscan.app.bridge.NativeGeometryBridge
import com.acopioscan.app.data.AggregateMaterial
import com.acopioscan.app.data.DeviceHardwareProfile
import com.acopioscan.app.data.StockpileMeasurementRecord
import com.acopioscan.app.export.ReportExporter
import com.acopioscan.app.ui.theme.AcopioColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cbrt

@Composable
fun HistoryAndSettingsScreen(
    records: List<StockpileMeasurementRecord>,
    materials: List<AggregateMaterial>,
    hardwareProfile: DeviceHardwareProfile,
    deviceScaleCalibration: Float,
    onDeleteRecord: (Long) -> Unit,
    onUpsertMaterial: (AggregateMaterial) -> Unit,
    onDeleteMaterial: (Long) -> Unit,
    onUpdateScaleCalibration: (Float) -> Unit,
) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) } // 0 = Historial, 1 = Materiales, 2 = Calibración
    var editingMaterial by remember { mutableStateOf<AggregateMaterial?>(null) }
    var showMaterialDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Historial (${records.size})") })
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Áridos") })
            FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Calibración") })
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (tab) {
                0 -> HistoryTabContent(
                    records = records,
                    onDeleteRecord = onDeleteRecord,
                    onExportAllCsv = {
                        if (records.isNotEmpty()) {
                            val f = ReportExporter.exportHistoryCsv(context, records)
                            ReportExporter.shareFile(context, f, "text/csv", "Exportar Historial CSV Excel")
                        }
                    },
                    onShareSinglePdf = { rec ->
                        val f = ReportExporter.generatePdfReport(context, rec, null)
                        ReportExporter.shareFile(context, f, "application/pdf", "Compartir Certificado PDF")
                    },
                )
                1 -> MaterialsTabContent(
                    materials = materials,
                    onAddClick = {
                        editingMaterial = null
                        showMaterialDialog = true
                    },
                    onEditClick = { mat ->
                        editingMaterial = mat
                        showMaterialDialog = true
                    },
                    onDeleteMaterial = onDeleteMaterial,
                )
                else -> CalibrationAndHardwareTab(
                    hardwareProfile = hardwareProfile,
                    currentScale = deviceScaleCalibration,
                    onUpdateScale = onUpdateScaleCalibration,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showMaterialDialog) {
        EditOrAddMaterialDialog(
            initial = editingMaterial,
            onDismiss = { showMaterialDialog = false },
            onSave = {
                onUpsertMaterial(it)
                showMaterialDialog = false
            }
        )
    }
}

@Composable
private fun HistoryTabContent(
    records: List<StockpileMeasurementRecord>,
    onDeleteRecord: (Long) -> Unit,
    onExportAllCsv: () -> Unit,
    onShareSinglePdf: (StockpileMeasurementRecord) -> Unit,
) {
    val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }
    val totalM3 = records.sumOf { it.volumeM3.toDouble() }
    val totalBankM3 = records.sumOf { it.bankVolumeM3.toDouble() }
    val totalTn = records.sumOf { it.weightTons.toDouble() }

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
                Text("TOTAL ACUMULADO", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "${"%.1f".format(totalM3)} m³ · ${"%.1f".format(totalTn)} tn",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "Volumen en banco equiv.: ${"%.1f".format(totalBankM3)} m³",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onExportAllCsv, enabled = records.isNotEmpty()) {
                Icon(Icons.Default.Share, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("CSV Excel")
            }
        }
    }

    if (records.isEmpty()) {
        Text(
            "Aún no hay mediciones guardadas. Usá el Escáner 3D, Boxes o Geométrico para registrar tu primer acopio.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
    }

    records.forEach { rec ->
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rec.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${dateFmt.format(Date(rec.timestampMs))} · ${rec.siteName}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row {
                        IconButton(onClick = { onShareSinglePdf(rec) }) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = "PDF", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { onDeleteRecord(rec.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Eliminar")
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${"%.2f".format(rec.volumeM3)} m³ (±${"%.1f".format(rec.uncertaintyPct)}%)",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "${"%.1f".format(rec.weightTons)} tn · ${rec.materialName}",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Text(
                    "Banco: ${"%.1f".format(rec.bankVolumeM3)} m³ · ≈ ${"%.1f".format(rec.bateas22m3)} bateas (22m³)",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                rec.formattedDelta()?.let { delta ->
                    Box(
                        modifier = Modifier
                            .background(AcopioColors.TechCyan.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text("Δ vs anterior: $delta", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialsTabContent(
    materials: List<AggregateMaterial>,
    onAddClick: () -> Unit,
    onEditClick: (AggregateMaterial) -> Unit,
    onDeleteMaterial: (Long) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Catálogo de Áridos (Editable)", style = MaterialTheme.typography.titleMedium)
            Text("Tocá cualquier árido para ajustar su densidad de laboratorio", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button(onClick = onAddClick) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text("Agregar")
        }
    }

    materials.forEach { m ->
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onEditClick(m) },
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(m.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        "Densidad suelta: ${"%.2f".format(m.densityTnPerM3)} tn/m³ · Reposo: ${m.reposeAngleDeg.toInt()}° · Esponj.: ${"%.2f".format(m.defaultBulkingFactor)}×",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onEditClick(m) }) {
                    Icon(Icons.Default.Edit, contentDescription = "Editar")
                }
                if (m.isCustom) {
                    IconButton(onClick = { onDeleteMaterial(m.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Eliminar")
                    }
                }
            }
        }
    }
}

@Composable
private fun CalibrationAndHardwareTab(
    hardwareProfile: DeviceHardwareProfile,
    currentScale: Float,
    onUpdateScale: (Float) -> Unit,
) {
    var knownVolText by remember { mutableStateOf("6.00") }
    var measuredVolText by remember { mutableStateOf("5.85") }
    var feedback by remember { mutableStateOf<String?>(null) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Diagnóstico de Hardware Offline (0% Internet)", style = MaterialTheme.typography.titleMedium)
            Text("Equipo: ${hardwareProfile.deviceModel}", fontSize = 13.sp)
            Text("Sistema: ${hardwareProfile.androidVersion}", fontSize = 13.sp)
            Text("Perfil activo: ${hardwareProfile.tierLabel}", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text("Motor C++20 TIN Delaunay: ${if (NativeGeometryBridge.isNativeLoaded) "Activo (arm64-v8a)" else "No cargado"}", fontSize = 12.sp)
            Text("ARCore 6DoF: ${if (hardwareProfile.arCoreAvailable) "Disponible" else "No disponible"} · Raw Depth: ${if (hardwareProfile.rawDepthSupported) "Sí (S25 Ultra)" else "No (Modo A31 DepthV2)"}", fontSize = 12.sp)
            Text("Modelos LiteRT offline: ADE20K INT8 (${if (hardwareProfile.ade20kLoaded) "OK" else "Falta"}) · Depth-Anything-V2 (${if (hardwareProfile.depthV2Loaded) "OK" else "Falta"})", fontSize = 12.sp)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Modo Referencia Patrón (Calibración de Escala)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Escaneá una caja de camión o volumen conocido (ej. 6.00 m³). AcopioScan ajusta el factor métrico lineal de este celular para eliminar sesgos de escala.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Factor métrico lineal activo: ${"%.4f".format(currentScale)}× (volumétrico ${(currentScale * currentScale * currentScale).let { "%.3f".format(it) }}×)",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = knownVolText,
                    onValueChange = { knownVolText = it },
                    label = { Text("Volumen real (m³)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = measuredVolText,
                    onValueChange = { measuredVolText = it },
                    label = { Text("Medido app (m³)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val realV = knownVolText.replace(',', '.').toDoubleOrNull() ?: 0.0
                        val measV = measuredVolText.replace(',', '.').toDoubleOrNull() ?: 0.0
                        if (realV > 0.1 && measV > 0.1) {
                            val newLinear = (currentScale * cbrt(realV / measV)).toFloat().coerceIn(0.85f, 1.18f)
                            onUpdateScale(newLinear)
                            feedback = "Calibración aplicada: factor lineal ${"%.4f".format(newLinear)}×"
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Aplicar Calibración")
                }
                OutlinedButton(
                    onClick = {
                        onUpdateScale(1.0f)
                        feedback = "Factor restablecido a 1.0000×"
                    }
                ) {
                    Text("Reset 1.0×")
                }
            }
            feedback?.let { Text(it, color = AcopioColors.SignalEmerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun EditOrAddMaterialDialog(
    initial: AggregateMaterial?,
    onDismiss: () -> Unit,
    onSave: (AggregateMaterial) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var densityText by remember { mutableStateOf(initial?.densityTnPerM3?.toString() ?: "1.55") }
    var reposeText by remember { mutableStateOf(initial?.reposeAngleDeg?.toInt()?.toString() ?: "36") }
    var bulkingText by remember { mutableStateOf(initial?.defaultBulkingFactor?.toString() ?: "1.00") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Agregar Árido / Material" else "Editar Árido") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nombre (ej. Arena Paraná)") }, singleLine = true)
                OutlinedTextField(value = densityText, onValueChange = { densityText = it }, label = { Text("Densidad aparente suelta (tn/m³)") }, singleLine = true)
                OutlinedTextField(value = reposeText, onValueChange = { reposeText = it }, label = { Text("Ángulo de reposo (°)") }, singleLine = true)
                OutlinedTextField(value = bulkingText, onValueChange = { bulkingText = it }, label = { Text("Factor esponjamiento (≥ 1.00)") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            AggregateMaterial(
                                id = initial?.id ?: 0L,
                                name = name.trim(),
                                densityTnPerM3 = densityText.replace(',', '.').toFloatOrNull() ?: 1.55f,
                                reposeAngleDeg = reposeText.replace(',', '.').toFloatOrNull() ?: 36f,
                                defaultBulkingFactor = (bulkingText.replace(',', '.').toFloatOrNull() ?: 1.0f).coerceAtLeast(1.0f),
                                colorHex = initial?.colorHex ?: 0xFFD4A359,
                                isCustom = initial?.isCustom ?: true,
                            )
                        )
                    }
                }
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
