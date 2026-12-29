package com.acopioscan.app.ai

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

data class Ade20kSceneStats(
    val wallLeftRatio: Float,
    val wallCenterRatio: Float,
    val wallRightRatio: Float,
    val ceilingRatio: Float,
    val skyRatio: Float,
    val groundPileRatio: Float,
    val obstacleMaskRatio: Float,
)

data class MaterialSuggestion(
    val materialName: String,
    val confidence: Float,
    val meanL: Float,
    val meanA: Float,
    val meanB: Float,
    val textureEnergy: Float,
)

/**
 * Pure-Kotlin ADE20K 32-class semantic analyzer + CIELAB/Laplacian aggregate material classifier.
 * Designed for 100% offline field suggestion of Argentine construction aggregates and JVM unit testing.
 */
object AggregateMaterialClassifier {

    // Google DeepLabV3+ EdgeTPU-XS ADE20K 32-class indices (0 = void)
    const val CLASS_WALL = 1
    const val CLASS_BUILDING = 2
    const val CLASS_SKY = 3
    const val CLASS_FLOOR = 4
    const val CLASS_CEILING = 6
    const val CLASS_ROAD = 7
    const val CLASS_SIDEWALK = 12
    const val CLASS_PERSON = 13
    const val CLASS_EARTH = 14
    const val CLASS_MOUNTAIN = 17
    const val CLASS_CAR = 21
    const val CLASS_FIELD = 30

    fun isExcludedObstacleClass(classId: Int): Boolean {
        return classId == CLASS_PERSON || classId == CLASS_CAR || classId == CLASS_SKY
    }

    fun isWallClass(classId: Int): Boolean {
        return classId == CLASS_WALL || classId == CLASS_BUILDING
    }

    fun isGroundOrPileClass(classId: Int): Boolean {
        return classId == CLASS_EARTH || classId == CLASS_MOUNTAIN ||
            classId == CLASS_FLOOR || classId == CLASS_ROAD ||
            classId == CLASS_SIDEWALK || classId == CLASS_FIELD
    }

    /**
     * Extracts spatial wall/ceiling/sky/ground ratios from a 512x512 (or WxH) ADE20K argmax output.
     */
    fun computeAde20kSceneStats(
        classMap: FloatArray,
        width: Int = 512,
        height: Int = 512,
    ): Ade20kSceneStats {
        if (classMap.size < width * height || width <= 0 || height <= 0) {
            return Ade20kSceneStats(0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
        val step = 4
        var leftTotal = 0
        var leftWall = 0
        var centerTotal = 0
        var centerWall = 0
        var rightTotal = 0
        var rightWall = 0
        var topTotal = 0
        var ceilingCnt = 0
        var skyCnt = 0
        var lowerTotal = 0
        var groundCnt = 0
        var totalSamples = 0
        var obstacleCnt = 0

        val leftEnd = width / 3
        val rightStart = (width * 2) / 3
        val topEnd = (height * 35) / 100
        val midStart = (height * 18) / 100
        val midEnd = (height * 82) / 100
        val lowerStart = (height * 35) / 100

        var y = 0
        while (y < height) {
            val rowOff = y * width
            var x = 0
            while (x < width) {
                val cls = classMap[rowOff + x].toInt()
                totalSamples++
                if (isExcludedObstacleClass(cls)) obstacleCnt++

                if (y < topEnd) {
                    topTotal++
                    if (cls == CLASS_CEILING) ceilingCnt++
                    if (cls == CLASS_SKY) skyCnt++
                }
                if (y in midStart until midEnd) {
                    when {
                        x < leftEnd -> {
                            leftTotal++
                            if (isWallClass(cls)) leftWall++
                        }
                        x >= rightStart -> {
                            rightTotal++
                            if (isWallClass(cls)) rightWall++
                        }
                        else -> {
                            centerTotal++
                            if (isWallClass(cls)) centerWall++
                        }
                    }
                }
                if (y >= lowerStart) {
                    lowerTotal++
                    if (isGroundOrPileClass(cls)) groundCnt++
                }
                x += step
            }
            y += step
        }

        fun ratio(n: Int, d: Int): Float = if (d > 0) n.toFloat() / d.toFloat() else 0f
        return Ade20kSceneStats(
            wallLeftRatio = ratio(leftWall, leftTotal),
            wallCenterRatio = ratio(centerWall, centerTotal),
            wallRightRatio = ratio(rightWall, rightTotal),
            ceilingRatio = ratio(ceilingCnt, topTotal),
            skyRatio = ratio(skyCnt, topTotal),
            groundPileRatio = ratio(groundCnt, lowerTotal),
            obstacleMaskRatio = ratio(obstacleCnt, totalSamples),
        )
    }

    /**
     * Classifies aggregate material from a center ARGB patch using perceptual CIELAB (L*, a*, b*)
     * chromaticity + local Laplacian grain roughness energy.
     */
    fun classifyAggregatePatch(
        argbPixels: IntArray,
        width: Int,
        height: Int,
    ): MaterialSuggestion {
        if (argbPixels.size < width * height || width < 8 || height < 8) {
            return MaterialSuggestion("Arena gruesa / húmeda", 0.50f, 55f, 4f, 16f, 12f)
        }

        val x0 = width / 4
        val x1 = (width * 3) / 4
        val y0 = (height * 35) / 100
        val y1 = (height * 80) / 100

        var sumL = 0.0
        var sumA = 0.0
        var sumB = 0.0
        var count = 0

        val gray = FloatArray(width * height)
        for (i in argbPixels.indices) {
            val px = argbPixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            gray[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        var lapSum = 0.0
        var lapCount = 0

        for (y in y0 until y1 step 2) {
            val row = y * width
            for (x in x0 until x1 step 2) {
                val px = argbPixels[row + x]
                val lab = rgbToLab((px ushr 16) and 0xFF, (px ushr 8) and 0xFF, px and 0xFF)
                sumL += lab[0]
                sumA += lab[1]
                sumB += lab[2]
                count++

                if (x in 1 until (width - 1) && y in 1 until (height - 1)) {
                    val lap = abs(
                        4f * gray[row + x] -
                            gray[row + x - 1] - gray[row + x + 1] -
                            gray[(y - 1) * width + x] - gray[(y + 1) * width + x]
                    )
                    lapSum += lap
                    lapCount++
                }
            }
        }

        if (count == 0) {
            return MaterialSuggestion("Arena gruesa / húmeda", 0.50f, 55f, 4f, 16f, 12f)
        }

        val meanL = (sumL / count).toFloat()
        val meanA = (sumA / count).toFloat()
        val meanB = (sumB / count).toFloat()
        val texture = if (lapCount > 0) (lapSum / lapCount).toFloat() else 10f
        val chroma = sqrt(meanA * meanA + meanB * meanB)

        return classifyFromLabAndTexture(meanL, meanA, meanB, chroma, texture)
    }

    internal fun classifyFromLabAndTexture(
        l: Float,
        a: Float,
        b: Float,
        chroma: Float,
        texture: Float,
    ): MaterialSuggestion {
        val (name, conf) = when {
            // Very dark soil / organic topsoil
            l < 34f && b < 14f -> "Tierra negra / vegetal" to 0.78f
            // Low chroma neutral gray -> crushed stone, gravel, or demolition rubble
            chroma < 9.5f -> when {
                texture >= 24f -> "Piedra partida 10–30" to 0.76f
                texture >= 15f -> "Piedra partida 6–20" to 0.74f
                l > 62f -> "Escombro / Hormigón demolido" to 0.66f
                else -> "Ripio / Canto rodado" to 0.70f
            }
            // Warm reddish/ochre earthy tones -> tosca / compacted subbase
            a > 7.5f && b > 14f -> "Tosca suelta" to 0.74f
            // Warm yellow/golden sand tones
            b >= 13f -> when {
                l >= 64f && texture < 14f -> "Arena fina seca" to 0.80f
                texture >= 18f -> "Granza / Estabilizado 0–20" to 0.71f
                else -> "Arena gruesa / húmeda" to 0.77f
            }
            // Mixed brownish-gray aggregate
            else -> if (texture >= 17f) {
                "Granza / Estabilizado 0–20" to 0.68f
            } else {
                "Arena gruesa / húmeda" to 0.64f
            }
        }
        return MaterialSuggestion(name, conf, l, a, b, texture)
    }

    internal fun rgbToLab(r8: Int, g8: Int, b8: Int): FloatArray {
        fun lin(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        val r = lin(r8)
        val g = lin(g8)
        val b = lin(b8)

        // sRGB D65 -> XYZ
        val x = (r * 0.4124564 + g * 0.3575761 + b * 0.1804375) / 0.95047
        val y = (r * 0.2126729 + g * 0.7151522 + b * 0.0721750) / 1.00000
        val z = (r * 0.0193339 + g * 0.1191920 + b * 0.9503041) / 1.08883

        fun f(t: Double): Double = if (t > 0.008856) cbrt(t) else (7.787 * t + 16.0 / 116.0)
        val fx = f(x)
        val fy = f(y)
        val fz = f(z)

        val lStar = (116.0 * fy - 16.0).toFloat()
        val aStar = (500.0 * (fx - fy)).toFloat()
        val bStar = (200.0 * (fy - fz)).toFloat()
        return floatArrayOf(lStar, aStar, bStar)
    }
}
