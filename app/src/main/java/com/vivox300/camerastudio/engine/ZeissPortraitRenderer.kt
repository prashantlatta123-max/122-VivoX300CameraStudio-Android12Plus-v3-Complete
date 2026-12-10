package com.vivox300.camerastudio.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.vivox300.camerastudio.model.FocalLengthPreset
import com.vivox300.camerastudio.model.PortraitLightingEffect
import com.vivox300.camerastudio.model.ZeissPortraitStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 24-Sample Dual-Ring Optical Bokeh & ZEISS Portrait Renderer.
 * - Renders solid optical bokeh discs (inner + outer aperture ring) for all 6 ZEISS styles.
 * - Includes Foreground Color Decontamination along hair edges to prevent background haloing.
 * - Includes Cine-Flare backlight simulation, f/0.95-f/16 aperture, 24-85mm focal crops, and 5 lighting modes.
 */
class ZeissPortraitRenderer {

    fun renderPortrait(
        source: Bitmap,
        matting: OpenSourceDepthMattingEngine.MattingResult,
        style: ZeissPortraitStyle,
        lighting: PortraitLightingEffect,
        focalLength: FocalLengthPreset,
        apertureFStop: Float,
        skinSoftness: Float,
        cineFlareEnabled: Boolean,
        onProgress: (stageLabel: String, percent: Int) -> Unit
    ): Bitmap {
        val croppedSource = applyFocalCrop(source, focalLength)
        val width = croppedSource.width
        val height = croppedSource.height
        val totalPixels = width * height

        val srcPixels = IntArray(totalPixels)
        croppedSource.getPixels(srcPixels, 0, width, 0, 0, width, height)

        onProgress("Applying ${style.displayName} 24-sample bokeh...", 68)

        val clampedF = apertureFStop.coerceIn(0.95f, 16.0f)
        val blurRadius = (((16.0f - clampedF) / 15.05f) * 15.0f + 1.0f).toInt().coerceIn(1, 16)

        val outPixels = IntArray(totalPixels)

        for (y in 0 until height) {
            if (y % max(1, height / 6) == 0) {
                val p = 68 + ((y.toFloat() / height.toFloat()) * 22f).toInt()
                onProgress("Rendering ${style.displayName} & hair edges...", p.coerceIn(68, 90))
            }

            for (x in 0 until width) {
                val idx = y * width + x
                val maskIdx = mapToMaskIndex(x, y, width, height, matting.width, matting.height)
                val alpha = matting.alphaMask[maskIdx]
                val depth = matting.depthMap[maskIdx]

                val origColor = srcPixels[idx]
                var fgR = Color.red(origColor) / 255f
                var fgG = Color.green(origColor) / 255f
                var fgB = Color.blue(origColor) / 255f

                val bgColor = sampleDualRingBokeh(
                    srcPixels = srcPixels,
                    width = width,
                    height = height,
                    cx = x,
                    cy = y,
                    radius = blurRadius,
                    depth = depth,
                    style = style
                )

                val bgR = Color.red(bgColor) / 255f
                val bgG = Color.green(bgColor) / 255f
                val bgB = Color.blue(bgColor) / 255f

                // Foreground color decontamination along semi-transparent hair strands (0.12 .. 0.88)
                if (alpha in 0.12f..0.88f) {
                    val invA = 1f / max(0.25f, alpha)
                    fgR = ((fgR - (1f - alpha) * bgR) * invA).coerceIn(0f, 1f)
                    fgG = ((fgG - (1f - alpha) * bgG) * invA).coerceIn(0f, 1f)
                    fgB = ((fgB - (1f - alpha) * bgB) * invA).coerceIn(0f, 1f)
                }

                var finalR: Float
                var finalG: Float
                var finalB: Float

                when (lighting) {
                    PortraitLightingEffect.COLOR_POP -> {
                        val bgGray = 0.299f * bgR + 0.587f * bgG + 0.114f * bgB
                        finalR = alpha * fgR + (1f - alpha) * bgGray
                        finalG = alpha * fgG + (1f - alpha) * bgGray
                        finalB = alpha * fgB + (1f - alpha) * bgGray
                    }
                    PortraitLightingEffect.STAGE -> {
                        finalR = fgR * alpha
                        finalG = fgG * alpha
                        finalB = fgB * alpha
                    }
                    PortraitLightingEffect.STUDIO -> {
                        val lift = 1f + 0.10f * alpha
                        finalR = alpha * min(1f, fgR * lift) + (1f - alpha) * (bgR * 0.84f)
                        finalG = alpha * min(1f, fgG * lift) + (1f - alpha) * (bgG * 0.84f)
                        finalB = alpha * min(1f, fgB * lift) + (1f - alpha) * (bgB * 0.84f)
                    }
                    PortraitLightingEffect.CONTOUR -> {
                        val dxNorm = ((x.toFloat() / width) - 0.5f) * 2f
                        val sideBoost = 1f + (dxNorm * 0.14f * alpha)
                        finalR = alpha * (fgR * sideBoost).coerceIn(0f, 1f) + (1f - alpha) * bgR
                        finalG = alpha * (fgG * sideBoost).coerceIn(0f, 1f) + (1f - alpha) * bgG
                        finalB = alpha * (fgB * sideBoost).coerceIn(0f, 1f) + (1f - alpha) * bgB
                    }
                    PortraitLightingEffect.NATURAL -> {
                        finalR = alpha * fgR + (1f - alpha) * bgR
                        finalG = alpha * fgG + (1f - alpha) * bgG
                        finalB = alpha * fgB + (1f - alpha) * bgB
                    }
                }

                // Cine-flare warm optical glow near upper-right backlight & hair rim
                if (cineFlareEnabled) {
                    val nx = x.toFloat() / max(1, width)
                    val ny = y.toFloat() / max(1, height)
                    val flareDist = sqrt((nx - 0.82f) * (nx - 0.82f) + (ny - 0.18f) * (ny - 0.18f))
                    val flareGlow = ((1f - flareDist * 1.45f).coerceIn(0f, 1f)) * 0.18f
                    finalR = (finalR + flareGlow * 1.15f).coerceIn(0f, 1f)
                    finalG = (finalG + flareGlow * 0.85f).coerceIn(0f, 1f)
                    finalB = (finalB + flareGlow * 0.45f).coerceIn(0f, 1f)
                }

                if (alpha > 0.35f && skinSoftness > 0.01f) {
                    val softFactor = skinSoftness * 0.18f * alpha
                    val avg = (finalR + finalG + finalB) / 3f
                    finalR = finalR * (1f - softFactor) + avg * softFactor
                    finalG = finalG * (1f - softFactor) + avg * softFactor
                    finalB = finalB * (1f - softFactor) + avg * softFactor
                }

                if (style == ZeissPortraitStyle.SONNAR) {
                    finalR = (finalR * 1.03f).coerceIn(0f, 1f)
                    finalB = (finalB * 0.98f).coerceIn(0f, 1f)
                } else if (style == ZeissPortraitStyle.CINEMATIC) {
                    finalR = (finalR * 1.04f).coerceIn(0f, 1f)
                    finalB = (finalB * 1.04f).coerceIn(0f, 1f)
                }

                outPixels[idx] = Color.argb(
                    255,
                    (finalR * 255f).toInt().coerceIn(0, 255),
                    (finalG * 255f).toInt().coerceIn(0, 255),
                    (finalB * 255f).toInt().coerceIn(0, 255)
                )
            }
        }

        if (croppedSource !== source && !croppedSource.isRecycled) {
            croppedSource.recycle()
        }

        return Bitmap.createBitmap(outPixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /**
     * 24-sample dual concentric ring optical disc bokeh sampler for creamy solid bokeh discs.
     */
    private fun sampleDualRingBokeh(
        srcPixels: IntArray,
        width: Int,
        height: Int,
        cx: Int,
        cy: Int,
        radius: Int,
        depth: Float,
        style: ZeissPortraitStyle
    ): Int {
        val outerRadius = max(1, (radius * (0.4f + 0.6f * depth)).toInt())
        val innerRadius = max(1, outerRadius / 2)

        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var weightSum = 0f

        for (ring in 0..1) {
            val rCurr = if (ring == 0) innerRadius else outerRadius
            val samples = if (ring == 0) 8 else 16

            for (s in 0 until samples) {
                val angle = (2.0 * PI * s / samples)
                var dx = (cos(angle) * rCurr).toInt()
                var dy = (sin(angle) * rCurr).toInt()

                when (style) {
                    ZeissPortraitStyle.BIOTAR -> {
                        val nx = (cx.toFloat() / width) - 0.5f
                        val ny = (cy.toFloat() / height) - 0.5f
                        val swirl = sqrt(nx * nx + ny * ny) * 1.65f
                        dx = (dx + (-ny * swirl * rCurr)).toInt()
                        dy = (dy + (nx * swirl * rCurr)).toInt()
                    }
                    ZeissPortraitStyle.CINEMATIC -> {
                        dy = (dy * 1.48f).toInt()
                        dx = (dx * 0.72f).toInt()
                    }
                    ZeissPortraitStyle.B_SPEED -> {
                        val triWeight = (0.72f + 0.28f * cos(3.0 * angle)).toFloat()
                        dx = (dx * triWeight).toInt()
                        dy = (dy * triWeight).toInt()
                    }
                    ZeissPortraitStyle.DISTAGON -> {
                        val hexWeight = (0.84f + 0.16f * cos(6.0 * angle)).toFloat()
                        dx = (dx * hexWeight).toInt()
                        dy = (dy * hexWeight).toInt()
                    }
                    ZeissPortraitStyle.SONNAR, ZeissPortraitStyle.PLANAR -> Unit
                }

                val sx = (cx + dx).coerceIn(0, width - 1)
                val sy = (cy + dy).coerceIn(0, height - 1)
                val c = srcPixels[sy * width + sx]

                val r = Color.red(c) / 255f
                val g = Color.green(c) / 255f
                val b = Color.blue(c) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val highlightBoost = if (lum > 0.78f) 1.75f else 1.0f

                sumR += r * highlightBoost
                sumG += g * highlightBoost
                sumB += b * highlightBoost
                weightSum += highlightBoost
            }
        }

        if (weightSum <= 0f) return srcPixels[cy * width + cx]
        return Color.argb(
            255,
            ((sumR / weightSum) * 255f).toInt().coerceIn(0, 255),
            ((sumG / weightSum) * 255f).toInt().coerceIn(0, 255),
            ((sumB / weightSum) * 255f).toInt().coerceIn(0, 255)
        )
    }

    private fun applyFocalCrop(source: Bitmap, focalLength: FocalLengthPreset): Bitmap {
        val factor = focalLength.cropFactor.coerceAtLeast(1.0f)
        if (factor <= 1.02f) return source

        val cropW = max(1, (source.width / factor).toInt())
        val cropH = max(1, (source.height / factor).toInt())
        val left = max(0, (source.width - cropW) / 2)
        val top = max(0, (source.height - cropH) / 2)

        return Bitmap.createBitmap(source, left, top, cropW, cropH)
    }

    private fun mapToMaskIndex(
        x: Int,
        y: Int,
        srcW: Int,
        srcH: Int,
        maskW: Int,
        maskH: Int
    ): Int {
        val mx = ((x.toFloat() / max(1, srcW)) * maskW).toInt().coerceIn(0, maskW - 1)
        val my = ((y.toFloat() / max(1, srcH)) * maskH).toInt().coerceIn(0, maskH - 1)
        return my * maskW + mx
    }
}
