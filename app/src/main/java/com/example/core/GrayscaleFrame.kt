package com.example.core

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin grayscale luminance frame stored transiently in RAM.
 *
 * Ownership contract:
 * - While un-released, [luma] is exclusively owned by the consumer and is NEVER overwritten
 *   by the converter pool.
 * - Consumers should call [release] (or [close] via `use {}`) once finished analyzing the frame
 *   so pooled buffers can be recycled without allocation churn.
 * - Calling [release] more than once is a safe no-op.
 */
class GrayscaleFrame(
    val width: Int,
    val height: Int,
    val timestampMs: Long,
    val luma: ByteArray,
    val frameSequence: Long = 0L,
    private val onRelease: (() -> Unit)? = null,
) : AutoCloseable {
    private val released = AtomicBoolean(false)

    val isValid: Boolean
        get() = width >= MIN_WIDTH &&
            height >= MIN_HEIGHT &&
            timestampMs > 0L &&
            luma.size == width * height

    fun isReleased(): Boolean = released.get()

    fun release() {
        if (released.compareAndSet(false, true)) {
            onRelease?.invoke()
        }
    }

    override fun close() = release()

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
