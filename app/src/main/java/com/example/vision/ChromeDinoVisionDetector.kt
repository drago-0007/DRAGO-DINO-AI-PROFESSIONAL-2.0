package com.example.vision

import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DinoDetector
import com.example.domain.ObstacleCandidate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin computer-vision detector for the original Chrome Dinosaur game.
 *
 * Design principles:
 * - Rejects unrelated/colorful/cluttered screens as UNKNOWN.
 * - Adapts automatically between Chrome light theme and Chrome dark theme.
 * - Estimates the ground line dynamically rather than hardcoding device pixel coordinates.
 * - Applies temporal consistency + hysteresis across recent frames.
 * - Never fabricates game detection or scores.
 */
class ChromeDinoVisionDetector(
    private val temporalWindowSize: Int = 5,
    private val enterGameThreshold: Float = 0.58f,
    private val exitGameThreshold: Float = 0.44f,
) : DinoDetector {

    private val recentConfidences = ArrayDeque<Float>()
    private val recentGameMatches = ArrayDeque<Boolean>()
    private val recentGroundRows = ArrayDeque<Int>()
    private var lastFrameTimestampMs: Long = 0L
    private var lockedGameState: Boolean = false
    private var stagnantObstacleFrames: Int = 0
    private var lastObstacleHash: Int = 0

    override fun reset() {
        recentConfidences.clear()
        recentGameMatches.clear()
        recentGroundRows.clear()
        lastFrameTimestampMs = 0L
        lockedGameState = false
        stagnantObstacleFrames = 0
        lastObstacleHash = 0
    }

    override fun analyze(frame: GrayscaleFrame): DetectionResult {
        if (!frame.isValid) {
            return DetectionResult.unknown(
                timestampMs = frame.timestampMs,
                reason = "Invalid frame dimensions or timestamp",
            )
        }
        if (lastFrameTimestampMs > 0L && frame.timestampMs <= lastFrameTimestampMs) {
            return DetectionResult(
                gameDetected = false,
                dinosaurDetected = false,
                obstacleCandidates = emptyList(),
                gameOverDetected = false,
                confidence = 0f,
                frameTimestampMs = frame.timestampMs,
                groundLineYNormalized = null,
                isDarkThemeFrame = false,
                diagnosticReason = "Non-monotonic or duplicate frame timestamp",
                statusTag = DetectionStatusTag.STALE_FRAME,
            )
        }
        lastFrameTimestampMs = frame.timestampMs

        val w = frame.width
        val h = frame.height

        // Step 1: Sample background statistics across the game canvas region (avoiding top browser bar).
        val topScan = (h * 0.16f).toInt().coerceAtLeast(1)
        val bottomScan = (h * 0.88f).toInt().coerceAtMost(h - 2)
        val stats = sampleBackgroundStats(frame, w, topScan, bottomScan)

        // Chrome Dino has a very flat monochrome canvas background (either bright light mode or dark gray/black mode).
        // Reject busy photos, video frames, feeds, or mid-tone cluttered apps early.
        val isFlatMonochrome = stats.backgroundRatio >= 0.72f
        if (!isFlatMonochrome) {
            recordTemporalSample(matched = false, confidence = 0.08f, groundRow = null)
            return DetectionResult(
                gameDetected = false,
                dinosaurDetected = false,
                obstacleCandidates = emptyList(),
                gameOverDetected = false,
                confidence = smoothedConfidence(),
                frameTimestampMs = frame.timestampMs,
                groundLineYNormalized = null,
                isDarkThemeFrame = stats.isDarkTheme,
                diagnosticReason = "Screen is not a flat monochrome Dino canvas (bg ${(stats.backgroundRatio * 100).toInt()}%)",
                statusTag = DetectionStatusTag.REJECTED_SCREEN,
            )
        }

        val bgLuma = stats.medianLuma
        val fgContrastThreshold = if (stats.isDarkTheme) 34 else 38

        // Step 2: Locate horizontal ground line inside the playfield viewport.
        val groundCandidate = findGroundLine(frame, w, topScan, bottomScan, bgLuma, fgContrastThreshold)
        if (groundCandidate == null) {
            recordTemporalSample(matched = false, confidence = 0.16f, groundRow = null)
            return DetectionResult(
                gameDetected = false,
                dinosaurDetected = false,
                obstacleCandidates = emptyList(),
                gameOverDetected = false,
                confidence = smoothedConfidence(),
                frameTimestampMs = frame.timestampMs,
                groundLineYNormalized = null,
                isDarkThemeFrame = stats.isDarkTheme,
                diagnosticReason = "Ground horizon line not found",
                statusTag = DetectionStatusTag.UNKNOWN,
            )
        }

        val groundY = stabilizeGroundRow(groundCandidate.rowY)
        val laneHeight = max(22, (h * 0.19f).toInt())
        val laneTop = (groundY - laneHeight).coerceAtLeast(topScan)

        // Step 3: Detect the dinosaur silhouette band on the left portion of the playfield.
        val dinoMatch = detectDinosaur(frame, w, laneTop, groundY, bgLuma, fgContrastThreshold)

        // Step 4: Detect obstacle clusters ahead of the dinosaur.
        val searchStartX = if (dinoMatch != null) {
            (dinoMatch.rightX + max(4, w / 55)).coerceAtMost(w - 2)
        } else {
            (w * 0.24f).toInt()
        }
        val searchEndX = (w * 0.94f).toInt().coerceAtMost(w - 1)
        val dinoXNorm = dinoMatch?.let { ((it.leftX + it.rightX) * 0.5f) / w } ?: 0.14f

        val obstacles = detectObstacles(
            frame = frame,
            w = w,
            h = h,
            startX = searchStartX,
            endX = searchEndX,
            laneTop = laneTop,
            groundY = groundY,
            bgLuma = bgLuma,
            contrastThreshold = fgContrastThreshold,
            dinoNormX = dinoXNorm,
        )

        // Step 5: Check for centered "GAME OVER" + restart button silhouette.
        val gameOverPattern = detectGameOverBanner(
            frame = frame,
            w = w,
            laneTop = laneTop,
            groundY = groundY,
            bgLuma = bgLuma,
            contrastThreshold = fgContrastThreshold,
        )

        val currentObstacleHash = obstacles.fold(0) { acc, o ->
            acc * 31 + (o.normalizedLeft * 100).toInt()
        }
        if (gameOverPattern && currentObstacleHash == lastObstacleHash) {
            stagnantObstacleFrames++
        } else {
            stagnantObstacleFrames = 0
        }
        lastObstacleHash = currentObstacleHash
        val confirmedGameOver = gameOverPattern && (stagnantObstacleFrames >= 1 || obstacles.isEmpty())

        // Step 6: Compute raw confidence combining flat canvas + ground line strength + dino silhouette.
        val groundScore = groundCandidate.coverage.coerceIn(0f, 1f)
        val dinoScore = dinoMatch?.score ?: 0f
        val bgScore = stats.backgroundRatio.coerceIn(0f, 1f)
        val rawConfidence = (bgScore * 0.30f + groundScore * 0.35f + dinoScore * 0.35f)
            .coerceIn(0f, 0.99f)

        val rawMatch = dinoMatch != null && groundScore >= 0.48f && rawConfidence >= exitGameThreshold
        recordTemporalSample(matched = rawMatch, confidence = rawConfidence, groundRow = groundCandidate.rowY)

        val smoothed = smoothedConfidence()
        val consistentMatches = recentGameMatches.count { it }
        lockedGameState = if (lockedGameState) {
            smoothed >= exitGameThreshold && consistentMatches >= 1
        } else {
            smoothed >= enterGameThreshold && consistentMatches >= min(2, recentGameMatches.size)
        }

        val tag = when {
            lockedGameState && confirmedGameOver -> DetectionStatusTag.GAME_OVER
            lockedGameState -> DetectionStatusTag.GAME_ACTIVE
            rawMatch -> DetectionStatusTag.GAME_CANDIDATE
            else -> DetectionStatusTag.UNKNOWN
        }

        val reason = when (tag) {
            DetectionStatusTag.GAME_OVER -> "Game over banner & ground line confirmed"
            DetectionStatusTag.GAME_ACTIVE -> {
                if (obstacles.isEmpty()) {
                    "Dino horizon locked; lane clear"
                } else {
                    "Dino horizon locked; ${obstacles.size} obstacle candidate(s)"
                }
            }
            DetectionStatusTag.GAME_CANDIDATE -> "Candidate detected; confirming across frames"
            else -> if (dinoMatch == null) {
                "Ground line seen, waiting for Dino silhouette"
            } else {
                "Insufficient confidence (${(smoothed * 100).toInt()}%)"
            }
        }

        return DetectionResult(
            gameDetected = lockedGameState,
            dinosaurDetected = dinoMatch != null,
            obstacleCandidates = if (lockedGameState) obstacles else emptyList(),
            gameOverDetected = lockedGameState && confirmedGameOver,
            confidence = smoothed,
            frameTimestampMs = frame.timestampMs,
            groundLineYNormalized = groundY.toFloat() / h.toFloat(),
            isDarkThemeFrame = stats.isDarkTheme,
            diagnosticReason = reason,
            statusTag = tag,
            dinoNormalizedX = if (dinoMatch != null) dinoXNorm else null,
        )
    }

    private fun sampleBackgroundStats(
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
        // Combine adjacent bins around the mode to allow subtle anti-aliasing/compression noise.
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

    private fun findGroundLine(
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
                // Ensure this is a thin horizon line rather than a solid filled rectangle.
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

    private fun detectDinosaur(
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
        var firstX = -1
        var lastX = -1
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
            val isFgCol = colFg >= max(2, scanHeight / 8)
            if (isFgCol) {
                if (curRunStart == -1) curRunStart = x
                if (firstX == -1) firstX = x
                lastX = x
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

        // Check vertical bounding height inside the dino column range.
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

    private fun detectObstacles(
        frame: GrayscaleFrame,
        w: Int,
        h: Int,
        startX: Int,
        endX: Int,
        laneTop: Int,
        groundY: Int,
        bgLuma: Int,
        contrastThreshold: Int,
        dinoNormX: Float,
    ): List<ObstacleCandidate> {
        val scanBottom = (groundY - 2).coerceAtLeast(laneTop + 1)
        val results = mutableListOf<ObstacleCandidate>()
        var inCluster = false
        var clusterStart = 0
        var clusterTop = scanBottom
        var clusterBottom = laneTop
        var clusterFg = 0

        fun flushCluster(clusterEnd: Int) {
            val width = clusterEnd - clusterStart + 1
            val height = (clusterBottom - clusterTop + 1).coerceAtLeast(1)
            val isReasonableSize = width >= max(3, w / 80) && height >= 6 && width <= (w * 0.24f).toInt()
            val density = clusterFg.toFloat() / max(1, width * height).toFloat()
            if (isReasonableSize && density >= 0.18f) {
                val clearanceFromGround = (groundY - clusterBottom).coerceAtLeast(0)
                val isAerial = clearanceFromGround > max(5, (scanBottom - laneTop) / 4)
                val normLeft = clusterStart.toFloat() / w.toFloat()
                results.add(
                    ObstacleCandidate(
                        normalizedLeft = normLeft,
                        normalizedRight = clusterEnd.toFloat() / w.toFloat(),
                        normalizedTop = clusterTop.toFloat() / h.toFloat(),
                        normalizedBottom = clusterBottom.toFloat() / h.toFloat(),
                        distanceFromDino = (normLeft - dinoNormX).coerceAtLeast(0f),
                        isAerial = isAerial,
                    ),
                )
            }
        }

        for (x in startX..endX) {
            var colTop = scanBottom
            var colBottom = laneTop
            var colFg = 0
            for (y in laneTop until scanBottom) {
                if (abs(frame.luminanceAt(x, y) - bgLuma) >= contrastThreshold) {
                    if (y < colTop) colTop = y
                    if (y > colBottom) colBottom = y
                    colFg++
                }
            }
            if (colFg >= 2) {
                if (!inCluster) {
                    inCluster = true
                    clusterStart = x
                    clusterTop = colTop
                    clusterBottom = colBottom
                    clusterFg = colFg
                } else {
                    clusterTop = min(clusterTop, colTop)
                    clusterBottom = max(clusterBottom, colBottom)
                    clusterFg += colFg
                }
            } else if (inCluster) {
                flushCluster(x - 1)
                inCluster = false
            }
        }
        if (inCluster) {
            flushCluster(endX)
        }
        return results
    }

    private fun detectGameOverBanner(
        frame: GrayscaleFrame,
        w: Int,
        laneTop: Int,
        groundY: Int,
        bgLuma: Int,
        contrastThreshold: Int,
    ): Boolean {
        val bannerTop = (laneTop - (groundY - laneTop)).coerceAtLeast(1)
        val bannerBottom = (laneTop + ((groundY - laneTop) * 0.45f).toInt()).coerceAtMost(groundY - 2)
        if (bannerBottom <= bannerTop) return false

        val left = (w * 0.30f).toInt()
        val right = (w * 0.70f).toInt()
        var fgPixels = 0
        var totalPixels = 0
        for (y in bannerTop..bannerBottom) {
            for (x in left..right) {
                totalPixels++
                if (abs(frame.luminanceAt(x, y) - bgLuma) >= contrastThreshold) {
                    fgPixels++
                }
            }
        }
        val ratio = if (totalPixels > 0) fgPixels.toFloat() / totalPixels.toFloat() else 0f
        // GAME OVER text + centered replay icon yields modest structured foreground density in center band.
        return ratio in 0.06f..0.38f
    }

    private fun recordTemporalSample(matched: Boolean, confidence: Float, groundRow: Int?) {
        recentConfidences.addLast(confidence)
        recentGameMatches.addLast(matched)
        if (groundRow != null) {
            recentGroundRows.addLast(groundRow)
            while (recentGroundRows.size > temporalWindowSize) recentGroundRows.removeFirst()
        }
        while (recentConfidences.size > temporalWindowSize) recentConfidences.removeFirst()
        while (recentGameMatches.size > temporalWindowSize) recentGameMatches.removeFirst()
    }

    private fun smoothedConfidence(): Float {
        if (recentConfidences.isEmpty()) return 0f
        var sum = 0f
        for (c in recentConfidences) sum += c
        return (sum / recentConfidences.size).coerceIn(0f, 1f)
    }

    private fun stabilizeGroundRow(candidate: Int): Int {
        if (recentGroundRows.isEmpty()) return candidate
        val sorted = recentGroundRows.sorted()
        val median = sorted[sorted.size / 2]
        return if (abs(candidate - median) <= 4) median else candidate
    }

    private data class BackgroundStats(
        val medianLuma: Int,
        val backgroundRatio: Float,
        val isDarkTheme: Boolean,
    )

    private data class GroundLineCandidate(
        val rowY: Int,
        val coverage: Float,
    )

    private data class DinoMatch(
        val leftX: Int,
        val rightX: Int,
        val score: Float,
    )
}
