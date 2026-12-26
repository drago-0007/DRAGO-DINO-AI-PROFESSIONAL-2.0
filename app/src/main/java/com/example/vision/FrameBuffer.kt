package com.example.vision

import java.nio.ByteBuffer

/**
 * Immutable-semantics grayscale luminance frame stored transiently in RAM.
 */
class GrayscaleFrame(
    val width: Int,
    val height: Int,
    val timestampMs: Long,
    val luma: ByteArray,
    val frameSequence: Long = 0L,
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
 * Thread-safe double-buffered RGBA_8888 to grayscale downsampler.
 * Uses a 2-slot ring buffer so the latest produced frame can safely be read
 * by the single conflated vision consumer without sharing live write memory
 * and without allocating a fresh ByteArray on every frame!
 */
class RgbaToGrayscaleConverter(
    private val targetWidth: Int = GrayscaleFrame.DEFAULT_TARGET_WIDTH,
) {
    private val ringBuffers = arrayOf(ByteArray(0), ByteArray(0))
    private var ringIndex = 0
    private var sequenceCounter = 0L

    fun reset() {
        ringBuffers[0] = ByteArray(0)
        ringBuffers[1] = ByteArray(0)
        ringIndex = 0
        sequenceCounter = 0L
    }

    fun convert(
        buffer: ByteBuffer,
        srcWidth: Int,
        srcHeight: Int,
        pixelStride: Int,
        rowStride: Int,
        timestampMs: Long,
    ): GrayscaleFrame? {
        if (srcWidth < GrayscaleFrame.MIN_WIDTH ||
            srcHeight < GrayscaleFrame.MIN_HEIGHT ||
            pixelStride < 3 ||
            rowStride < srcWidth * pixelStride ||
            timestampMs <= 0L
        ) {
            return null
        }

        val outWidth = targetWidth.coerceAtMost(srcWidth).coerceAtLeast(GrayscaleFrame.MIN_WIDTH)
        val aspect = srcHeight.toFloat() / srcWidth.toFloat()
        val outHeight = (outWidth * aspect).toInt().coerceAtLeast(GrayscaleFrame.MIN_HEIGHT)
        val neededSize = outWidth * outHeight

        val slot = ringIndex
        ringIndex = (ringIndex + 1) and 1
        var outArray = ringBuffers[slot]
        if (outArray.size != neededSize) {
            outArray = ByteArray(neededSize)
            ringBuffers[slot] = outArray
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
                outArray[outRow + ox] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
            }
        }
        sequenceCounter++
        return GrayscaleFrame(
            width = outWidth,
            height = outHeight,
            timestampMs = timestampMs,
            luma = outArray,
            frameSequence = sequenceCounter,
        )
    }
}
