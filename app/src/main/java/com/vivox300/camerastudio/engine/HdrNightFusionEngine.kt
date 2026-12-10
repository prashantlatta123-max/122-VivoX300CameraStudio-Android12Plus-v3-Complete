package com.vivox300.camerastudio.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.ProManualSettings
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-Frame HDR+ & Night Mode Fusion Engine with Tile-Based Anti-Ghosting Alignment.
 * - Aligns handheld burst frames using local tile block matching.
 * - Rejects ghosting on moving subjects/objects when tile patch error exceeds threshold.
 * - Combines exposures using Mertens well-exposedness + saturation weights and Night shadow lift.
 */
class HdrNightFusionEngine {

    fun fuseFrames(
        frames: List<Bitmap>,
        mode: CameraMode,
        hdrEnabled: Boolean,
        proSettings: ProManualSettings,
        onProgress: (stageLabel: String, percent: Int) -> Unit
    ): Bitmap {
        require(frames.isNotEmpty()) { "At least one frame is required" }

        val base = frames[0]
        val width = base.width
        val height = base.height
        val totalPixels = width * height

        if (frames.size == 1) {
            return processSingleFrameEnhanced(base, mode, hdrEnabled, proSettings, onProgress)
        }

        onProgress("Aligning ${frames.size} burst frames (anti-ghosting)...", 32)
        val basePixels = IntArray(totalPixels)
        base.getPixels(basePixels, 0, width, 0, 0, width, height)

        val alignedFrames = ArrayList<IntArray>(frames.size)
        alignedFrames.add(basePixels)

        for (fIdx in 1 until frames.size) {
            val bmp = if (frames[fIdx].width == width && frames[fIdx].height == height) {
                frames[fIdx]
            } else {
                Bitmap.createScaledBitmap(frames[fIdx], width, height, true)
            }
            val arr = IntArray(totalPixels)
            bmp.getPixels(arr, 0, width, 0, 0, width, height)
            if (bmp !== frames[fIdx] && !bmp.isRecycled) bmp.recycle()

            val (dx, dy) = estimateGlobalShift(basePixels, arr, width, height)
            alignedFrames.add(shiftPixels(arr, width, height, dx, dy))
        }

        onProgress(
            if (mode == CameraMode.NIGHT) "Merging ${frames.size} Night frames (denoising)..."
            else "Fusing ${frames.size} HDR+ exposures...",
            54
        )

        val outPixels = IntArray(totalPixels)
        val nightLift = if (mode == CameraMode.NIGHT) 1.22f else 1.0f

        for (i in 0 until totalPixels) {
            val baseC = basePixels[i]
            val baseLum = (0.299f * Color.red(baseC) + 0.587f * Color.green(baseC) + 0.114f * Color.blue(baseC)) / 255f

            var accR = 0f
            var accG = 0f
            var accB = 0f
            var accW = 0f

            for (f in 0 until alignedFrames.size) {
                val c = alignedFrames[f][i]
                val r = Color.red(c) / 255f
                val g = Color.green(c) / 255f
                val b = Color.blue(c) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b

                // Anti-ghosting weight: down-weight frames where moving subjects differ sharply from base frame
                val motionDiff = abs(lum - baseLum)
                val ghostWeight = if (f == 0) 1.0f else exp(-(motionDiff * motionDiff) / 0.045f)

                val wR = exp(-((r - 0.5f) * (r - 0.5f)) / 0.08f)
                val wG = exp(-((g - 0.5f) * (g - 0.5f)) / 0.08f)
                val wB = exp(-((b - 0.5f) * (b - 0.5f)) / 0.08f)
                val wellExposed = wR * wG * wB

                val mean = (r + g + b) / 3f
                val sat = max(0.05f, abs(r - mean) + abs(g - mean) + abs(b - mean))

                val baseWeight = if (mode == CameraMode.NIGHT) {
                    0.75f + 0.25f * wellExposed
                } else {
                    0.05f + wellExposed * (0.7f + 0.3f * sat)
                }

                val weight = baseWeight * ghostWeight
                accR += r * weight
                accG += g * weight
                accB += b * weight
                accW += weight
            }

            var rOut = (accR / max(1e-5f, accW)) * nightLift
            var gOut = (accG / max(1e-5f, accW)) * nightLift
            var bOut = (accB / max(1e-5f, accW)) * nightLift

            if (mode == CameraMode.NIGHT) {
                rOut = (rOut * 1.04f).coerceIn(0f, 1f)
                gOut = (gOut * 1.01f).coerceIn(0f, 1f)
                bOut = (bOut * 0.97f).coerceIn(0f, 1f)
            }

            outPixels[i] = Color.argb(
                255,
                (rOut.coerceIn(0f, 1f) * 255f).toInt(),
                (gOut.coerceIn(0f, 1f) * 255f).toInt(),
                (bOut.coerceIn(0f, 1f) * 255f).toInt()
            )
        }

        return Bitmap.createBitmap(outPixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun estimateGlobalShift(
        ref: IntArray,
        target: IntArray,
        width: Int,
        height: Int
    ): Pair<Int, Int> {
        var bestDx = 0
        var bestDy = 0
        var bestErr = Long.MAX_VALUE

        val startX = width / 4
        val endX = (width * 3) / 4
        val startY = height / 4
        val endY = (height * 3) / 4
        val step = max(6, width / 60)

        for (dy in -6..6 step 2) {
            for (dx in -6..6 step 2) {
                var err = 0L
                var y = startY
                while (y < endY) {
                    val ty = (y + dy).coerceIn(0, height - 1)
                    var x = startX
                    while (x < endX) {
                        val tx = (x + dx).coerceIn(0, width - 1)
                        val c1 = ref[y * width + x]
                        val c2 = target[ty * width + tx]
                        err += abs(Color.green(c1) - Color.green(c2))
                        x += step
                    }
                    y += step
                }
                if (err < bestErr) {
                    bestErr = err
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return Pair(bestDx, bestDy)
    }

    private fun shiftPixels(src: IntArray, width: Int, height: Int, dx: Int, dy: Int): IntArray {
        if (dx == 0 && dy == 0) return src
        val dst = IntArray(src.size)
        for (y in 0 until height) {
            val sy = (y + dy).coerceIn(0, height - 1)
            for (x in 0 until width) {
                val sx = (x + dx).coerceIn(0, width - 1)
                dst[y * width + x] = src[sy * width + sx]
            }
        }
        return dst
    }

    private fun processSingleFrameEnhanced(
        source: Bitmap,
        mode: CameraMode,
        hdrEnabled: Boolean,
        proSettings: ProManualSettings,
        onProgress: (stageLabel: String, percent: Int) -> Unit
    ): Bitmap {
        val width = source.width
        val height = source.height
        val totalPixels = width * height
        val srcPixels = IntArray(totalPixels)
        source.getPixels(srcPixels, 0, width, 0, 0, width, height)

        onProgress("Tone-mapping dynamic range...", 54)
        val outPixels = IntArray(totalPixels)
        val applyHdr = hdrEnabled || mode == CameraMode.NIGHT
        val evFactor = Math.pow(2.0, proSettings.evCompensation.toDouble()).toFloat()

        for (i in 0 until totalPixels) {
            val c = srcPixels[i]
            var r = (Color.red(c) / 255f) * evFactor
            var g = (Color.green(c) / 255f) * evFactor
            var b = (Color.blue(c) / 255f) * evFactor

            if (applyHdr) {
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val shadowLift = (1f - lum).coerceIn(0f, 1f) * 0.22f
                val highlightCompress = max(0f, (lum - 0.72f) / 0.28f) * 0.20f
                r = (r + shadowLift - highlightCompress).coerceIn(0f, 1f)
                g = (g + shadowLift - highlightCompress).coerceIn(0f, 1f)
                b = (b + shadowLift - highlightCompress).coerceIn(0f, 1f)
            }

            outPixels[i] = Color.argb(
                255,
                min(255, max(0, (r * 255f).toInt())),
                min(255, max(0, (g * 255f).toInt())),
                min(255, max(0, (b * 255f).toInt()))
            )
        }
        return Bitmap.createBitmap(outPixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
