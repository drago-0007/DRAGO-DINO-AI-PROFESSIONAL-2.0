package com.example.vision

import com.example.core.GrayscaleFrame
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class BackgroundStats(
    val medianLuma: Int,
    val backgroundRatio: Float,
    val isDarkTheme: Boolean,
)

internal data class GroundLineCandidate(
    val rowY: Int,
    val coverage: Float,
)

internal data class DinoMatch(
    val leftX: Int,
    val rightX: Int,
    val score: Float,
)

internal data class GameOverMatch(
    val confidence: Float,
    val buttonXNorm: Float?,
    val buttonYNorm: Float?,
)

/**
 * Pure-Kotlin scene geometry analyzer extracted from ChromeDinoVisionDetector.
 * Handles background luminance estimation (light/dark themes), ground horizon detection,
 * dinosaur silhouette matching, and Game Over + restart button structural checks.
 */
internal object DinoSceneAnalyzer {

    fun sampleBackgroundStats(
        frame: GrayscaleFrame,
        w: Int,
        topScan: Int,
        bottomScan: Int,
    ): BackgroundStats {
        val bins = IntArray(32)
        var total = 0
        val stepX = max(1, w / 48)
        val stepY = max(1, (bottomScan - topScan) / 36)
        for (y in topScan until bottomScan step stepY) {
            for (x in 0 until w step stepX) {
                val luma = frame.luminanceAt(x, y)
                bins[(luma shr 3).coerceIn(0, 31)]++
                total++
            }
        }
        var bestBin = 0
        var bestCount = 0
        for (i in bins.indices) {
            if (bins[i] > bestCount) {
                bestCount = bins[i]
                bestBin = i
            }
        }
        var nearCount = 0
        for (i in max(0, bestBin - 1)..min(31, bestBin + 1)) {
            nearCount += bins[i]
        }
        val medianLuma = bestBin * 8 + 4
        val ratio = if (total > 0) nearCount.toFloat() / total.toFloat() else 0f
        return BackgroundStats(
            medianLuma = medianLuma,
            backgroundRatio = ratio,
            isDarkTheme = medianLuma < 110,
        )
    }

    fun findGroundLine(
        frame: GrayscaleFrame,
        w: Int,
        topScan: Int,
        bottomScan: Int,
        bgLuma: Int,
        contrastThreshold: Int,
    ): GroundLineCandidate? {
        val startX = (w * 0.06f).toInt()
        val endX = (w * 0.94f).toInt()
        val spanWidth = max(1, endX - startX)
        val minY = topScan + ((bottomScan - topScan) * 0.25f).toInt()
        val maxY = bottomScan

        var bestRow = -1
        var bestScore = 0f

        for (y in minY..maxY) {
            var fgCount = 0
            for (x in startX until endX) {
                if (abs(frame.luminanceAt(x, y) - bgLuma) >= contrastThreshold) {
                    fgCount++
                }
            }
            val coverage = fgCount.toFloat() / spanWidth.toFloat()
            if (coverage >= 0.45f) {
                var aboveFg = 0
                val aboveY = (y - 3).coerceAtLeast(topScan)
                for (x in startX until endX step 2) {
                    if (abs(frame.luminanceAt(x, aboveY) - bgLuma) >= contrastThreshold) {
                        aboveFg++
                    }
                }
                val aboveRatio = aboveFg.toFloat() / max(1, spanWidth / 2).toFloat()
                if (aboveRatio < 0.42f && coverage > bestScore) {
                    bestScore = coverage
                    bestRow = y
                }
            }
        }
        return if (bestRow >= 0) GroundLineCandidate(bestRow, bestScore) else null
    }

    fun detectDinosaur(
        frame: GrayscaleFrame,
        w: Int,
        laneTop: Int,
        groundY: Int,
        bgLuma: Int,
        contrastThreshold: Int,
    ): DinoMatch? {
        val minX = (w * 0.04f).toInt()
        val maxX = (w * 0.34f).toInt()
        val scanBottom = (groundY - 2).coerceAtLeast(laneTop + 1)
        val scanHeight = max(1, scanBottom - laneTop)

        var activeCols = 0
        var bestRunStart = -1
        var bestRunEnd = -1
        var curRunStart = -1

        for (x in minX..maxX) {
            var colFg = 0
            for (y in laneTop until scanBottom) {
                if (abs(frame.luminanceAt(x, y) - bgLuma) >= contrastThreshold) {
                    colFg++
                }
            }
            if (colFg >= max(2, scanHeight / 8)) {
                if (curRunStart == -1) curRunStart = x
                activeCols++
            } else if (curRunStart != -1) {
                if (x - curRunStart > bestRunEnd - bestRunStart) {
                    bestRunStart = curRunStart
                    bestRunEnd = x - 1
                }
                curRunStart = -1
            }
        }
        if (curRunStart != -1 && (maxX - curRunStart) > (bestRunEnd - bestRunStart)) {
            bestRunStart = curRunStart
            bestRunEnd = maxX
        }

        if (bestRunStart < 0 || bestRunEnd <= bestRunStart) return null
        val blobWidth = bestRunEnd - bestRunStart + 1
        val widthFraction = blobWidth.toFloat() / w.toFloat()
        if (widthFraction !in 0.025f..0.19f) return null

        var topY = scanBottom
        var bottomY = laneTop
        var fgPixels = 0
        for (y in laneTop until scanBottom) {
            for (x in bestRunStart..bestRunEnd) {
                if (abs(frame.luminanceAt(x, y) - bgLuma) >= contrastThreshold) {
                    if (y < topY) topY = y
                    if (y > bottomY) bottomY = y
                    fgPixels++
                }
            }
        }
        val blobHeight = (bottomY - topY + 1).coerceAtLeast(1)
        val fillDensity = fgPixels.toFloat() / max(1, blobWidth * blobHeight).toFloat()
        if (fillDensity !in 0.16f..0.88f || blobHeight < 6) return null

        val score = (0.55f + (fillDensity.coerceIn(0.2f, 0.7f) * 0.5f) + if (activeCols >= blobWidth) 0.1f else 0f)
            .coerceIn(0f, 1f)
        return DinoMatch(leftX = bestRunStart, rightX = bestRunEnd, score = score)
    }

    /**
     * Checks for Chrome Dino Game Over layout:
     * 1. Upper centered horizontal text band ("GAME OVER") with left/right symmetry.
     * 2. Lower centered compact square replay-icon blob directly below the text band.
     */
    fun detectGameOverStructure(
        frame: GrayscaleFrame,
        w: Int,
        h: Int,
        laneTop: Int,
        groundY: Int,
        bgLuma: Int,
        contrastThreshold: Int,
    ): GameOverMatch {
        val laneH = max(16, groundY - laneTop)
        val textTop = (laneTop - (laneH * 0.95f).toInt()).coerceAtLeast(2)
        val textBottom = (laneTop - (laneH * 0.40f).toInt()).coerceAtLeast(textTop + 4)
        val midX = w / 2
        val halfSpan = (w * 0.22f).toInt().coerceAtLeast(12)

        val leftDensity = regionDensity(frame, (midX - halfSpan).coerceAtLeast(0), textTop, midX, textBottom, bgLuma, contrastThreshold)
        val rightDensity = regionDensity(frame, midX, textTop, (midX + halfSpan).coerceAtMost(w - 1), textBottom, bgLuma, contrastThreshold)
        val outerLeftDensity = regionDensity(frame, (w * 0.04f).toInt(), textTop, (midX - halfSpan - 4).coerceAtLeast(1), textBottom, bgLuma, contrastThreshold)
        val outerRightDensity = regionDensity(frame, (midX + halfSpan + 4).coerceAtMost(w - 2), textTop, (w * 0.96f).toInt(), textBottom, bgLuma, contrastThreshold)

        val textBandValid = leftDensity in 0.08f..0.52f &&
            rightDensity in 0.08f..0.52f &&
            abs(leftDensity - rightDensity) <= 0.22f &&
            outerLeftDensity < 0.08f &&
            outerRightDensity < 0.08f

        if (!textBandValid) return GameOverMatch(0f, null, null)

        val iconHalfW = max(5, (w * 0.055f).toInt())
        val iconTop = (textBottom + 2).coerceAtMost(groundY - 6)
        val iconBottom = (iconTop + max(8, (laneH * 0.50f).toInt())).coerceAtMost(groundY - 2)
        val iconDensity = regionDensity(
            frame,
            (midX - iconHalfW).coerceAtLeast(0),
            iconTop,
            (midX + iconHalfW).coerceAtMost(w - 1),
            iconBottom,
            bgLuma,
            contrastThreshold,
        )
        val iconValid = iconDensity in 0.20f..0.85f
        if (!iconValid) return GameOverMatch(0.42f, null, null)

        val symmetryScore = 1f - (abs(leftDensity - rightDensity) / 0.25f).coerceIn(0f, 1f)
        val conf = (0.62f + symmetryScore * 0.22f + (iconDensity.coerceIn(0.25f, 0.70f) * 0.2f)).coerceIn(0f, 0.97f)
        val buttonY = ((iconTop + iconBottom) * 0.5f) / h.toFloat()
        return GameOverMatch(conf, 0.50f, buttonY)
    }

    private fun regionDensity(
        frame: GrayscaleFrame,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        bgLuma: Int,
        contrastThreshold: Int,
    ): Float {
        if (right <= left || bottom <= top) return 0f
        var fg = 0
        var total = 0
        for (y in top..bottom) {
            for (x in left..right) {
                total++
                if (abs(frame.luminanceAt(x, y) - bgLuma) >= contrastThreshold) fg++
            }
        }
        return if (total > 0) fg.toFloat() / total.toFloat() else 0f
    }
}
