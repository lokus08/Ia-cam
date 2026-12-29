package com.acopioscan.app.data

import kotlin.math.abs

enum class StockpileTypeUi(val id: Int, val displayName: String, val shortLabel: String) {
    FREE_CONE(0, "Acopio Libre Cónico", "Cono"),
    FREE_RIDGE(1, "Camellón / Prisma Alargado", "Camellón"),
    FREE_IRREGULAR(2, "Acopio Libre Irregular", "Irregular 3D"),
    BUNKER_1_WALL(3, "Celda / Apoyo contra 1 Pared", "Box 1 Pared"),
    BUNKER_2_WALL(4, "Celda en Esquina (2 Paredes)", "Box 2 Paredes"),
    BUNKER_3_WALL(5, "Box / Celda Cerrada (3 Paredes)", "Box 3 Paredes"),
    LARGE_STOCKPILE(6, "Acopio Grande (> 4.5 m)", "Acopio Grande");

    companion object {
        fun fromId(id: Int): StockpileTypeUi = entries.firstOrNull { it.id == id } ?: FREE_IRREGULAR
    }
}

enum class RecommendedToolUi(val id: Int, val title: String, val subtitle: String) {
    SMART_TIN_3D(
        0,
        "Escaneo 3D Libre (TIN Delaunay)",
        "Rodeá la pila marcando perímetro + captura automática multi-vista"
    ),
    BUNKER_CELL_SCAN(
        1,
        "Medición de Box / Celda (1–3 Paredes)",
        "Alineá el frente del box sin necesidad de caminar por detrás"
    ),
    LARGE_PILE_HYBRID(
        2,
        "Híbrido Acopio Grande + Inclinómetro",
        "Perímetro en el suelo + medición óptica de altura de cima"
    ),
    GEOMETRIC_QUICK(
        3,
        "Geométrico Rápido + Inclinómetro (Sin AR)",
        "Cálculo analítico exacto para sol extremo o sin tracking AR"
    );

    companion object {
        fun fromId(id: Int): RecommendedToolUi = entries.firstOrNull { it.id == id } ?: SMART_TIN_3D
    }
}

enum class GeometricShapeUi(val id: Int, val label: String) {
    CONE(0, "Cono Circular"),
    CONE_FRUSTUM(1, "Tronco de Cono"),
    PYRAMID_FRUSTUM(2, "Tronco de Pirámide"),
    TRAPEZOIDAL_RIDGE(3, "Camellón con Taludes"),
    PRISMOIDAL_SECTIONS(4, "Secciones Prismoidales"),
}

data class AggregateMaterial(
    val id: Long = 0L,
    val name: String,
    val densityTnPerM3: Float,
    val reposeAngleDeg: Float,
    val defaultBulkingFactor: Float = 1.0f,
    val colorHex: Long = 0xFFD4A359,
    val isCustom: Boolean = false,
)

data class SavedBunkerBox(
    val id: Long = 0L,
    val name: String,
    val siteName: String = "Playón Principal",
    val wallCount: Int = 3,
    val widthM: Float = 6.0f,
    val depthM: Float = 8.0f,
    val wallHeightM: Float = 2.5f,
    val defaultMaterialId: Long = 1L,
    val notes: String = "",
)

data class Vec3F(val x: Float, val y: Float, val z: Float)

data class VolumeSolveUi(
    val valid: Boolean = false,
    val volumeM3: Float = 0f,
    val volumeMinM3: Float = 0f,
    val volumeMaxM3: Float = 0f,
    val uncertaintyPct: Float = 0f,
    val baseAreaM2: Float = 0f,
    val perimeterM: Float = 0f,
    val maxHeightM: Float = 0f,
    val meanHeightM: Float = 0f,
    val coveragePct: Float = 0f,
    val closureDriftM: Float = 0f,
    val baseSlopeDeg: Float = 0f,
    val triangleCount: Int = 0,
    val filteredPointCount: Int = 0,
    val minX: Float = 0f,
    val maxX: Float = 1f,
    val minY: Float = 0f,
    val maxY: Float = 1f,
    val heatmap64x64: FloatArray = FloatArray(64 * 64) { -1f },
    val crossSection64: FloatArray = FloatArray(64) { 0f },
    val meshVerticesXyz: FloatArray = FloatArray(0),
    val meshTriangleIndices: IntArray = IntArray(0),
)

data class SceneDiagnosisUi(
    val stockpileType: StockpileTypeUi = StockpileTypeUi.FREE_IRREGULAR,
    val recommendedTool: RecommendedToolUi = RecommendedToolUi.SMART_TIN_3D,
    val detectedWalls: Int = 0,
    val confidence: Float = 0.8f,
    val isIndoorShed: Boolean = false,
    val wallLeftRatio: Float = 0f,
    val wallCenterRatio: Float = 0f,
    val wallRightRatio: Float = 0f,
    val skyRatio: Float = 0f,
    val ceilingRatio: Float = 0f,
    val suggestedMaterialName: String = "Arena gruesa / húmeda",
    val suggestedMaterialConfidence: Float = 0.65f,
    val matchedBoxId: Long? = null,
    val summaryReason: String = "",
)

data class DeviceHardwareProfile(
    val deviceModel: String,
    val androidVersion: String,
    val arCoreAvailable: Boolean,
    val rawDepthSupported: Boolean,
    val ade20kLoaded: Boolean,
    val depthV2Loaded: Boolean,
    val deviceScaleCalibration: Float,
) {
    val tierLabel: String
        get() = when {
            arCoreAvailable && rawDepthSupported -> "Perfil Alta Precisión (ARCore Raw Depth + DepthV2)"
            arCoreAvailable -> "Perfil Adaptativo A31 (ARCore 6DoF + Keyframes DepthV2)"
            else -> "Perfil Sin AR (Inclinómetro + Geométrico)"
        }
}

data class StockpileMeasurementRecord(
    val id: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
    val title: String,
    val siteName: String = "Obra / Playón",
    val bunkerBoxId: Long? = null,
    val stockpileType: StockpileTypeUi,
    val toolUsed: RecommendedToolUi,
    val materialName: String,
    val densityTnPerM3: Float,
    val moistureCorrectionFactor: Float = 1.0f,
    val bulkingFactor: Float = 1.0f,
    val volumeM3: Float,
    val volumeMinM3: Float,
    val volumeMaxM3: Float,
    val uncertaintyPct: Float,
    val weightTons: Float,
    val baseAreaM2: Float,
    val perimeterM: Float,
    val maxHeightM: Float,
    val coveragePct: Float,
    val closureDriftM: Float,
    val baseSlopeDeg: Float,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val photoPath: String? = null,
    val heatmapPath: String? = null,
    val notes: String = "",
    val deviceSummary: String = "",
    val previousVolumeM3: Float? = null,
) {
    /** Equivalent compacted / bank volume (`V_suelto / esponjamiento`). */
    val bankVolumeM3: Float
        get() = volumeM3 / bulkingFactor.coerceAtLeast(0.5f)

    /** Equivalent 8 m³ dump trucks (`camiones volcadores 8 m³`). */
    val trucks8m3: Float
        get() = volumeM3 / 8.0f

    /** Equivalent 22 m³ semi-trailer tippers (`bateas 22 m³`). */
    val bateas22m3: Float
        get() = volumeM3 / 22.0f

    val deltaVolumeM3: Float?
        get() = previousVolumeM3?.let { volumeM3 - it }

    val deltaTons: Float?
        get() = deltaVolumeM3?.let { it * densityTnPerM3 * moistureCorrectionFactor }

    fun formattedDelta(): String? {
        val dv = deltaVolumeM3 ?: return null
        val dt = deltaTons ?: return null
        val sign = if (dv >= 0f) "+" else "-"
        return "$sign${"%.1f".format(abs(dv))} m³ ($sign${"%.1f".format(abs(dt))} tn)"
    }
}
