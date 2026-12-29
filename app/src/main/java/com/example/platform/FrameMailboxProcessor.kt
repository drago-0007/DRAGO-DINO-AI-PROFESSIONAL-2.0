package com.example.platform

import com.example.core.GrayscaleFrame
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Single-slot conflated frame mailbox and diagnostics tracker extracted from
 * [DinoSessionCoordinator].
 *
 * - Atomically replaces any unread frame and immediately releases the displaced buffer lease.
 * - Counts every dropped frame accurately (including stale/rejected frames).
 * - Tracks processing latency averages and bounded recent error wire codes.
 */
internal class FrameMailboxProcessor {
    private val pendingFrame = AtomicReference<GrayscaleFrame?>(null)
    val wakeup = Channel<Unit>(capacity = Channel.CONFLATED)

    private val minValidFrameTimestampMs = AtomicLong(0L)
    private val droppedFrameCounter = AtomicInteger(0)
    private val consecutiveProcessingErrors = AtomicInteger(0)

    private var processingLatencySumMs = 0L
    private var processingLatencyCount = 0L
    private val recentErrors = ArrayDeque<String>()

    fun enqueue(frame: GrayscaleFrame, accept: Boolean): Boolean {
        if (!accept || frame.timestampMs < minValidFrameTimestampMs.get()) {
            droppedFrameCounter.incrementAndGet()
            frame.release()
            return false
        }
        val displaced = pendingFrame.getAndSet(frame)
        if (displaced != null) {
            droppedFrameCounter.incrementAndGet()
            displaced.release()
        }
        wakeup.trySend(Unit)
        return true
    }

    fun pollNext(): GrayscaleFrame? = pendingFrame.getAndSet(null)

    fun isFrameTimestampValid(timestampMs: Long): Boolean =
        timestampMs >= minValidFrameTimestampMs.get()

    fun setMinValidTimestamp(timestampMs: Long) {
        minValidFrameTimestampMs.set(timestampMs)
    }

    fun incrementDroppedFrame(): Int = droppedFrameCounter.incrementAndGet()

    fun droppedFrames(): Int = droppedFrameCounter.get()

    fun resetMetrics() {
        droppedFrameCounter.set(0)
        processingLatencySumMs = 0L
        processingLatencyCount = 0L
    }

    fun recordProcessingLatency(durationMs: Long): Long {
        val safe = durationMs.coerceAtLeast(0L)
        processingLatencySumMs += safe
        processingLatencyCount++
        return processingLatencySumMs / processingLatencyCount
    }

    fun incrementProcessingErrors(): Int = consecutiveProcessingErrors.incrementAndGet()

    fun resetProcessingErrors() {
        consecutiveProcessingErrors.set(0)
    }

    fun recordErrorCode(code: String) {
        recentErrors.addFirst(code)
        while (recentErrors.size > MAX_RECENT_ERRORS) {
            recentErrors.removeLast()
        }
    }

    fun recentErrorCodes(): List<String> = recentErrors.toList()

    fun drain() {
        pendingFrame.getAndSet(null)?.release()
        while (wakeup.tryReceive().isSuccess) {
            // discard stale wakeups
        }
    }

    private companion object {
        const val MAX_RECENT_ERRORS = 5
    }
}
