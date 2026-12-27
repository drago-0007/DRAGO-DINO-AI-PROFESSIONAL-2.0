package com.example.vision

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Grayscale luminance frame stored transiently in RAM.
 *
 * Ownership contract:
 * - While un-released, [luma] is exclusively owned by the consumer and is NEVER overwritten
 *   by [RgbaToGrayscaleConverter].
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

/**
 * Thread-safe RGBA_8888 to grayscale downsampler backed by a leased buffer pool.
 *
 * Guarantees:
 * - A buffer leased to an active [GrayscaleFrame] is NEVER overwritten while the consumer reads it.
 * - Under normal throughput, buffers are recycled cleanly with zero per-frame allocations.
 * - If a slow consumer holds every pooled slot simultaneously, a fresh standalone snapshot
 *   [ByteArray] is allocated instead of aliasing/corrupting in-flight consumer memory.
 * - [reset] retires the current pool generation safely without touching buffers still held by
 *   an active consumer (ideal for orientation or resolution changes).
 */
class RgbaToGrayscaleConverter(
    private val targetWidth: Int = GrayscaleFrame.DEFAULT_TARGET_WIDTH,
    private val maxPoolSize: Int = DEFAULT_POOL_SIZE,
) {
    private class PoolSlot(
        val array: ByteArray,
        val generation: Long,
        var leased: Boolean,
    )

    private val pool = ArrayList<PoolSlot>(maxPoolSize)
    private var poolGeneration = 0L
    private var sequenceCounter = 0L
    private var overflowSnapshots = 0L

    @Synchronized
    fun reset() {
        poolGeneration++
        pool.clear()
        sequenceCounter = 0L
    }

    @Synchronized
    fun activeLeasedCount(): Int = pool.count { it.leased }

    @Synchronized
    fun pooledSlotCount(): Int = pool.size

    @Synchronized
    fun overflowSnapshotCount(): Long = overflowSnapshots

    @Synchronized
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

        val leasedSlot = acquireSlotLocked(neededSize)
        val outArray = leasedSlot?.array ?: ByteArray(neededSize).also { overflowSnapshots++ }

        val limit = buffer.limit()
        val startPos = buffer.position()
        for (oy in 0 until outHeight) {
            val sy = (oy * srcHeight) / outHeight
            val rowOffset = startPos + sy * rowStride
            val outRow = oy * outWidth
            for (ox in 0 until outWidth) {
                val sx = (ox * srcWidth) / outWidth
                val idx = rowOffset + sx * pixelStride
                if (idx + 2 >= limit) {
                    if (leasedSlot != null) releaseSlotLocked(leasedSlot)
                    return null
                }
                val r = buffer.get(idx).toInt() and 0xFF
                val g = buffer.get(idx + 1).toInt() and 0xFF
                val b = buffer.get(idx + 2).toInt() and 0xFF
                outArray[outRow + ox] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
            }
        }
        sequenceCounter++
        val seq = sequenceCounter
        val releaseCallback: (() -> Unit)? = if (leasedSlot != null) {
            { releaseSlot(leasedSlot) }
        } else {
            null
        }
        return GrayscaleFrame(
            width = outWidth,
            height = outHeight,
            timestampMs = timestampMs,
            luma = outArray,
            frameSequence = seq,
            onRelease = releaseCallback,
        )
    }

    private fun acquireSlotLocked(neededSize: Int): PoolSlot? {
        // Drop idle slots whose size no longer matches the active resolution.
        pool.removeAll { !it.leased && it.array.size != neededSize }

        val reusable = pool.firstOrNull { !it.leased && it.array.size == neededSize }
        if (reusable != null) {
            reusable.leased = true
            return reusable
        }

        if (pool.size < maxPoolSize.coerceAtLeast(1)) {
            val created = PoolSlot(
                array = ByteArray(neededSize),
                generation = poolGeneration,
                leased = true,
            )
            pool.add(created)
            return created
        }

        // All pooled slots are currently held by the consumer — do NOT overwrite them.
        return null
    }

    @Synchronized
    private fun releaseSlot(slot: PoolSlot) {
        releaseSlotLocked(slot)
    }

    private fun releaseSlotLocked(slot: PoolSlot) {
        slot.leased = false
        // Slots belonging to an earlier generation (after reset / orientation change) are not re-added.
        if (slot.generation != poolGeneration) {
            pool.remove(slot)
        }
    }

    companion object {
        const val DEFAULT_POOL_SIZE = 3
    }
}
