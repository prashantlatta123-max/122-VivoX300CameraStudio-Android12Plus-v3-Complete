package com.vivox300.camerastudio.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.ProManualSettings
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Post-Fusion Optical & Color Finishing Engine (ZEISS T* Style):
 * - Chromatic Aberration Suppression (reduces purple/green edge fringing on high-contrast edges).
 * - Adaptive S-Curve Tone & Micro-Contrast Enhancement.
 * - Edge-Aware Unsharp Mask Sharpening.
 */
class PhotoFinishingEngine {

    fun finishImage(
        source: Bitmap,
        mode: CameraMode,
        proSettings: ProManualSettings,
        onProgress: (stageLabel: String, percent: Int) -> Unit
    ): Bitmap {
        val width = source.width
        val height = source.height
        val total = width * height

        onProgress("Applying ZEISS color & edge finishing...", 84)
        val src = IntArray(total)
        source.getPixels(src, 0, width, 0, 0, width, height)
        val dst = src.copyOf()

        val sharpenAmount = when (mode) {
            CameraMode.NIGHT -> 0.22f
            CameraMode.PRO -> 0.30f
            CameraMode.PORTRAIT -> 0.16f
            CameraMode.PHOTO -> 0.26f
        }

        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val idx = y * width + x
                val c = src[idx]
                var r = Color.red(c) / 255f
                var g = Color.green(c) / 255f
                var b = Color.blue(c) / 255f

                // Neighbor average for unsharp mask & purple-fringe check
                val left = src[idx - 1]
                val right = src[idx + 1]
                val up = src[idx - width]
                val down = src[idx + width]

                val avgR = (Color.red(left) + Color.red(right) + Color.red(up) + Color.red(down)) / (4f * 255f)
                val avgG = (Color.green(left) + Color.green(right) + Color.green(up) + Color.green(down)) / (4f * 255f)
                val avgB = (Color.blue(left) + Color.blue(right) + Color.blue(up) + Color.blue(down)) / (4f * 255f)

                // 1. Chromatic Aberration (Purple/Green fringe) suppression on high-contrast edges
                val edgeMag = abs(g - avgG)
                if (edgeMag > 0.12f && r > g + 0.18f && b > g + 0.14f) {
                    val suppress = min(0.45f, edgeMag * 1.4f)
                    r = r * (1f - suppress) + g * suppress
                    b = b * (1f - suppress) + g * suppress
                }

                // 2. Edge-aware unsharp mask sharpening
                r = (r + (r - avgR) * sharpenAmount).coerceIn(0f, 1f)
                g = (g + (g - avgG) * sharpenAmount).coerceIn(0f, 1f)
                b = (b + (b - avgB) * sharpenAmount).coerceIn(0f, 1f)

                // 3. Subtle natural S-curve contrast
                r = applySoftSCurve(r)
                g = applySoftSCurve(g)
                b = applySoftSCurve(b)

                dst[idx] = Color.argb(
                    255,
                    (r * 255f).toInt().coerceIn(0, 255),
                    (g * 255f).toInt().coerceIn(0, 255),
                    (b * 255f).toInt().coerceIn(0, 255)
                )
            }
        }

        return Bitmap.createBitmap(dst, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun applySoftSCurve(v: Float): Float {
        // Gentle S-curve blending 88% linear + 12% smoothstep
        val smooth = v * v * (3f - 2f * v)
        return (v * 0.88f + smooth * 0.12f).coerceIn(0f, 1f)
    }
}
