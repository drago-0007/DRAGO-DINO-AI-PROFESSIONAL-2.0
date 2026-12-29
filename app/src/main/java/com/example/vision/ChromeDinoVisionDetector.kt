package com.example.vision

import com.example.core.DetectionResult
import com.example.core.DetectionStatusTag
import com.example.core.DinoDetector
import com.example.core.GrayscaleFrame
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin computer-vision detector for the original Chrome Dinosaur game.
 *
 * Coordinates [DinoSceneAnalyzer] and [ObstacleClassifier] with temporal smoothing,
 * layout validation, light/dark theme adaptation, and multi-frame Game Over stagnation checks.
 */
class ChromeDinoVisionDetector(
    private val temporalWindowSize: Int = 5,
    private val enterGameThreshold: Float = 0.58f,
    private val exitGameThreshold: Float = 0.44f,
    private val requiredStagnantGameOverFrames: Int = 3,
) : DinoDetector {

    private val obstacleClassifier = ObstacleClassifier()
    private val recentConfidences = ArrayDeque<Float>()
    private val recentGameMatches = ArrayDeque<Boolean>()
    private val recentGroundRows = ArrayDeque<Int>()
    private var lastFrameTimestampMs: Long = 0L
    private var lockedGameState: Boolean = false
    private var stagnantGameOverFrames: Int = 0
    private var lastObstacleHash: Int = 0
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
        lastWidth = 0
        lastHeight = 0
        obstacleClassifier.reset()
    }

    override fun analyze(frame: GrayscaleFrame): DetectionResult {
        if (!frame.isValid) {
            return DetectionResult.unknown(
                timestampMs = frame.timestampMs,
                reason = "Invalid frame dimensions or timestamp",
            )
        }

        if (lastWidth != 0 && (lastWidth != frame.width || lastHeight != frame.height)) {
            recentGroundRows.clear()
            recentConfidences.clear()
            recentGameMatches.clear()
            stagnantGameOverFrames = 0
            lastObstacleHash = 0
            obstacleClassifier.reset()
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

        val isLandscape = w > h
        val topScan = (h * if (isLandscape) 0.12f else 0.16f).toInt().coerceAtLeast(1)
        val bottomScan = (h * if (isLandscape) 0.90f else 0.86f).toInt().coerceAtMost(h - 2)
        val stats = DinoSceneAnalyzer.sampleBackgroundStats(frame, w, topScan, bottomScan)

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

        val groundCandidate = DinoSceneAnalyzer.findGroundLine(
            frame = frame,
            w = w,
            topScan = topScan,
            bottomScan = bottomScan,
            bgLuma = bgLuma,
            contrastThreshold = fgContrastThreshold,
        )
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

        val dinoMatch = DinoSceneAnalyzer.detectDinosaur(
            frame = frame,
            w = w,
            laneTop = laneTop,
            groundY = groundY,
            bgLuma = bgLuma,
            contrastThreshold = fgContrastThreshold,
        )

        val searchStartX = if (dinoMatch != null) {
            (dinoMatch.rightX + max(4, w / 55)).coerceAtMost(w - 2)
        } else {
            (w * 0.24f).toInt()
        }
        val searchEndX = (w * 0.94f).toInt().coerceAtMost(w - 1)
        val dinoXNorm = dinoMatch?.let { ((it.leftX + it.rightX) * 0.5f) / w } ?: 0.14f

        val rawObstacles = obstacleClassifier.detectAndClassify(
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
        val obstaclesWithSpeed = obstacleClassifier.attachHorizontalSpeed(rawObstacles, frame.timestampMs)

        val gameOverMatch = DinoSceneAnalyzer.detectGameOverStructure(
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
}
