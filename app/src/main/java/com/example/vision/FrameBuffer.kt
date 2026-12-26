package com.example.vision

import java.nio.ByteBuffer

/**
 * Compact, immutable-semantics grayscale frame passed to the CV detector.
 * Contains only downsampled luminance values kept transiently in RAM.
 */
class GrayscaleFrame(
    val width: Int,
    val height: Int,
    val timestampMs: Long,
    val luma: ByteArray,
) {
    val isValid: Boolean
        get() = width >= MIN_WIDTH &&
            height >= MIN_HEIGHT &&
            timestampMs > 0L &&
            luma.size == width * height

    fun luminanceAt(x: Int, y: Int): Int {
        val ix = x.coerceIn(0, width - 1)
        val iy = y.coerceIn(0, height - 1)
        return luma[iy * width + ix].toInt() and 0xFF
    }

    companion object {
        const val MIN_WIDTH = 160
        const val MIN_HEIGHT = 120
        const val DEFAULT_TARGET_WIDTH = 240
    }
}

/**
 * Reusable buffer converter from RGBA_8888 ImageReader bytes to a compact grayscale frame.
 * Avoids unbounded allocations across frames.
 */
class RgbaToGrayscaleConverter(
    private val targetWidth: Int = GrayscaleFrame.DEFAULT_TARGET_WIDTH,
) {
    private var reusableBuffer: ByteArray = ByteArray(0)

    fun convert(
        buffer: ByteBuffer,
        srcWidth: Int,
        srcHeight: Int,
        pixelStride: Int,
        rowStride: Int,
        timestampMs: Long,
    ): GrayscaleFrame? {
        if (srcWidth <= 0 || srcHeight <= 0 || pixelStride <= 0 || rowStride <= 0 || timestampMs <= 0L) {
            return null
        }
        val outWidth = targetWidth.coerceAtMost(srcWidth).coerceAtLeast(GrayscaleFrame.MIN_WIDTH)
        val aspect = srcHeight.toFloat() / srcWidth.toFloat()
        val outHeight = (outWidth * aspect).toInt().coerceAtLeast(GrayscaleFrame.MIN_HEIGHT)
        val neededSize = outWidth * outHeight
        if (reusableBuffer.size != neededSize) {
            reusableBuffer = ByteArray(neededSize)
        }

        val limit = buffer.limit()
        val startPos = buffer.position()
        for (oy in 0 until outHeight) {
            val sy = (oy * srcHeight) / outHeight
            val rowOffset = startPos + sy * rowStride
            val outRow = oy * outWidth
            for (ox in 0 until outWidth) {
                val sx = (ox * srcWidth) / outWidth
                val idx = rowOffset + sx * pixelStride
                if (idx + 2 >= limit) return null
                val r = buffer.get(idx).toInt() and 0xFF
                val g = buffer.get(idx + 1).toInt() and 0xFF
                val b = buffer.get(idx + 2).toInt() and 0xFF
                // ITU-R BT.601 integer luma approximation
                reusableBuffer[outRow + ox] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
            }
        }
        // Copy snapshot so consumer never reads overwritten buffer memory.
        return GrayscaleFrame(outWidth, outHeight, timestampMs, reusableBuffer.copyOf())
    }
}
