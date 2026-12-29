package com.example.vision

import com.example.core.GrayscaleFrame
import com.example.core.ObstacleCandidate
import com.example.core.ObstacleType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin obstacle cluster detector, Bird/Cactus/Unknown multi-feature classifier,
 * and cross-frame horizontal velocity estimator.
 */
internal class ObstacleClassifier {
    private var lastNearestObstacleLeft: Float? = null
    private var lastNearestObstacleTsMs: Long = 0L

    fun reset() {
        lastNearestObstacleLeft = null
        lastNearestObstacleTsMs = 0L
    }

    fun detectAndClassify(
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

    fun attachHorizontalSpeed(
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
}
