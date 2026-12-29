package com.acopioscan.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acopioscan.app.ar.OfflineLocationHelper
import com.acopioscan.app.data.AcopioDatabase
import com.acopioscan.app.data.AggregateMaterial
import com.acopioscan.app.data.RecommendedToolUi
import com.acopioscan.app.data.StockpileMeasurementRecord
import com.acopioscan.app.data.StockpileTypeUi
import com.acopioscan.app.data.VolumeSolveUi
import com.acopioscan.app.export.ReportExporter
import com.acopioscan.app.ui.components.CrossSectionProfileView
import com.acopioscan.app.ui.components.InteractiveTinMeshViewer
import com.acopioscan.app.ui.components.TopographicHeatmapView
import com.acopioscan.app.ui.theme.AcopioColors
import kotlin.math.abs

data class PendingReviewMeasurement(
    val solve: VolumeSolveUi,
    val stockpileType: StockpileTypeUi,
    val toolUsed: RecommendedToolUi,
    val defaultTitle: String,
    val defaultSite: String,
    val suggestedMaterialName: String,
    val bunkerBoxId: Long? = null,
    val photoPath: String? = null,
    val deviceSummary: String = "",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultReviewScreen(
    pending: PendingReviewMeasurement,
    materials: List<AggregateMaterial>,
    db: AcopioDatabase,
    onSavedAndClose: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val sessionTimestampMs = remember { System.currentTimeMillis() }
    var viewTab by remember { mutableIntStateOf(0) } // 0 = 3D TIN, 1 = Heatmap, 2 = Perfil
    var title by remember { mutableStateOf(pending.defaultTitle) }
    var siteName by remember { mutableStateOf(pending.defaultSite) }
    var notes by remember { mutableStateOf("") }

    val initialMat = remember(materials, pending.suggestedMaterialName) {
        materials.firstOrNull { it.name.equals(pending.suggestedMaterialName, ignoreCase = true) }
            ?: materials.firstOrNull()
            ?: AggregateMaterial(1L, "Arena gruesa / húmeda", 1.65f, 38f, 1.0f)
    }
    var selectedMat by remember { mutableStateOf(initialMat) }
    var matDropdownOpen by remember { mutableStateOf(false) }

    // Separated civil-engineering factors:
    // 1. moistureFactor (default 1.00x): adjusts weight for wet aggregate / settling above loose bulk density
    // 2. bulkingFactor (default material's swell factor >= 1.00x): converts loose volume -> bank/compacted volume
    var moistureFactor by remember { mutableFloatStateOf(1.00f) }
    var bulkingFactor by remember { mutableFloatStateOf(initialMat.defaultBulkingFactor.coerceAtLeast(1.0f)) }

    var savedRecordId by remember { mutableLongStateOf(0L) }
    var cachedHeatmapPath by remember { mutableStateOf<String?>(null) }
    var statusFeedback by remember { mutableStateOf<String?>(null) }

    val solve = pending.solve
    val weightTons = solve.volumeM3 * selectedMat.densityTnPerM3 * moistureFactor
    val bankVolM3 = solve.volumeM3 / bulkingFactor.coerceAtLeast(0.5f)
    val bateas22 = solve.volumeM3 / 22.0f
    val trucks8 = solve.volumeM3 / 8.0f

    // Query previous volume BEFORE first upsert so editing & re-saving doesn't compare against itself
    val previousVol = remember(pending.bunkerBoxId, pending.defaultTitle) {
        db.findPreviousVolume(pending.bunkerBoxId, pending.defaultTitle)
    }

    fun persistCurrentRecord(): StockpileMeasurementRecord {
        if (cachedHeatmapPath == null && solve.valid && solve.triangleCount > 0) {
            cachedHeatmapPath = ReportExporter.saveHeatmapSnapshotPng(context, solve, sessionTimestampMs)
        }
        val gps = OfflineLocationHelper.getLastKnownGps(context)
        val draft = StockpileMeasurementRecord(
            id = savedRecordId,
            timestampMs = sessionTimestampMs,
            title = title.ifBlank { "Acopio sin nombre" },
            siteName = siteName.ifBlank { "Obra / Playón" },
            bunkerBoxId = pending.bunkerBoxId,
            stockpileType = pending.stockpileType,
            toolUsed = pending.toolUsed,
            materialName = selectedMat.name,
            densityTnPerM3 = selectedMat.densityTnPerM3,
            moistureCorrectionFactor = moistureFactor,
            bulkingFactor = bulkingFactor,
            volumeM3 = solve.volumeM3,
            volumeMinM3 = solve.volumeMinM3,
            volumeMaxM3 = solve.volumeMaxM3,
            uncertaintyPct = solve.uncertaintyPct,
            weightTons = weightTons,
            baseAreaM2 = solve.baseAreaM2,
            perimeterM = solve.perimeterM,
            maxHeightM = solve.maxHeightM,
            coveragePct = solve.coveragePct,
            closureDriftM = solve.closureDriftM,
            baseSlopeDeg = solve.baseSlopeDeg,
            latitude = gps?.first,
            longitude = gps?.second,
            photoPath = pending.photoPath,
            heatmapPath = cachedHeatmapPath,
            notes = notes,
            deviceSummary = pending.deviceSummary,
            previousVolumeM3 = previousVol,
        )
        val id = db.upsertMeasurement(draft)
        savedRecordId = id
        return draft.copy(id = id)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Revisión 3D y Cubicación", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${pending.stockpileType.displayName} · ${pending.toolUsed.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Primary Volume, Bank Volume, Truck Loads & Tonnage KPI card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column {
                        Text(
                            "VOLUMEN SUELTO (ACOPIO)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "${"%.2f".format(solve.volumeM3)} m³",
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "Rango: ${"%.1f".format(solve.volumeMinM3)} – ${"%.1f".format(solve.volumeMaxM3)} m³ (±${"%.1f".format(solve.uncertaintyPct)}%)",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            "PESO ESTIMADO",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "${"%.1f".format(weightTons)} tn",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            "${"%.2f".format(selectedMat.densityTnPerM3)} tn/m³ × hum ${"%.2f".format(moistureFactor)}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Vol. en banco (esp. ${"%.2f".format(bulkingFactor)}×): ${"%.2f".format(bankVolM3)} m³",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "≈ ${"%.1f".format(bateas22)} bateas (22m³) · ${"%.1f".format(trucks8)} volc. (8m³)",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (previousVol != null) {
                    val dv = solve.volumeM3 - previousVol
                    val dt = dv * selectedMat.densityTnPerM3 * moistureFactor
                    val sign = if (dv >= 0f) "+" else "-"
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (dv >= 0f) AcopioColors.SignalEmerald.copy(alpha = 0.16f)
                                else AcopioColors.SolarAmber.copy(alpha = 0.16f),
                                RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Variación vs medición previa: $sign${"%.1f".format(abs(dv))} m³ ($sign${"%.1f".format(abs(dt))} tn)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Visual verification tabs (3D TIN / Heatmap / Cross-section)
        if (solve.triangleCount > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = viewTab == 0, onClick = { viewTab = 0 }, label = { Text("Malla 3D TIN") })
                FilterChip(selected = viewTab == 1, onClick = { viewTab = 1 }, label = { Text("Topográfico") })
                FilterChip(selected = viewTab == 2, onClick = { viewTab = 2 }, label = { Text("Perfil") })
            }

            when (viewTab) {
                0 -> InteractiveTinMeshViewer(
                    solve = solve,
                    modifier = Modifier.fillMaxWidth().height(235.dp),
                )
                1 -> TopographicHeatmapView(
                    solve = solve,
                    modifier = Modifier.fillMaxWidth().height(235.dp),
                )
                else -> CrossSectionProfileView(
                    solve = solve,
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                )
            }
        }

        // Quality & topographic metrics strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricChip(Modifier.weight(1f), "Área Base", "${"%.1f".format(solve.baseAreaM2)} m²")
            MetricChip(Modifier.weight(1f), "Altura Máx", "${"%.2f".format(solve.maxHeightM)} m")
            MetricChip(Modifier.weight(1f), "Cobertura", "${"%.0f".format(solve.coveragePct)}%")
            MetricChip(Modifier.weight(1f), "Cierre", "${"%.2f".format(solve.closureDriftM)} m")
        }

        // Material selector, moisture weight factor & swell/bulking factor
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ExposedDropdownMenuBox(
                    expanded = matDropdownOpen,
                    onExpandedChange = { matDropdownOpen = !matDropdownOpen },
                ) {
                    OutlinedTextField(
                        value = "${selectedMat.name} (${selectedMat.densityTnPerM3} tn/m³)",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Árido / Material (densidad aparente suelta)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = matDropdownOpen) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = matDropdownOpen,
                        onDismissRequest = { matDropdownOpen = false },
                    ) {
                        materials.forEach { m ->
                            DropdownMenuItem(
                                text = {
                                    Text("${m.name} — ${m.densityTnPerM3} tn/m³ · esp. ${"%.2f".format(m.defaultBulkingFactor)}×")
                                },
                                onClick = {
                                    selectedMat = m
                                    moistureFactor = 1.00f
                                    bulkingFactor = m.defaultBulkingFactor.coerceAtLeast(1.0f)
                                    matDropdownOpen = false
                                }
                            )
                        }
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Factor humedad / asentamiento (peso tn)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("${"%.2f".format(moistureFactor)}×", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = moistureFactor,
                        onValueChange = { moistureFactor = it },
                        valueRange = 0.85f..1.25f,
                    )
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Factor esponjamiento (suelto ÷ banco)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("${"%.2f".format(bulkingFactor)}×", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                    }
                    Slider(
                        value = bulkingFactor,
                        onValueChange = { bulkingFactor = it },
                        valueRange = 1.00f..1.45f,
                    )
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Nombre del acopio / Box") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = siteName,
                    onValueChange = { siteName = it },
                    label = { Text("Obra / Playón / Corralón") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Observaciones (opcional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        statusFeedback?.let { msg ->
            Text(
                text = msg,
                color = AcopioColors.SignalEmerald,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            )
        }

        // Action buttons: Upsert (never duplicates) + PDF WhatsApp + CSV Excel
        Button(
            onClick = {
                val rec = persistCurrentRecord()
                statusFeedback = "Medición guardada offline (#${rec.id})."
                onSavedAndClose()
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Default.Check, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Guardar Medición en Historial", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val rec = persistCurrentRecord()
                    val pdf = ReportExporter.generatePdfReport(context, rec, solve)
                    statusFeedback = "PDF generado (#${rec.id}): ${pdf.name}"
                    ReportExporter.shareFile(context, pdf, "application/pdf", "Compartir Certificado PDF")
                },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("PDF WhatsApp")
            }
            OutlinedButton(
                onClick = {
                    val rec = persistCurrentRecord()
                    val csv = ReportExporter.exportHistoryCsv(context, listOf(rec))
                    statusFeedback = "CSV generado (#${rec.id}): ${csv.name}"
                    ReportExporter.shareFile(context, csv, "text/csv", "Compartir CSV Excel")
                },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(),
            ) {
                Icon(Icons.Default.Share, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("CSV Excel")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun MetricChip(modifier: Modifier, label: String, value: String) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}
