package com.acopioscan.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 100% Offline SQLite database storing:
 * - Editable Argentine aggregate & construction materials catalog (density, angle of repose, bulking)
 * - Reusable Bunker/Box cell templates (1, 2, or 3 walls)
 * - Historical stockpile measurements with automatic delta tracking per Box / Site
 */
class AcopioDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val prefs = context.getSharedPreferences("acopioscan_prefs", Context.MODE_PRIVATE)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE materials (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                density REAL NOT NULL,
                repose_deg REAL NOT NULL,
                bulking REAL NOT NULL DEFAULT 1.0,
                color_hex INTEGER NOT NULL,
                is_custom INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE bunker_boxes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                site_name TEXT NOT NULL,
                wall_count INTEGER NOT NULL,
                width_m REAL NOT NULL,
                depth_m REAL NOT NULL,
                wall_height_m REAL NOT NULL,
                default_material_id INTEGER NOT NULL,
                notes TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE measurements (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                title TEXT NOT NULL,
                site_name TEXT NOT NULL,
                bunker_box_id INTEGER,
                stockpile_type INTEGER NOT NULL,
                tool_used INTEGER NOT NULL,
                material_name TEXT NOT NULL,
                density REAL NOT NULL,
                moisture_factor REAL NOT NULL DEFAULT 1.0,
                bulking_factor REAL NOT NULL DEFAULT 1.0,
                volume_m3 REAL NOT NULL,
                volume_min_m3 REAL NOT NULL,
                volume_max_m3 REAL NOT NULL,
                uncertainty_pct REAL NOT NULL,
                weight_tons REAL NOT NULL,
                base_area_m2 REAL NOT NULL,
                perimeter_m REAL NOT NULL,
                max_height_m REAL NOT NULL,
                coverage_pct REAL NOT NULL,
                closure_drift_m REAL NOT NULL,
                base_slope_deg REAL NOT NULL,
                latitude REAL,
                longitude REAL,
                photo_path TEXT,
                heatmap_path TEXT,
                notes TEXT NOT NULL DEFAULT '',
                device_summary TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )

        seedDefaultMaterials(db)
        seedSampleBoxes(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE measurements ADD COLUMN bulking_factor REAL NOT NULL DEFAULT 1.0") }
            runCatching { db.execSQL("ALTER TABLE measurements ADD COLUMN heatmap_path TEXT") }
        }
    }

    private fun seedDefaultMaterials(db: SQLiteDatabase) {
        val defaults = listOf(
            AggregateMaterial(name = "Arena gruesa / húmeda", densityTnPerM3 = 1.65f, reposeAngleDeg = 38f, defaultBulkingFactor = 1.00f, colorHex = 0xFFD9A75B),
            AggregateMaterial(name = "Arena fina seca", densityTnPerM3 = 1.45f, reposeAngleDeg = 33f, defaultBulkingFactor = 1.00f, colorHex = 0xFFE5C17A),
            AggregateMaterial(name = "Piedra partida 6–20", densityTnPerM3 = 1.50f, reposeAngleDeg = 37f, defaultBulkingFactor = 1.00f, colorHex = 0xFF8C97A4),
            AggregateMaterial(name = "Piedra partida 10–30", densityTnPerM3 = 1.48f, reposeAngleDeg = 38f, defaultBulkingFactor = 1.00f, colorHex = 0xFF727C88),
            AggregateMaterial(name = "Ripio / Canto rodado", densityTnPerM3 = 1.60f, reposeAngleDeg = 34f, defaultBulkingFactor = 1.00f, colorHex = 0xFF9EA6AE),
            AggregateMaterial(name = "Granza / Estabilizado 0–20", densityTnPerM3 = 1.55f, reposeAngleDeg = 36f, defaultBulkingFactor = 1.00f, colorHex = 0xFFB0A695),
            AggregateMaterial(name = "Tosca suelta", densityTnPerM3 = 1.35f, reposeAngleDeg = 36f, defaultBulkingFactor = 1.20f, colorHex = 0xFFC59B6D),
            AggregateMaterial(name = "Tosca compactada", densityTnPerM3 = 1.75f, reposeAngleDeg = 40f, defaultBulkingFactor = 1.00f, colorHex = 0xFFA47A4E),
            AggregateMaterial(name = "Tierra negra / vegetal", densityTnPerM3 = 1.25f, reposeAngleDeg = 35f, defaultBulkingFactor = 1.15f, colorHex = 0xFF5D4636),
            AggregateMaterial(name = "Escombro / Hormigón demolido", densityTnPerM3 = 1.35f, reposeAngleDeg = 40f, defaultBulkingFactor = 1.30f, colorHex = 0xFFA9A29C),
        )
        for (m in defaults) {
            val cv = ContentValues().apply {
                put("name", m.name)
                put("density", m.densityTnPerM3)
                put("repose_deg", m.reposeAngleDeg)
                put("bulking", m.defaultBulkingFactor)
                put("color_hex", m.colorHex)
                put("is_custom", 0)
            }
            db.insertWithOnConflict("materials", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun seedSampleBoxes(db: SQLiteDatabase) {
        val boxes = listOf(
            SavedBunkerBox(name = "Box 1 — Arena Gruesa", siteName = "Corralón / Planta", wallCount = 3, widthM = 5.0f, depthM = 7.0f, wallHeightM = 2.4f, defaultMaterialId = 1L, notes = "Celda 3 paredes hormigón"),
            SavedBunkerBox(name = "Box 2 — Piedra 6–20", siteName = "Corralón / Planta", wallCount = 3, widthM = 6.0f, depthM = 8.0f, wallHeightM = 2.6f, defaultMaterialId = 3L, notes = "Celda 3 paredes hormigón"),
            SavedBunkerBox(name = "Esquina Galpón — Arena Fina", siteName = "Galpón Cubierto", wallCount = 2, widthM = 5.5f, depthM = 6.0f, wallHeightM = 2.8f, defaultMaterialId = 2L, notes = "Acopio contra 2 muros en L"),
        )
        for (b in boxes) {
            val cv = ContentValues().apply {
                put("name", b.name)
                put("site_name", b.siteName)
                put("wall_count", b.wallCount)
                put("width_m", b.widthM)
                put("depth_m", b.depthM)
                put("wall_height_m", b.wallHeightM)
                put("default_material_id", b.defaultMaterialId)
                put("notes", b.notes)
            }
            db.insert("bunker_boxes", null, cv)
        }
    }

    // --- Device scale calibration factor (from Reference Pattern mode) ---
    fun getDeviceScaleFactor(): Float = prefs.getFloat("device_scale_factor", 1.0f).coerceIn(0.80f, 1.25f)
    fun setDeviceScaleFactor(factor: Float) {
        prefs.edit().putFloat("device_scale_factor", factor.coerceIn(0.80f, 1.25f)).apply()
    }

    // --- Materials CRUD ---
    fun listMaterials(): List<AggregateMaterial> {
        val out = mutableListOf<AggregateMaterial>()
        readableDatabase.rawQuery(
            "SELECT id, name, density, repose_deg, bulking, color_hex, is_custom FROM materials ORDER BY id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    AggregateMaterial(
                        id = c.getLong(0),
                        name = c.getString(1),
                        densityTnPerM3 = c.getFloat(2),
                        reposeAngleDeg = c.getFloat(3),
                        defaultBulkingFactor = c.getFloat(4),
                        colorHex = c.getLong(5),
                        isCustom = c.getInt(6) != 0,
                    )
                )
            }
        }
        return out
    }

    fun upsertMaterial(m: AggregateMaterial): Long {
        val cv = ContentValues().apply {
            put("name", m.name.trim())
            put("density", m.densityTnPerM3.coerceIn(0.2f, 5.0f))
            put("repose_deg", m.reposeAngleDeg.coerceIn(15f, 60f))
            put("bulking", m.defaultBulkingFactor.coerceIn(0.5f, 2.0f))
            put("color_hex", m.colorHex)
            put("is_custom", if (m.isCustom) 1 else 0)
        }
        return if (m.id > 0L) {
            writableDatabase.update("materials", cv, "id = ?", arrayOf(m.id.toString()))
            m.id
        } else {
            writableDatabase.insertWithOnConflict("materials", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun deleteMaterial(id: Long) {
        writableDatabase.delete("materials", "id = ? AND is_custom = 1", arrayOf(id.toString()))
    }

    // --- Bunker Boxes CRUD ---
    fun listBunkerBoxes(): List<SavedBunkerBox> {
        val out = mutableListOf<SavedBunkerBox>()
        readableDatabase.rawQuery(
            "SELECT id, name, site_name, wall_count, width_m, depth_m, wall_height_m, default_material_id, notes FROM bunker_boxes ORDER BY id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    SavedBunkerBox(
                        id = c.getLong(0),
                        name = c.getString(1),
                        siteName = c.getString(2),
                        wallCount = c.getInt(3),
                        widthM = c.getFloat(4),
                        depthM = c.getFloat(5),
                        wallHeightM = c.getFloat(6),
                        defaultMaterialId = c.getLong(7),
                        notes = c.getString(8),
                    )
                )
            }
        }
        return out
    }

    fun upsertBunkerBox(box: SavedBunkerBox): Long {
        val cv = ContentValues().apply {
            put("name", box.name.trim())
            put("site_name", box.siteName.trim().ifEmpty { "Playón Principal" })
            put("wall_count", box.wallCount.coerceIn(1, 3))
            put("width_m", box.widthM.coerceIn(0.5f, 80f))
            put("depth_m", box.depthM.coerceIn(0.5f, 120f))
            put("wall_height_m", box.wallHeightM.coerceIn(0.5f, 15f))
            put("default_material_id", box.defaultMaterialId)
            put("notes", box.notes.trim())
        }
        return if (box.id > 0L) {
            writableDatabase.update("bunker_boxes", cv, "id = ?", arrayOf(box.id.toString()))
            box.id
        } else {
            writableDatabase.insert("bunker_boxes", null, cv)
        }
    }

    fun deleteBunkerBox(id: Long) {
        writableDatabase.delete("bunker_boxes", "id = ?", arrayOf(id.toString()))
    }

    // --- Measurements History & Delta Tracking ---
    fun findPreviousVolume(bunkerBoxId: Long?, title: String): Float? {
        val (sql, args) = if (bunkerBoxId != null) {
            "SELECT volume_m3 FROM measurements WHERE bunker_box_id = ? ORDER BY timestamp_ms DESC LIMIT 1" to
                arrayOf(bunkerBoxId.toString())
        } else {
            "SELECT volume_m3 FROM measurements WHERE LOWER(title) = LOWER(?) ORDER BY timestamp_ms DESC LIMIT 1" to
                arrayOf(title.trim())
        }
        readableDatabase.rawQuery(sql, args).use { c ->
            return if (c.moveToFirst()) c.getFloat(0) else null
        }
    }

    fun upsertMeasurement(rec: StockpileMeasurementRecord): Long {
        val cv = ContentValues().apply {
            put("timestamp_ms", rec.timestampMs)
            put("title", rec.title.trim())
            put("site_name", rec.siteName.trim())
            if (rec.bunkerBoxId != null) put("bunker_box_id", rec.bunkerBoxId) else putNull("bunker_box_id")
            put("stockpile_type", rec.stockpileType.id)
            put("tool_used", rec.toolUsed.id)
            put("material_name", rec.materialName)
            put("density", rec.densityTnPerM3)
            put("moisture_factor", rec.moistureCorrectionFactor)
            put("bulking_factor", rec.bulkingFactor)
            put("volume_m3", rec.volumeM3)
            put("volume_min_m3", rec.volumeMinM3)
            put("volume_max_m3", rec.volumeMaxM3)
            put("uncertainty_pct", rec.uncertaintyPct)
            put("weight_tons", rec.weightTons)
            put("base_area_m2", rec.baseAreaM2)
            put("perimeter_m", rec.perimeterM)
            put("max_height_m", rec.maxHeightM)
            put("coverage_pct", rec.coveragePct)
            put("closure_drift_m", rec.closureDriftM)
            put("base_slope_deg", rec.baseSlopeDeg)
            if (rec.latitude != null) put("latitude", rec.latitude) else putNull("latitude")
            if (rec.longitude != null) put("longitude", rec.longitude) else putNull("longitude")
            if (rec.photoPath != null) put("photo_path", rec.photoPath) else putNull("photo_path")
            if (rec.heatmapPath != null) put("heatmap_path", rec.heatmapPath) else putNull("heatmap_path")
            put("notes", rec.notes)
            put("device_summary", rec.deviceSummary)
        }
        return if (rec.id > 0L) {
            writableDatabase.update("measurements", cv, "id = ?", arrayOf(rec.id.toString()))
            rec.id
        } else {
            writableDatabase.insert("measurements", null, cv)
        }
    }

    fun insertMeasurement(rec: StockpileMeasurementRecord): Long = upsertMeasurement(rec)

    fun listMeasurements(limit: Int = 100): List<StockpileMeasurementRecord> {
        val raw = mutableListOf<StockpileMeasurementRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, timestamp_ms, title, site_name, bunker_box_id, stockpile_type, tool_used,
                   material_name, density, moisture_factor, bulking_factor, volume_m3, volume_min_m3,
                   volume_max_m3, uncertainty_pct, weight_tons, base_area_m2, perimeter_m,
                   max_height_m, coverage_pct, closure_drift_m, base_slope_deg, latitude, longitude,
                   photo_path, heatmap_path, notes, device_summary
            FROM measurements ORDER BY timestamp_ms DESC LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                raw.add(
                    StockpileMeasurementRecord(
                        id = c.getLong(0),
                        timestampMs = c.getLong(1),
                        title = c.getString(2),
                        siteName = c.getString(3),
                        bunkerBoxId = if (c.isNull(4)) null else c.getLong(4),
                        stockpileType = StockpileTypeUi.fromId(c.getInt(5)),
                        toolUsed = RecommendedToolUi.fromId(c.getInt(6)),
                        materialName = c.getString(7),
                        densityTnPerM3 = c.getFloat(8),
                        moistureCorrectionFactor = c.getFloat(9),
                        bulkingFactor = if (c.isNull(10)) 1.0f else c.getFloat(10),
                        volumeM3 = c.getFloat(11),
                        volumeMinM3 = c.getFloat(12),
                        volumeMaxM3 = c.getFloat(13),
                        uncertaintyPct = c.getFloat(14),
                        weightTons = c.getFloat(15),
                        baseAreaM2 = c.getFloat(16),
                        perimeterM = c.getFloat(17),
                        maxHeightM = c.getFloat(18),
                        coveragePct = c.getFloat(19),
                        closureDriftM = c.getFloat(20),
                        baseSlopeDeg = c.getFloat(21),
                        latitude = if (c.isNull(22)) null else c.getDouble(22),
                        longitude = if (c.isNull(23)) null else c.getDouble(23),
                        photoPath = if (c.isNull(24)) null else c.getString(24),
                        heatmapPath = if (c.isNull(25)) null else c.getString(25),
                        notes = c.getString(26),
                        deviceSummary = c.getString(27),
                    )
                )
            }
        }
        // Attach previousVolumeM3 chronologically per box or stockpile title
        return raw.mapIndexed { idx, rec ->
            val prev = raw.drop(idx + 1).firstOrNull { older ->
                (rec.bunkerBoxId != null && older.bunkerBoxId == rec.bunkerBoxId) ||
                    (rec.bunkerBoxId == null && older.title.equals(rec.title, ignoreCase = true))
            }
            rec.copy(previousVolumeM3 = prev?.volumeM3)
        }
    }

    fun deleteMeasurement(id: Long) {
        writableDatabase.delete("measurements", "id = ?", arrayOf(id.toString()))
    }

    companion object {
        private const val DB_NAME = "acopioscan_3d.db"
        private const val DB_VERSION = 2
    }
}
