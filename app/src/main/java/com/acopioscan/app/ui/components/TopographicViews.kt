package com.acopioscan.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.acopioscan.app.data.VolumeSolveUi
import com.acopioscan.app.ui.theme.AcopioColors
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

fun elevationComposeColor(normH: Float): Color {
    val t = normH.coerceIn(0f, 1f)
    return when {
        t < 0.25f -> lerpColor(Color(0xFF124173), Color(0xFF00B9D4), t / 0.25f)
        t < 0.55f -> lerpColor(Color(0xFF00B9D4), Color(0xFF20CC76), (t - 0.25f) / 0.30f)
        t < 0.82f -> lerpColor(Color(0xFF20CC76), Color(0xFFFFB800), (t - 0.55f) / 0.27f)
        else -> lerpColor(Color(0xFFFFB800), Color(0xFFEB4034), (t - 0.82f) / 0.18f)
    }
}

private fun lerpColor(a: Color, b: Color, f: Float): Color {
    val u = f.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * u,
        green = a.green + (b.green - a.green) * u,
        blue = a.blue + (b.blue - a.blue) * u,
        alpha = 1f,
    )
}

/**
 * Interactive 3D TIN Turntable Viewer: drag horizontally to orbit 360° and vertically to tilt pitch.
 * Renders painter-sorted elevation-shaded C++20 Delaunay triangles + wireframe edges at 60/120 Hz.
 */
@Composable
fun InteractiveTinMeshViewer(
    solve: VolumeSolveUi,
    modifier: Modifier = Modifier,
) {
    var yawDeg by remember { mutableFloatStateOf(38f) }
    var pitchDeg by remember { mutableFloatStateOf(34f) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0D1420))
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    yawDeg = (yawDeg + drag.x * 0.45f) % 360f
                    pitchDeg = (pitchDeg + drag.y * 0.35f).coerceIn(12f, 82f)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val verts = solve.meshVerticesXyz
            val tris = solve.meshTriangleIndices
            val vCount = verts.size / 3
            val tCount = tris.size / 3
            if (vCount < 3 || tCount < 1) return@Canvas

            val cx = 0.5f * (solve.minX + solve.maxX)
            val cy = 0.5f * (solve.minY + solve.maxY)
            val spanXY = max(0.5f, max(solve.maxX - solve.minX, solve.maxY - solve.minY))
            val maxH = solve.maxHeightM.coerceAtLeast(0.25f)
            val scale = (minOf(size.width, size.height) * 0.68f) / max(spanXY, maxH * 1.3f)

            val yaw = Math.toRadians(yawDeg.toDouble())
            val pitch = Math.toRadians(pitchDeg.toDouble())
            val cosY = cos(yaw).toFloat()
            val sinY = sin(yaw).toFloat()
            val cosP = cos(pitch).toFloat()
            val sinP = sin(pitch).toFloat()

            val projX = FloatArray(vCount)
            val projY = FloatArray(vCount)
            val projDepth = FloatArray(vCount)
            val vertH = FloatArray(vCount)

            val originX = size.width * 0.5f
            val originY = size.height * 0.60f

            for (i in 0 until vCount) {
                val lx = verts[i * 3] - cx
                val ly = verts[i * 3 + 1] - cy
                val lz = verts[i * 3 + 2]
                vertH[i] = lz

                // Rotate around vertical Z axis (yaw), then tilt around X (pitch)
                val rx = lx * cosY - ly * sinY
                val ry = lx * sinY + ly * cosY
                val screenX = originX + rx * scale
                val screenY = originY - (lz * cosP - ry * sinP) * scale
                val depth = ry * cosP + lz * sinP

                projX[i] = screenX
                projY[i] = screenY
                projDepth[i] = depth
            }

            // Sort triangles back-to-front (painter's algorithm)
            val order = Array(tCount) { t ->
                val i0 = tris[t * 3].coerceIn(0, vCount - 1)
                val i1 = tris[t * 3 + 1].coerceIn(0, vCount - 1)
                val i2 = tris[t * 3 + 2].coerceIn(0, vCount - 1)
                val avgD = (projDepth[i0] + projDepth[i1] + projDepth[i2]) / 3f
                t to avgD
            }
            order.sortBy { it.second }

            val wireColor = Color(0x88FFFFFF)
            for ((t, _) in order) {
                val i0 = tris[t * 3].coerceIn(0, vCount - 1)
                val i1 = tris[t * 3 + 1].coerceIn(0, vCount - 1)
                val i2 = tris[t * 3 + 2].coerceIn(0, vCount - 1)
                val avgH = (vertH[i0] + vertH[i1] + vertH[i2]) / 3f
                val fill = elevationComposeColor(avgH / maxH).copy(alpha = 0.88f)

                val path = Path().apply {
                    moveTo(projX[i0], projY[i0])
                    lineTo(projX[i1], projY[i1])
                    lineTo(projX[i2], projY[i2])
                    close()
                }
                drawPath(path = path, color = fill)
                drawPath(path = path, color = wireColor, style = Stroke(width = 1.1f))
            }
        }

        Text(
            text = "Arrastrá para rotar malla 3D TIN (${solve.triangleCount} triángulos)",
            color = Color(0xCCFFFFFF),
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(8.dp)
                .background(Color(0x990A0F18), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun TopographicHeatmapView(
    solve: VolumeSolveUi,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0D1420))
            .padding(10.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val cellW = size.width / 64f
            val cellH = size.height / 64f
            val maxH = solve.maxHeightM.coerceAtLeast(0.2f)
            for (y in 0 until 64) {
                for (x in 0 until 64) {
                    val h = solve.heatmap64x64[y * 64 + x]
                    if (h >= 0f) {
                        drawRect(
                            color = elevationComposeColor(h / maxH),
                            topLeft = Offset(x * cellW, (63 - y) * cellH),
                            size = Size(cellW + 0.6f, cellH + 0.6f),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("0.0 m", color = Color(0xFFB0C4DE), fontSize = 11.sp)
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(8.dp)
                    .padding(horizontal = 8.dp)
            ) {
                val steps = 24
                val w = size.width / steps
                for (i in 0 until steps) {
                    drawRect(
                        color = elevationComposeColor(i.toFloat() / (steps - 1)),
                        topLeft = Offset(i * w, 0f),
                        size = Size(w + 0.5f, size.height),
                    )
                }
            }
            Text(
                "${"%.2f".format(solve.maxHeightM)} m",
                color = AcopioColors.SolarAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun CrossSectionProfileView(
    solve: VolumeSolveUi,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0D1420))
            .padding(12.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val n = solve.crossSection64.size
            if (n < 2) return@Canvas
            val maxH = solve.maxHeightM.coerceAtLeast(0.4f)
            val padL = 8f
            val padB = 14f
            val plotW = size.width - padL * 2
            val plotH = size.height - padB - 22f

            // Subtle reference grid lines
            for (g in 1..3) {
                val gy = size.height - padB - (plotH * g / 3f)
                drawLine(
                    color = Color(0x3394A3B8),
                    start = Offset(padL, gy),
                    end = Offset(size.width - padL, gy),
                    strokeWidth = 1f,
                )
            }

            val fill = Path()
            val stroke = Path()
            fill.moveTo(padL, size.height - padB)
            for (i in 0 until n) {
                val x = padL + (i.toFloat() / (n - 1)) * plotW
                val y = size.height - padB - (solve.crossSection64[i] / maxH).coerceIn(0f, 1f) * plotH
                if (i == 0) stroke.moveTo(x, y) else stroke.lineTo(x, y)
                fill.lineTo(x, y)
            }
            fill.lineTo(size.width - padL, size.height - padB)
            fill.close()

            drawPath(fill, color = AcopioColors.SolarAmber.copy(alpha = 0.28f))
            drawPath(stroke, color = AcopioColors.SolarAmber, style = Stroke(width = 3.5f))
        }
        Text(
            text = "Perfil longitudinal · Altura máx ${"%.2f".format(solve.maxHeightM)} m · Pendiente base ${"%.1f".format(solve.baseSlopeDeg)}°",
            color = Color(0xFFDCE6F2),
            fontSize = 11.sp,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.align(Alignment.TopStart),
        )
    }
}
