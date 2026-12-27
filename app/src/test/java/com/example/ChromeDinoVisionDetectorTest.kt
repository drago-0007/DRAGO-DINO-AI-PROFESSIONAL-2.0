package com.example

import com.example.domain.DetectionStatusTag
import com.example.domain.ObstacleType
import com.example.vision.ChromeDinoVisionDetector
import com.example.vision.GrayscaleFrame
import com.example.vision.RgbaToGrayscaleConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ChromeDinoVisionDetectorTest {

    private fun buildSyntheticDinoFrame(
        width: Int = 240,
        height: Int = 180,
        timestampMs: Long,
        darkTheme: Boolean = false,
        includeCactus: Boolean = false,
        includeBird: Boolean = false,
        includeGameOver: Boolean = false,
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

        val groundY = (height * 0.68f).toInt()
        fillRect(10, groundY, width - 10, groundY)
        // Dino silhouette
        fillRect(28, groundY - 24, 42, groundY - 3)
        fillRect(36, groundY - 30, 48, groundY - 18)

        if (includeCactus) {
            fillRect(obstacleX, groundY - 22, obstacleX + 10, groundY - 3)
        }
        if (includeBird) {
            // Realistic winged aerial bird silhouette (elevated above ground, fill density ~0.55)
            fillRect(obstacleX, groundY - 23, obstacleX + 22, groundY - 20)
            fillRect(obstacleX + 6, groundY - 29, obstacleX + 12, groundY - 23)
            fillRect(obstacleX + 10, groundY - 20, obstacleX + 14, groundY - 17)
        }
        if (includeGameOver) {
            val laneTop = groundY - 34
            val textTop = laneTop - 30
            val textBottom = laneTop - 16
            // Symmetrical centered GAME OVER letter bars
            for (x in (width / 2 - 44) until (width / 2 + 44) step 6) {
                fillRect(x, textTop, x + 2, textBottom)
            }
            // Centered compact replay button directly below text band
            fillRect(width / 2 - 9, textBottom + 3, width / 2 + 9, textBottom + 15)
        }
        return GrayscaleFrame(width, height, timestampMs, pixels)
    }

    @Test
    fun `rejects invalid dimensions, extreme aspect ratios, and duplicate timestamps`() {
        val detector = ChromeDinoVisionDetector()
        assertEquals(DetectionStatusTag.UNKNOWN, detector.analyze(GrayscaleFrame(64, 48, 1_000L, ByteArray(64 * 48))).statusTag)
        assertEquals(DetectionStatusTag.UNSUPPORTED_LAYOUT, detector.analyze(GrayscaleFrame(480, 120, 1_500L, ByteArray(480 * 120))).statusTag)

        detector.analyze(buildSyntheticDinoFrame(timestampMs = 2_000L))
        assertEquals(DetectionStatusTag.STALE_FRAME, detector.analyze(buildSyntheticDinoFrame(timestampMs = 2_000L)).statusTag)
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
    fun `classifies cactus and bird distinctly across frames`() {
        val detector = ChromeDinoVisionDetector()
        detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_000L, includeCactus = true, obstacleX = 132))
        val cactusRes = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_100L, includeCactus = true, obstacleX = 122))
        assertTrue(cactusRes.gameDetected)
        assertEquals(ObstacleType.CACTUS, cactusRes.obstacleCandidates.first().type)
        assertTrue(cactusRes.obstacleCandidates.first().estimatedSpeedPerSec > 0f)

        val birdDetector = ChromeDinoVisionDetector()
        birdDetector.analyze(buildSyntheticDinoFrame(timestampMs = 2_000L, darkTheme = true, includeBird = true, obstacleX = 136))
        val birdRes = birdDetector.analyze(buildSyntheticDinoFrame(timestampMs = 2_100L, darkTheme = true, includeBird = true, obstacleX = 126))
        assertTrue(birdRes.gameDetected)
        assertTrue(birdRes.isDarkThemeFrame)
        assertEquals(ObstacleType.BIRD, birdRes.obstacleCandidates.first().type)
    }

    @Test
    fun `requires multiple stagnant frames to confirm Game Over and reports button position`() {
        val detector = ChromeDinoVisionDetector(requiredStagnantGameOverFrames = 3)
        val f1 = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_000L, includeGameOver = true, includeCactus = true, obstacleX = 150))
        val f2 = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_100L, includeGameOver = true, includeCactus = true, obstacleX = 150))
        val f3 = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_200L, includeGameOver = true, includeCactus = true, obstacleX = 150))
        val f4 = detector.analyze(buildSyntheticDinoFrame(timestampMs = 1_300L, includeGameOver = true, includeCactus = true, obstacleX = 150))
        assertFalse(f1.gameOverDetected)
        assertFalse(f2.gameOverDetected)
        assertFalse(f3.gameOverDetected)
        assertTrue(f4.gameOverDetected)
        assertNotNull(f4.restartButtonNormalizedX)
        assertNotNull(f4.restartButtonNormalizedY)
    }

    @Test
    fun `triple buffered converter rotates three ring slots safely, resets cleanly, and rejects bad stride`() {
        val converter = RgbaToGrayscaleConverter(targetWidth = 160)
        val w = 160
        val h = 120
        val bytes = ByteBuffer.allocateDirect(w * h * 4)
        for (i in 0 until w * h) {
            bytes.put(200.toByte()).put(200.toByte()).put(200.toByte()).put(255.toByte())
        }
        bytes.flip()
        assertEquals(null, converter.convert(bytes, 100, 100, 4, 400, 1_000L))
        val frame1 = converter.convert(bytes, w, h, 4, w * 4, 1_000L)
        val frame2 = converter.convert(bytes, w, h, 4, w * 4, 1_100L)
        val frame3 = converter.convert(bytes, w, h, 4, w * 4, 1_200L)
        val frame4 = converter.convert(bytes, w, h, 4, w * 4, 1_300L)
        assertNotNull(frame1)
        assertNotNull(frame2)
        assertNotNull(frame3)
        assertNotNull(frame4)
        assertTrue(frame1!!.luma !== frame2!!.luma)
        assertTrue(frame2.luma !== frame3!!.luma)
        assertTrue(frame1.luma !== frame3.luma)
        assertTrue(frame4!!.luma === frame1.luma)
        assertEquals(1L, frame1.frameSequence)
        assertEquals(4L, frame4.frameSequence)

        converter.reset()
        val afterReset = converter.convert(bytes, w, h, 4, w * 4, 1_400L)
        assertNotNull(afterReset)
        assertEquals(1L, afterReset!!.frameSequence)
    }

    @Test
    fun `orientation switch resets stagnant game over counter safely`() {
        val detector = ChromeDinoVisionDetector(requiredStagnantGameOverFrames = 3)
        detector.analyze(buildSyntheticDinoFrame(width = 240, height = 180, timestampMs = 1_000L, includeGameOver = true, includeCactus = true, obstacleX = 150))
        detector.analyze(buildSyntheticDinoFrame(width = 240, height = 180, timestampMs = 1_100L, includeGameOver = true, includeCactus = true, obstacleX = 150))
        val rotated = detector.analyze(buildSyntheticDinoFrame(width = 180, height = 240, timestampMs = 1_200L, includeGameOver = true, includeCactus = true, obstacleX = 110))
        assertFalse(rotated.gameOverDetected)
    }
}
