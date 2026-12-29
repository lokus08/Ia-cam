package com.acopioscan.app.ar

import android.content.Context
import android.os.Build
import com.acopioscan.app.ai.LiteRtVisionEngine
import com.acopioscan.app.data.DeviceHardwareProfile
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session

/**
 * Safely detects ARCore 6DoF & Raw Depth API capabilities on Samsung Galaxy A31 (Helio P65, no Raw Depth),
 * Galaxy S25 Ultra (Snapdragon 8 Elite, Raw Depth API), and any non-ARCore Android fallback device.
 */
object DeviceCapabilityDetector {

    fun probe(
        context: Context,
        visionEngine: LiteRtVisionEngine,
        deviceScaleCalibration: Float,
    ): DeviceHardwareProfile {
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val androidVer = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

        val arAvailability = runCatching {
            ArCoreApk.getInstance().checkAvailability(context)
        }.getOrDefault(ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE)

        val arAvailable = arAvailability.isSupported &&
            arAvailability != ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED

        var rawDepth = false
        if (arAvailable) {
            rawDepth = runCatching {
                val session = Session(context)
                val supported = session.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY)
                session.close()
                supported
            }.getOrDefault(false)
        }

        val adeReady = runCatching {
            context.assets.openFd("models/deeplab_ade20k_xs_int8.tflite").close()
            true
        }.getOrDefault(false)
        val depthV2Ready = runCatching {
            context.assets.openFd("models/depth_anything_v2_small_wi8_afp32.tflite").close()
            true
        }.getOrDefault(false)

        return DeviceHardwareProfile(
            deviceModel = model,
            androidVersion = androidVer,
            arCoreAvailable = arAvailable,
            rawDepthSupported = rawDepth,
            ade20kLoaded = adeReady || visionEngine.isAde20kAvailable,
            depthV2Loaded = depthV2Ready || visionEngine.isDepthV2Available,
            deviceScaleCalibration = deviceScaleCalibration,
        )
    }
}
