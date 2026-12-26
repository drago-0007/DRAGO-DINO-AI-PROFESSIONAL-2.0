package com.example

import com.example.domain.DetectionStatusTag
import com.example.vision.ChromeDinoVisionDetector
import com.example.vision.GrayscaleFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeDinoVisionDetectorTest {

    private fun buildSyntheticDinoFrame(
        width: Int = 240,
        height: Int = 180,
        timestampMs: Long,
        darkTheme: Boolean = false,
        includeObstacle: Boolean = true,
        obstacleX: Int = 120,
    ): GrayscaleFrame {
        val bg = (if (darkTheme) 32 else 247).toByte()
        val fg = (if (darkTheme) 190 else 80).toByte()
        val pixels = ByteArray(width * height) { bg }

        fun fillRect(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in y0.coerceAtLeast(0)..y1.coerceAtMost(height - 1)) {
                for (x in x0.coerceAtLeast(0)..x1.coerceAtMost(width - 1)) {
                    pixels[y * width + x] = fg
                }
            }
        }

        // Ground line near 68% viewport height
        val groundY = (height * 0.68f).toInt()
        fillRect(10, groundY, width - 10, groundY)

        // Dino silhouette (left-side band above ground)
        fillRect(28, groundY - 24, 42, groundY - 3)
        fillRect(36, groundY - 30, 48, groundY - 18)

        // Optional cactus obstacle ahead of dino
        if (includeObstacle) {
            fillRect(obstacleX, groundY - 22, obstacleX + 10, groundY - 3)
        }
        return GrayscaleFrame(width, height, timestampMs, pixels)
    }

    @Test
    fun `rejects invalid frame dimensions and non-monotonic timestamps`() {
        val detector = ChromeDinoVisionDetector()
        val tiny = GrayscaleFrame(64, 48, 1_000L, ByteArray(64 * 48))
        assertFalse(detector.analyze(tiny).gameDetected)
        assertEquals(DetectionStatusTag.UNKNOWN, detector.analyze(tiny).statusTag)

        val valid = buildSyntheticDinoFrame(timestampMs = 2_000L)
        detector.analyze(valid)
        val duplicateTs = detector.analyze(buildSyntheticDinoFrame(timestampMs = 2_000L))
        assertEquals(DetectionStatusTag.STALE_FRAME, duplicateTs.statusTag)
    }

    @Test
    fun `rejects cluttered non-dino screen`() {
        val detector = ChromeDinoVisionDetector()
        val w = 240
        val h = 180
        val noisy = ByteArray(w * h) { i -> ((i * 53 + (i / w) * 97) % 256).toByte() }
        val res = detector.analyze(GrayscaleFrame(w, h, 1_000L, noisy))
        assertFalse(res.gameDetected)
        assertEquals(DetectionStatusTag.REJECTED_SCREEN, res.statusTag)
    }

    @Test
    fun `locks onto light theme and detects obstacle across temporal window`() {
        val detector = ChromeDinoVisionDetector()
        detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_000L, darkTheme = false, obstacleX = 130))
        val second = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_100L, darkTheme = false, obstacleX = 122))
        assertTrue(second.gameDetected)
        assertTrue(second.dinosaurDetected)
        assertFalse(second.isDarkThemeFrame)
        assertTrue(second.obstacleCandidates.isNotEmpty())
    }

    @Test
    fun `adapts to dark theme Dino canvas`() {
        val detector = ChromeDinoVisionDetector()
        detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_000L, darkTheme = true, obstacleX = 140))
        val second = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_100L, darkTheme = true, obstacleX = 130))
        assertTrue(second.gameDetected)
        assertTrue(second.isDarkThemeFrame)
        assertTrue(second.obstacleCandidates.isNotEmpty())
    }
}
