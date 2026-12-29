package com.acopioscan.app.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.acopioscan.app.data.StockpileMeasurementRecord
import com.acopioscan.app.data.VolumeSolveUi
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 100% Offline Field Report Generator ($0):
 * - Native Android PdfDocument A4 report with elevation heatmap (live or persisted PNG),
 *   cross-section profile (or schematic talud diagram for geometric/history re-exports),
 *   loose vs bank volume, truck load equivalents, site photo, GPS, and historical delta.
 * - Native Excel Argentina/LATAM CSV (UTF-8 BOM + `;` column delimiter + `,` decimal separator
 *   so Excel opens numeric columns directly for `=SUMA(...)` without turning `12.10` into dates!).
 */
object ReportExporter {

    private val arLocale: Locale = Locale.forLanguageTag("es-AR")
    private val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", arLocale)
    private val fileFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun buildTopographicHeatmapBitmap(solve: VolumeSolveUi, sizePx: Int = 256): Bitmap {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(64 * 64)
        val maxH = solve.maxHeightM.coerceAtLeast(0.2f)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                val h = solve.heatmap64x64[y * 64 + x]
                pixels[(63 - y) * 64 + x] = if (h < 0f) {
                    Color.rgb(16, 22, 32)
                } else {
                    elevationColor((h / maxH).coerceIn(0f, 1f))
                }
            }
        }
        bmp.setPixels(pixels, 0, 64, 0, 0, 64, 64)
        val scaled = Bitmap.createScaledBitmap(bmp, sizePx, sizePx, true)
        if (scaled !== bmp) bmp.recycle()
        return scaled
    }

    /** Persists the 256x256 topographic heatmap PNG so re-exporting PDFs from Historial retains the 3D map. */
    fun saveHeatmapSnapshotPng(context: Context, solve: VolumeSolveUi, timestampMs: Long): String? {
        if (!solve.valid || solve.triangleCount <= 0) return null
        return runCatching {
            val dir = File(context.filesDir, "heatmaps").apply { mkdirs() }
            val outFile = File(dir, "heatmap_$timestampMs.png")
            val bmp = buildTopographicHeatmapBitmap(solve, 256)
            FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            bmp.recycle()
            outFile.absolutePath
        }.getOrNull()
    }

    fun elevationColor(t: Float): Int {
        return when {
            t < 0.25f -> lerpColor(Color.rgb(18, 65, 115), Color.rgb(0, 185, 212), t / 0.25f)
            t < 0.55f -> lerpColor(Color.rgb(0, 185, 212), Color.rgb(32, 204, 118), (t - 0.25f) / 0.30f)
            t < 0.82f -> lerpColor(Color.rgb(32, 204, 118), Color.rgb(255, 184, 0), (t - 0.55f) / 0.27f)
            else -> lerpColor(Color.rgb(255, 184, 0), Color.rgb(235, 64, 52), (t - 0.82f) / 0.18f)
        }
    }

    private fun lerpColor(c0: Int, c1: Int, f: Float): Int {
        val u = f.coerceIn(0f, 1f)
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * u).toInt()
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * u).toInt()
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * u).toInt()
        return Color.rgb(r, g, b)
    }

    fun generatePdfReport(
        context: Context,
        record: StockpileMeasurementRecord,
        solve: VolumeSolveUi?,
    ): File {
        val reportsDir = File(context.filesDir, "reports").apply { mkdirs() }
        val safeTitle = record.title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24)
        val outFile = File(reportsDir, "AcopioScan_${safeTitle}_${fileFmt.format(Date(record.timestampMs))}.pdf")

        // A4 at 72 dpi: 595 x 842 pt
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        val bgPaint = Paint().apply { color = Color.WHITE }
        canvas.drawRect(0f, 0f, 595f, 842f, bgPaint)

        // Header banner
        val bannerPaint = Paint().apply { color = Color.rgb(11, 20, 34) }
        canvas.drawRect(0f, 0f, 595f, 86f, bannerPaint)
        val accentPaint = Paint().apply { color = Color.rgb(255, 179, 0) }
        canvas.drawRect(0f, 82f, 595f, 86f, accentPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(190, 205, 224)
            textSize = 10.5f
        }
        canvas.drawText("AcopioScan 3D — Certificado de Cubicación", 30f, 36f, titlePaint)
        canvas.drawText(
            "Fecha: ${dateFmt.format(Date(record.timestampMs))}   ·   Obra/Sitio: ${record.siteName}",
            30f, 56f, subPaint
        )
        canvas.drawText(
            "Motor: ${record.toolUsed.title}   ·   ${record.deviceSummary}",
            30f, 72f, subPaint
        )

        // Primary volume & tonnage KPI card
        val cardBg = Paint().apply { color = Color.rgb(244, 247, 251) }
        val cardBorder = Paint().apply {
            color = Color.rgb(208, 217, 229)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val kpiRect = RectF(30f, 100f, 565f, 222f)
        canvas.drawRoundRect(kpiRect, 8f, 8f, cardBg)
        canvas.drawRoundRect(kpiRect, 8f, 8f, cardBorder)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(75, 92, 114)
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bigNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(11, 20, 34)
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 41, 59)
            textSize = 10.2f
        }

        canvas.drawText("ACOPIO: ${record.title.uppercase()}", 44f, 120f, labelPaint)
        canvas.drawText("${"%.2f".format(arLocale, record.volumeM3)} m³ (suelto)", 44f, 152f, bigNumPaint)
        canvas.drawText(
            "Rango: ${"%.1f".format(arLocale, record.volumeMinM3)} – ${"%.1f".format(arLocale, record.volumeMaxM3)} m³ (±${"%.1f".format(arLocale, record.uncertaintyPct)}%)",
            44f, 170f, bodyPaint
        )
        canvas.drawText(
            "Vol. en banco (esp. ${"%.2f".format(arLocale, record.bulkingFactor)}×): ${"%.2f".format(arLocale, record.bankVolumeM3)} m³  ·  ≈ ${"%.1f".format(arLocale, record.bateas22m3)} bateas (22 m³)",
            44f, 187f, bodyPaint
        )

        canvas.drawText("PESO ESTIMADO (${record.materialName})", 318f, 120f, labelPaint)
        canvas.drawText("${"%.2f".format(arLocale, record.weightTons)} tn", 318f, 152f, bigNumPaint)
        canvas.drawText(
            "Densidad suelta: ${"%.2f".format(arLocale, record.densityTnPerM3)} tn/m³ · Hum/Comp: ${"%.2f".format(arLocale, record.moistureCorrectionFactor)}×",
            318f, 170f, bodyPaint
        )
        canvas.drawText(
            "Equivalente: ≈ ${"%.1f".format(arLocale, record.trucks8m3)} volcadores (8 m³)",
            318f, 187f, bodyPaint
        )

        record.formattedDelta()?.let { delta ->
            val deltaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 122, 153)
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText("Variación vs medición previa: $delta", 44f, 208f, deltaPaint)
        }

        // Technical metrics table
        var y = 246f
        canvas.drawText("PARÁMETROS TOPOGRÁFICOS Y CALIDAD DE ESCANEO", 30f, y, labelPaint)
        y += 16f
        val rows = listOf(
            "Tipo detectado: ${record.stockpileType.displayName}" to "Área de base: ${"%.2f".format(arLocale, record.baseAreaM2)} m²",
            "Perímetro base: ${"%.2f".format(arLocale, record.perimeterM)} m" to "Altura máxima: ${"%.2f".format(arLocale, record.maxHeightM)} m",
            "Pendiente plano base: ${"%.1f".format(arLocale, record.baseSlopeDeg)}°" to "Cobertura real 3D: ${"%.0f".format(arLocale, record.coveragePct)}%",
            "Error cierre Bowditch: ${"%.2f".format(arLocale, record.closureDriftM)} m" to
                (if (record.latitude != null && record.longitude != null) {
                    "GPS: ${"%.5f".format(Locale.US, record.latitude)}, ${"%.5f".format(Locale.US, record.longitude)}"
                } else {
                    "GPS: Sin señal / Offline"
                })
        )
        for ((left, right) in rows) {
            canvas.drawText(left, 34f, y, bodyPaint)
            canvas.drawText(right, 310f, y, bodyPaint)
            y += 17f
        }

        // Visual plots: Topographic Elevation Heatmap (live solve OR persisted PNG OR schematic) + Cross-section
        y += 10f
        val plotTop = y
        val savedHeatFile = record.heatmapPath?.let { File(it) }

        if (solve != null && solve.valid && solve.triangleCount > 0) {
            canvas.drawText("MAPA TOPOGRÁFICO DE ELEVACIONES (TIN DELAUNAY)", 30f, plotTop, labelPaint)
            val heatBmp = buildTopographicHeatmapBitmap(solve, 230)
            canvas.drawBitmap(heatBmp, 30f, plotTop + 8f, null)
            canvas.drawRect(30f, plotTop + 8f, 260f, plotTop + 238f, cardBorder)
            heatBmp.recycle()

            canvas.drawText("PERFIL TRANSVERSAL DE ALTURA (m)", 295f, plotTop, labelPaint)
            val chartRect = RectF(295f, plotTop + 8f, 565f, plotTop + 140f)
            drawCrossSectionChart(canvas, chartRect, solve)
        } else if (savedHeatFile != null && savedHeatFile.exists()) {
            canvas.drawText("MAPA TOPOGRÁFICO DE ELEVACIONES (TIN DELAUNAY)", 30f, plotTop, labelPaint)
            BitmapFactory.decodeFile(savedHeatFile.absolutePath)?.let { heatBmp ->
                val dest = Rect(30, (plotTop + 8f).toInt(), 260, (plotTop + 238f).toInt())
                canvas.drawBitmap(heatBmp, null, dest, null)
                canvas.drawRect(RectF(dest), cardBorder)
                heatBmp.recycle()
            }
            canvas.drawText("ESQUEMA DE ALTURA Y VOLUMEN", 295f, plotTop, labelPaint)
            drawSchematicProfile(canvas, RectF(295f, plotTop + 8f, 565f, plotTop + 140f), record)
        } else {
            canvas.drawText("ESQUEMA GEOMÉTRICO DE PERFIL Y TALUD", 30f, plotTop, labelPaint)
            drawSchematicProfile(canvas, RectF(30f, plotTop + 8f, 565f, plotTop + 145f), record)
        }

        // Optional site photo
        val photoFile = record.photoPath?.let { File(it) }
        if (photoFile != null && photoFile.exists()) {
            BitmapFactory.decodeFile(photoFile.absolutePath)?.let { photoBmp ->
                val dest = Rect(295, (plotTop + 152f).toInt(), 565, (plotTop + 312f).toInt())
                canvas.drawBitmap(photoBmp, null, dest, null)
                canvas.drawRect(RectF(dest), cardBorder)
                photoBmp.recycle()
            }
        }

        // Notes & footer
        val notesY = plotTop + 332f
        if (record.notes.isNotBlank()) {
            canvas.drawText("OBSERVACIONES DE OBRA:", 30f, notesY, labelPaint)
            canvas.drawText(record.notes.take(120), 30f, notesY + 16f, bodyPaint)
        }

        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(120, 134, 152)
            textSize = 8.5f
        }
        canvas.drawText(
            "Generado 100% offline con AcopioScan 3D (TIN Delaunay C++20 + Cierre Bowditch + LiteRT). Peso calculado con densidad aparente suelta y factor de humedad.",
            30f, 816f, footPaint
        )

        doc.finishPage(page)
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
        return outFile
    }

    private fun drawSchematicProfile(canvas: Canvas, rect: RectF, record: StockpileMeasurementRecord) {
        val bg = Paint().apply { color = Color.rgb(16, 22, 32) }
        canvas.drawRoundRect(rect, 6f, 6f, bg)

        val pad = 18f
        val baseLeft = rect.left + pad
        val baseRight = rect.right - pad
        val baseY = rect.bottom - pad
        val peakY = rect.top + 28f
        val midX = 0.5f * (baseLeft + baseRight)
        val crownHalfW = (baseRight - baseLeft) * 0.14f

        val fillPath = Path().apply {
            moveTo(baseLeft, baseY)
            lineTo(midX - crownHalfW, peakY)
            lineTo(midX + crownHalfW, peakY)
            lineTo(baseRight, baseY)
            close()
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 0, 229, 255)
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(255, 179, 0)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(fillPath, strokePaint)

        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.5f
        }
        canvas.drawText(
            "H máx: ${"%.2f".format(arLocale, record.maxHeightM)} m   ·   Área base: ${"%.1f".format(arLocale, record.baseAreaM2)} m²   ·   Vol: ${"%.2f".format(arLocale, record.volumeM3)} m³",
            rect.left + 12f,
            rect.top + 16f,
            txt
        )
    }

    private fun drawCrossSectionChart(canvas: Canvas, rect: RectF, solve: VolumeSolveUi) {
        val bg = Paint().apply { color = Color.rgb(16, 22, 32) }
        canvas.drawRoundRect(rect, 6f, 6f, bg)

        val maxH = solve.maxHeightM.coerceAtLeast(0.5f)
        val pad = 14f
        val plotW = rect.width() - pad * 2
        val plotH = rect.height() - pad * 2

        val fillPath = Path()
        val strokePath = Path()
        val n = solve.crossSection64.size
        fillPath.moveTo(rect.left + pad, rect.bottom - pad)
        for (i in 0 until n) {
            val x = rect.left + pad + (i.toFloat() / (n - 1)) * plotW
            val y = rect.bottom - pad - (solve.crossSection64[i] / maxH).coerceIn(0f, 1f) * plotH
            if (i == 0) strokePath.moveTo(x, y) else strokePath.lineTo(x, y)
            fillPath.lineTo(x, y)
        }
        fillPath.lineTo(rect.right - pad, rect.bottom - pad)
        fillPath.close()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 255, 179, 0)
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(255, 179, 0)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(strokePath, strokePaint)

        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9f
        }
        canvas.drawText("Máx: ${"%.2f".format(arLocale, solve.maxHeightM)} m", rect.left + 8f, rect.top + 14f, txt)
    }

    /**
     * Generates a native Argentina/LATAM Excel CSV:
     * - UTF-8 BOM (`\uFEFF`) for accents (`m³`, `Árido`)
     * - Semicolon (`;`) column separator + Comma (`,`) decimal separator (`arLocale`)
     *   so Spanish/Argentine Excel parses numbers directly without date corruption (`12.10 -> 12-oct`).
     */
    fun exportHistoryCsv(context: Context, records: List<StockpileMeasurementRecord>): File {
        val reportsDir = File(context.filesDir, "reports").apply { mkdirs() }
        val outFile = File(reportsDir, "AcopioScan_Historial_${fileFmt.format(Date())}.csv")
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.appendLine(
            "Fecha;Acopio;Obra_Sitio;Tipo;Herramienta;Material;Vol_Suelto_m3;Vol_Banco_m3;Vol_Min_m3;Vol_Max_m3;Margen_Pct;Densidad_Suelta_tn_m3;Factor_Humedad;Factor_Esponjamiento;Peso_Toneladas;Bateas_22m3;Volcadores_8m3;Delta_m3;Area_Base_m2;Perimetro_m;Altura_Max_m;Pendiente_Base_Deg;Cobertura_3D_Pct;Error_Bowditch_m;Latitud;Longitud;Notas"
        )
        fun num(v: Float, dec: Int = 2): String = "%.${dec}f".format(arLocale, v)
        for (r in records) {
            fun esc(s: String) = s.replace(";", " - ").replace("\n", " ").replace("\r", " ")
            sb.appendLine(
                listOf(
                    dateFmt.format(Date(r.timestampMs)),
                    esc(r.title),
                    esc(r.siteName),
                    esc(r.stockpileType.displayName),
                    esc(r.toolUsed.title),
                    esc(r.materialName),
                    num(r.volumeM3),
                    num(r.bankVolumeM3),
                    num(r.volumeMinM3),
                    num(r.volumeMaxM3),
                    num(r.uncertaintyPct, 1),
                    num(r.densityTnPerM3),
                    num(r.moistureCorrectionFactor),
                    num(r.bulkingFactor),
                    num(r.weightTons),
                    num(r.bateas22m3, 1),
                    num(r.trucks8m3, 1),
                    r.deltaVolumeM3?.let { num(it) } ?: "",
                    num(r.baseAreaM2),
                    num(r.perimeterM),
                    num(r.maxHeightM),
                    num(r.baseSlopeDeg, 1),
                    num(r.coveragePct, 0),
                    num(r.closureDriftM),
                    // Keep GPS coordinates in standard dot format so Google Maps copy-paste works
                    r.latitude?.let { "%.6f".format(Locale.US, it) } ?: "",
                    r.longitude?.let { "%.6f".format(Locale.US, it) } ?: "",
                    esc(r.notes),
                ).joinToString(";")
            )
        }
        outFile.writeText(sb.toString(), Charsets.UTF_8)
        return outFile
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }
}
