package com.acopioscan.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.acopioscan.app.ai.LiteRtVisionEngine
import com.acopioscan.app.ar.DeviceCapabilityDetector
import com.acopioscan.app.data.AcopioDatabase
import com.acopioscan.app.ui.screens.BunkerCellsScreen
import com.acopioscan.app.ui.screens.GeometricInclinometerScreen
import com.acopioscan.app.ui.screens.HistoryAndSettingsScreen
import com.acopioscan.app.ui.screens.PendingReviewMeasurement
import com.acopioscan.app.ui.screens.ResultReviewScreen
import com.acopioscan.app.ui.screens.SmartScannerScreen
import com.acopioscan.app.ui.theme.AcopioScanTheme

class MainActivity : ComponentActivity() {

    private val volumeKeyTick = mutableIntStateOf(0)
    private var activeTabIndex = 0
    private var inReviewScreen = false

    private lateinit var db: AcopioDatabase
    private lateinit var visionEngine: LiteRtVisionEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = AcopioDatabase(this)
        visionEngine = LiteRtVisionEngine(this)

        setContent {
            AcopioScanAppRoot()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Physical Volume +/- acts as a glove-friendly shutter button during 3D scanning (Free & Boxes)
        if ((activeTabIndex == 0 || activeTabIndex == 1) && !inReviewScreen &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            volumeKeyTick.intValue++
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        visionEngine.close()
        db.close()
        super.onDestroy()
    }

    @Composable
    private fun AcopioScanAppRoot() {
        var solarMode by remember { mutableStateOf(false) }
        var selectedTab by remember { mutableIntStateOf(0) }
        var preselectedBoxId by remember { mutableStateOf<Long?>(null) }
        var pendingReview by remember { mutableStateOf<PendingReviewMeasurement?>(null) }

        var cameraGranted by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            )
        }

        val permLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { map ->
            cameraGranted = map[Manifest.permission.CAMERA] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        }

        LaunchedEffect(Unit) {
            if (!cameraGranted) {
                permLauncher.launch(
                    arrayOf(
                        Manifest.permission.CAMERA,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    )
                )
            }
        }

        var scaleCalibration by remember { mutableStateOf(db.getDeviceScaleFactor()) }
        var materials by remember { mutableStateOf(db.listMaterials()) }
        var boxes by remember { mutableStateOf(db.listBunkerBoxes()) }
        var records by remember { mutableStateOf(db.listMeasurements()) }

        val hardwareProfile = remember(scaleCalibration) {
            DeviceCapabilityDetector.probe(this, visionEngine, scaleCalibration)
        }

        activeTabIndex = selectedTab
        inReviewScreen = pendingReview != null

        AcopioScanTheme(solarDaylightMode = solarMode) {
            val review = pendingReview
            if (review != null) {
                ResultReviewScreen(
                    pending = review,
                    materials = materials,
                    db = db,
                    onSavedAndClose = {
                        records = db.listMeasurements()
                        pendingReview = null
                        selectedTab = 3
                    },
                    onBack = { pendingReview = null },
                )
            } else {
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                                label = { Text("Escáner") },
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = {
                                    preselectedBoxId = null
                                    selectedTab = 1
                                },
                                icon = { Icon(Icons.Default.Inventory2, contentDescription = null) },
                                label = { Text("Boxes") },
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Architecture, contentDescription = null) },
                                label = { Text("Geométrico") },
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = {
                                    records = db.listMeasurements()
                                    selectedTab = 3
                                },
                                icon = { Icon(Icons.Default.History, contentDescription = null) },
                                label = { Text("Historial") },
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                        when (selectedTab) {
                            0 -> if (cameraGranted) {
                                SmartScannerScreen(
                                    hardwareProfile = hardwareProfile,
                                    visionEngine = visionEngine,
                                    materials = materials,
                                    savedBoxes = boxes,
                                    deviceScaleCalibration = scaleCalibration,
                                    solarDaylightMode = solarMode,
                                    onToggleSolarMode = { solarMode = !solarMode },
                                    volumeKeyTriggerTick = volumeKeyTick.intValue,
                                    onRouteToBunkerTab = { boxId ->
                                        preselectedBoxId = boxId
                                        selectedTab = 1
                                    },
                                    onRouteToGeometricTab = { selectedTab = 2 },
                                    onScanSolved = { pendingReview = it },
                                )
                            } else {
                                CameraPermissionGate {
                                    permLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.CAMERA,
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                        )
                                    )
                                }
                            }
                            1 -> BunkerCellsScreen(
                                boxes = boxes,
                                materials = materials,
                                initialSelectedBoxId = preselectedBoxId,
                                hardwareProfile = hardwareProfile,
                                visionEngine = visionEngine,
                                cameraGranted = cameraGranted,
                                volumeKeyTriggerTick = volumeKeyTick.intValue,
                                onUpsertBox = {
                                    db.upsertBunkerBox(it)
                                    boxes = db.listBunkerBoxes()
                                },
                                onDeleteBox = {
                                    db.deleteBunkerBox(it)
                                    boxes = db.listBunkerBoxes()
                                },
                                onReviewSolved = { pendingReview = it },
                            )
                            2 -> GeometricInclinometerScreen(
                                materials = materials,
                                hardwareProfile = hardwareProfile,
                                onReviewSolved = { pendingReview = it },
                            )
                            else -> HistoryAndSettingsScreen(
                                records = records,
                                materials = materials,
                                hardwareProfile = hardwareProfile,
                                deviceScaleCalibration = scaleCalibration,
                                onDeleteRecord = {
                                    db.deleteMeasurement(it)
                                    records = db.listMeasurements()
                                },
                                onUpsertMaterial = {
                                    db.upsertMaterial(it)
                                    materials = db.listMaterials()
                                },
                                onDeleteMaterial = {
                                    db.deleteMaterial(it)
                                    materials = db.listMaterials()
                                },
                                onUpdateScaleCalibration = { newScale ->
                                    db.setDeviceScaleFactor(newScale)
                                    scaleCalibration = newScale
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraPermissionGate(onRequest: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Permiso de Cámara requerido", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))
        Text(
            "AcopioScan 3D funciona 100% offline y solo utiliza la cámara para medir acopios en 3D y el inclinómetro óptico.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(18.dp))
        Button(onClick = onRequest, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            Text("Habilitar Cámara (100% Offline)")
        }
    }
}
