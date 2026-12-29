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
 * - Native Android PdfDocument A4 report with elevation heatmap, cross-section profile,
 *   site photo, metric uncertainty range, GPS coordinates, and historical delta.
 * - Excel-ready CSV (semicolon delimiter for LATAM/Argentina Excel) shareable via WhatsApp/Email.
 */
object ReportExporter {

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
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
        return Bitmap.createScaledBitmap(bmp, sizePx, sizePx, true)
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
        val kpiRect = RectF(30f, 102f, 565f, 208f)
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
            textSize = 10.5f
        }

        canvas.drawText("ACOPÍO: ${record.title.uppercase()}", 44f, 122f, labelPaint)
        canvas.drawText("${"%.2f".format(record.volumeM3)} m³", 44f, 156f, bigNumPaint)
        canvas.drawText(
            "Rango: ${"%.1f".format(record.volumeMinM3)} – ${"%.1f".format(record.volumeMaxM3)} m³ (±${"%.1f".format(record.uncertaintyPct)}%)",
            44f, 175f, bodyPaint
        )

        canvas.drawText("PESO ESTIMADO (${record.materialName})", 300f, 122f, labelPaint)
        canvas.drawText("${"%.2f".format(record.weightTons)} tn", 300f, 156f, bigNumPaint)
        canvas.drawText(
            "Densidad: ${"%.2f".format(record.densityTnPerM3)} tn/m³ · Factor hum/comp: ${"%.2f".format(record.moistureCorrectionFactor)}",
            300f, 175f, bodyPaint
        )
        record.formattedDelta()?.let { delta ->
            val deltaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 122, 153)
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText("Variación vs medición previa: $delta", 44f, 196f, deltaPaint)
        }

        // Technical metrics table
        var y = 232f
        canvas.drawText("PARÁMETROS TOPOGRÁFICOS Y CALIDAD DE ESCANEO", 30f, y, labelPaint)
        y += 16f
        val rows = listOf(
            "Tipo detectado: ${record.stockpileType.displayName}" to "Área de base: ${"%.2f".format(record.baseAreaM2)} m²",
            "Perímetro base: ${"%.2f".format(record.perimeterM)} m" to "Altura máxima: ${"%.2f".format(record.maxHeightM)} m",
            "Pendiente plano base: ${"%.1f".format(record.baseSlopeDeg)}°" to "Cobertura real 3D: ${"%.0f".format(record.coveragePct)}%",
            "Error cierre Bowditch: ${"%.2f".format(record.closureDriftM)} m" to
                (if (record.latitude != null && record.longitude != null) {
                    "GPS: ${"%.5f".format(record.latitude)}, ${"%.5f".format(record.longitude)}"
                } else {
                    "GPS: Sin señal / Offline"
                })
        )
        for ((left, right) in rows) {
            canvas.drawText(left, 34f, y, bodyPaint)
            canvas.drawText(right, 310f, y, bodyPaint)
            y += 17f
        }

        // Visual plots: Topographic Elevation Heatmap (left) + Site Photo or Cross-Section (right)
        y += 12f
        val plotTop = y
        if (solve != null && solve.valid) {
            canvas.drawText("MAPA TOPOGRÁFICO DE ELEVACIONES (TIN DELAUNAY)", 30f, plotTop, labelPaint)
            val heatBmp = buildTopographicHeatmapBitmap(solve, 230)
            canvas.drawBitmap(heatBmp, 30f, plotTop + 8f, null)
            canvas.drawRect(30f, plotTop + 8f, 260f, plotTop + 238f, cardBorder)
            heatBmp.recycle()

            // Cross-section profile chart on right
            canvas.drawText("PERFIL TRANSVERSAL DE ALTURA (m)", 295f, plotTop, labelPaint)
            val chartRect = RectF(295f, plotTop + 8f, 565f, plotTop + 140f)
            drawCrossSectionChart(canvas, chartRect, solve)
        }

        // Optional site photo below profile chart
        val photoFile = record.photoPath?.let { File(it) }
        if (photoFile != null && photoFile.exists()) {
            val photoBmp = BitmapFactory.decodeFile(photoFile.absolutePath)
            if (photoBmp != null) {
                val dest = Rect(295, (plotTop + 152f).toInt(), 565, (plotTop + 312f).toInt())
                canvas.drawBitmap(photoBmp, null, dest, null)
                canvas.drawRect(RectF(dest), cardBorder)
                photoBmp.recycle()
            }
        }

        // Notes & footer
        val notesY = plotTop + 335f
        if (record.notes.isNotBlank()) {
            canvas.drawText("OBSERVACIONES DE OBRA:", 30f, notesY, labelPaint)
            canvas.drawText(record.notes.take(120), 30f, notesY + 16f, bodyPaint)
        }

        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(120, 134, 152)
            textSize = 8.5f
        }
        canvas.drawText(
            "Generado 100% offline con AcopioScan 3D (TIN Delaunay C++20 + Cierre Bowditch + LiteRT). Los valores de peso dependen de la densidad real y humedad del árido.",
            30f, 816f, footPaint
        )

        doc.finishPage(page)
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
        return outFile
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
        canvas.drawText("Máx: ${"%.2f".format(solve.maxHeightM)} m", rect.left + 8f, rect.top + 14f, txt)
    }

    fun exportHistoryCsv(context: Context, records: List<StockpileMeasurementRecord>): File {
        val reportsDir = File(context.filesDir, "reports").apply { mkdirs() }
        val outFile = File(reportsDir, "AcopioScan_Historial_${fileFmt.format(Date())}.csv")
        val sb = StringBuilder()
        // UTF-8 BOM + semicolon delimiter so Excel Argentina opens columns directly without encoding issues
        sb.append('\uFEFF')
        sb.appendLine(
            "Fecha;Acopio;Obra_Sitio;Tipo;Herramienta;Material;Volumen_m3;Vol_Min_m3;Vol_Max_m3;Margen_Pct;Densidad_tn_m3;Factor_Hum_Comp;Peso_Toneladas;Delta_m3;Area_Base_m2;Perimetro_m;Altura_Max_m;Pendiente_Base_Deg;Cobertura_3D_Pct;Error_Bowditch_m;Latitud;Longitud;Notas"
        )
        for (r in records) {
            fun esc(s: String) = s.replace(";", ",").replace("\n", " ")
            sb.appendLine(
                listOf(
                    dateFmt.format(Date(r.timestampMs)),
                    esc(r.title),
                    esc(r.siteName),
                    esc(r.stockpileType.displayName),
                    esc(r.toolUsed.title),
                    esc(r.materialName),
                    "%.2f".format(Locale.US, r.volumeM3),
                    "%.2f".format(Locale.US, r.volumeMinM3),
                    "%.2f".format(Locale.US, r.volumeMaxM3),
                    "%.1f".format(Locale.US, r.uncertaintyPct),
                    "%.2f".format(Locale.US, r.densityTnPerM3),
                    "%.2f".format(Locale.US, r.moistureCorrectionFactor),
                    "%.2f".format(Locale.US, r.weightTons),
                    r.deltaVolumeM3?.let { "%.2f".format(Locale.US, it) } ?: "",
                    "%.2f".format(Locale.US, r.baseAreaM2),
                    "%.2f".format(Locale.US, r.perimeterM),
                    "%.2f".format(Locale.US, r.maxHeightM),
                    "%.1f".format(Locale.US, r.baseSlopeDeg),
                    "%.0f".format(Locale.US, r.coveragePct),
                    "%.2f".format(Locale.US, r.closureDriftM),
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
