package com.example.vision

import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DinoDetector
import com.example.domain.ObstacleCandidate
import com.example.domain.ObstacleType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin computer-vision detector for the original Chrome Dinosaur game.
 *
 * Improvements in v2:
 * - Explicit layout validation (rejects unsupported aspect ratios/tiny split windows).
 * - Multi-feature Bird vs. Cactus classification (clearance, aspect ratio, fill density, vertical span)
 *   with explicit confidence scoring; uncertain obstacles are marked UNKNOWN_OBSTACLE.
 * - Cross-frame horizontal velocity estimation for adaptive jump timing.
 * - Multi-frame Game Over validation requiring BOTH centered text-band symmetry AND a dense
 *   centered restart-icon blob AND stagnant obstacle motion across >= 3 consecutive frames.
 * - Exports detected restart button normalized coordinates instead of using hardcoded tap points.
 * - Adapts automatically between Chrome light theme and Chrome dark theme.
 */
class ChromeDinoVisionDetector(
    private val temporalWindowSize: Int = 5,
    private val enterGameThreshold: Float = 0.58f,
    private val exitGameThreshold: Float = 0.44f,
    private val requiredStagnantGameOverFrames: Int = 3,
) : DinoDetector {

    private val recentConfidences = ArrayDeque<Float>()
    private val recentGameMatches = ArrayDeque<Boolean>()
    private val recentGroundRows = ArrayDeque<Int>()
    private var lastFrameTimestampMs: Long = 0L
    private var lockedGameState: Boolean = false
    private var stagnantGameOverFrames: Int = 0
    private var lastObstacleHash: Int = 0
    private var lastNearestObstacleLeft: Float? = null
    private var lastNearestObstacleTsMs: Long = 0L
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0

    override fun reset() {
        recentConfidences.clear()
        recentGameMatches.clear()
        recentGroundRows.clear()
        lastFrameTimestampMs = 0L
        lockedGameState = false
        stagnantGameOverFrames = 0
        lastObstacleHash = 0
        lastNearestObstacleLeft = null
        lastNearestObstacleTsMs = 0L
        lastWidth = 0
        lastHeight = 0
    }

    override fun analyze(frame: GrayscaleFrame): DetectionResult {
        if (!frame.isValid) {
            return DetectionResult.unknown(
                timestampMs = frame.timestampMs,
                reason = "Invalid frame dimensions or timestamp",
            )
        }

        // Detect orientation / resolution switch and cleanly reset temporal history.
        if (lastWidth != 0 && (lastWidth != frame.width || lastHeight != frame.height)) {
            recentGroundRows.clear()
            recentConfidences.clear()
            recentGameMatches.clear()
            stagnantGameOverFrames = 0
            lastObstacleHash = 0
            lastNearestObstacleLeft = null
            lastNearestObstacleTsMs = 0L
        }
        lastWidth = frame.width
        lastHeight = frame.height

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
                frameWidth = frame.width,
                frameHeight = frame.height,
            )
        }
        lastFrameTimestampMs = frame.timestampMs

        val w = frame.width
        val h = frame.height
        val aspect = w.toFloat() / h.toFloat()
        // Reject extreme aspect ratios (e.g. tiny split-screen bars).
        if (aspect < 0.35f || aspect > 3.2f) {
            return DetectionResult(
                gameDetected = false,
                dinosaurDetected = false,
                obstacleCandidates = emptyList(),
                gameOverDetected = false,
                confidence = 0f,
                frameTimestampMs = frame.timestampMs,
                groundLineYNormalized = null,
                isDarkThemeFrame = false,
                diagnosticReason = "Unsupported screen aspect ratio (${String.format(Locale.US, "%.2f", aspect)})",
                statusTag = DetectionStatusTag.UNSUPPORTED_LAYOUT,
                frameWidth = w,
                frameHeight = h,
            )
        }

        // Adaptive viewport scan skipping browser toolbar and bottom gesture bar.
        val isLandscape = w > h
        val topScan = (h * if (isLandscape) 0.12f else 0.16f).toInt().coerceAtLeast(1)
        val bottomScan = (h * if (isLandscape) 0.90f else 0.86f).toInt().coerceAtMost(h - 2)
        val stats = sampleBackgroundStats(frame, w, topScan, bottomScan)

        if (stats.backgroundRatio < 0.72f) {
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
                diagnosticReason = "Non-Dino screen rejected (flat bg ${(stats.backgroundRatio * 100).toInt()}%)",
                statusTag = DetectionStatusTag.REJECTED_SCREEN,
                frameWidth = w,
                frameHeight = h,
            )
        }

        val bgLuma = stats.medianLuma
        val fgContrastThreshold = if (stats.isDarkTheme) 34 else 38

        val groundCandidate = findGroundLine(frame, w, topScan, bottomScan, bgLuma, fgContrastThreshold)
        if (groundCandidate == null) {
            recordTemporalSample(matched = false, confidence = 0.15f, groundRow = null)
            return DetectionResult(
                gameDetected = false,
                dinosaurDetected = false,
                obstacleCandidates = emptyList(),
                gameOverDetected = false,
                confidence = smoothedConfidence(),
                frameTimestampMs = frame.timestampMs,
                groundLineYNormalized = null,
                isDarkThemeFrame = stats.isDarkTheme,
                diagnosticReason = "Ground horizon line not detected",
                statusTag = DetectionStatusTag.UNKNOWN,
                frameWidth = w,
                frameHeight = h,
            )
        }

        val groundY = stabilizeGroundRow(groundCandidate.rowY)
        val laneHeight = max(24, (h * if (isLandscape) 0.24f else 0.19f).toInt())
        val laneTop = (groundY - laneHeight).coerceAtLeast(topScan)

        val dinoMatch = detectDinosaur(frame, w, laneTop, groundY, bgLuma, fgContrastThreshold)

        val searchStartX = if (dinoMatch != null) {
            (dinoMatch.rightX + max(4, w / 55)).coerceAtMost(w - 2)
        } else {
            (w * 0.24f).toInt()
        }
        val searchEndX = (w * 0.94f).toInt().coerceAtMost(w - 1)
        val dinoXNorm = dinoMatch?.let { ((it.leftX + it.rightX) * 0.5f) / w } ?: 0.14f

        val rawObstacles = detectAndClassifyObstacles(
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

        val obstaclesWithSpeed = attachHorizontalSpeed(rawObstacles, frame.timestampMs)

        // Strict Game Over recognition: requires flanking text symmetry + centered replay icon blob + stagnation.
        val gameOverMatch = detectGameOverStructure(
            frame = frame,
            w = w,
            h = h,
            laneTop = laneTop,
            groundY = groundY,
            bgLuma = bgLuma,
            contrastThreshold = fgContrastThreshold,
        )

        val currentObstacleHash = obstaclesWithSpeed.fold(0) { acc, o ->
            acc * 31 + (o.normalizedLeft * 100).toInt()
        }
        if (gameOverMatch.confidence >= 0.58f && currentObstacleHash == lastObstacleHash) {
            stagnantGameOverFrames++
        } else {
            stagnantGameOverFrames = 0
        }
        lastObstacleHash = currentObstacleHash
        val confirmedGameOver = gameOverMatch.confidence >= 0.68f &&
            stagnantGameOverFrames >= requiredStagnantGameOverFrames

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
            DetectionStatusTag.GAME_OVER -> "Game Over & restart button confirmed (${stagnantGameOverFrames}f)"
            DetectionStatusTag.GAME_ACTIVE -> {
                if (obstaclesWithSpeed.isEmpty()) {
                    "Horizon locked; lane clear"
                } else {
                    val nearest = obstaclesWithSpeed.minByOrNull { it.distanceFromDino }
                    "Locked; ${obstaclesWithSpeed.size} obstacle(s), nearest=${nearest?.type?.name}"
                }
            }
            DetectionStatusTag.GAME_CANDIDATE -> "Calibrating — confirming Dino across frames"
            else -> if (dinoMatch == null) {
                "Ground line seen, waiting for Dino silhouette"
            } else {
                "Low confidence (${(smoothed * 100).toInt()}%)"
            }
        }

        return DetectionResult(
            gameDetected = lockedGameState,
            dinosaurDetected = dinoMatch != null,
            obstacleCandidates = if (lockedGameState) obstaclesWithSpeed else emptyList(),
            gameOverDetected = lockedGameState && confirmedGameOver,
            confidence = smoothed,
            frameTimestampMs = frame.timestampMs,
            groundLineYNormalized = groundY.toFloat() / h.toFloat(),
            isDarkThemeFrame = stats.isDarkTheme,
            diagnosticReason = reason,
            statusTag = tag,
            dinoNormalizedX = if (dinoMatch != null) dinoXNorm else null,
            gameOverConfidence = if (confirmedGameOver) gameOverMatch.confidence else 0f,
            restartButtonNormalizedX = if (confirmedGameOver) gameOverMatch.buttonXNorm else null,
            restartButtonNormalizedY = if (confirmedGameOver) gameOverMatch.buttonYNorm else null,
            frameWidth = w,
            frameHeight = h,
        )
    }

    private fun attachHorizontalSpeed(
        obstacles: List<ObstacleCandidate>,
        nowMs: Long,
    ): List<ObstacleCandidate> {
        val nearest = obstacles.minByOrNull { it.distanceFromDino } ?: run {
            lastNearestObstacleLeft = null
            lastNearestObstacleTsMs = nowMs
            return obstacles
        }
        val prevX = lastNearestObstacleLeft
        val dtSec = ((nowMs - lastNearestObstacleTsMs) / 1000f).coerceAtLeast(0.016f)
        val speed = if (prevX != null && nowMs > lastNearestObstacleTsMs && dtSec < 0.8f) {
            ((prevX - nearest.normalizedLeft) / dtSec).coerceIn(0f, 1.5f)
        } else {
            0f
        }
        lastNearestObstacleLeft = nearest.normalizedLeft
        lastNearestObstacleTsMs = nowMs
        return obstacles.map { o ->
            if (o === nearest) o.copy(estimatedSpeedPerSec = speed) else o
        }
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

    private fun detectAndClassifyObstacles(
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
        val laneSpan = max(1, scanBottom - laneTop)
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
            if (!isReasonableSize || density < 0.18f) return

            val aspectRatio = width.toFloat() / height.toFloat()
            val clearanceNorm = (groundY - clusterBottom).coerceAtLeast(0).toFloat() / laneSpan.toFloat()

            // Multi-feature Bird vs. Cactus classifier
            val isGrounded = clearanceNorm <= 0.20f
            val isElevated = clearanceNorm >= 0.26f
            val type: ObstacleType
            val conf: Float
            when {
                isGrounded && density >= 0.25f && aspectRatio <= 2.4f -> {
                    type = ObstacleType.CACTUS
                    conf = (0.62f + (if (aspectRatio <= 1.35f) 0.20f else 0.08f) + (if (density >= 0.40f) 0.10f else 0f))
                        .coerceIn(0f, 0.96f)
                }
                isElevated && aspectRatio >= 0.95f && density in 0.20f..0.78f -> {
                    type = ObstacleType.BIRD
                    conf = (0.60f + (if (aspectRatio >= 1.25f) 0.20f else 0.08f) + (if (clearanceNorm >= 0.35f) 0.10f else 0f))
                        .coerceIn(0f, 0.95f)
                }
                else -> {
                    type = ObstacleType.UNKNOWN_OBSTACLE
                    conf = 0.35f
                }
            }

            val normLeft = clusterStart.toFloat() / w.toFloat()
            results.add(
                ObstacleCandidate(
                    normalizedLeft = normLeft,
                    normalizedRight = clusterEnd.toFloat() / w.toFloat(),
                    normalizedTop = clusterTop.toFloat() / h.toFloat(),
                    normalizedBottom = clusterBottom.toFloat() / h.toFloat(),
                    distanceFromDino = (normLeft - dinoNormX).coerceAtLeast(0f),
                    type = type,
                    confidence = conf,
                    aspectRatio = aspectRatio,
                    fillDensity = density,
                ),
            )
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
        if (inCluster) flushCluster(endX)
        return results
    }

    /**
     * Checks for Chrome Dino Game Over layout:
     * 1. Upper centered horizontal text band ("GAME OVER") with left/right symmetry.
     * 2. Lower centered compact square replay-icon blob directly below the text band.
     */
    private fun detectGameOverStructure(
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

        // Check compact centered replay button below the text banner.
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

    private data class GameOverMatch(
        val confidence: Float,
        val buttonXNorm: Float?,
        val buttonYNorm: Float?,
    )
}
