package com.example

import com.example.vision.GrayscaleFrame
import com.example.vision.RgbaToGrayscaleConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class FrameBufferConcurrencyTest {

    private fun filledRgba(width: Int, height: Int, value: Int): ByteBuffer {
        val b = value.toByte()
        val buf = ByteBuffer.allocateDirect(width * height * 4)
        for (i in 0 until width * height) {
            buf.put(b).put(b).put(b).put(255.toByte())
        }
        buf.flip()
        return buf
    }

    @Test
    fun `slow consumer never sees overwritten bytes while producer floods 60 frames`() {
        val w = 160
        val h = 120
        val totalFrames = 60
        val converter = RgbaToGrayscaleConverter(targetWidth = w, maxPoolSize = 3)
        val queue = LinkedBlockingQueue<Pair<GrayscaleFrame, Int>>()
        val corruptedCount = AtomicInteger(0)
        val lastSeq = AtomicInteger(0)
        val lastTs = longArrayOf(0L)
        val done = CountDownLatch(1)

        val consumer = Executors.newSingleThreadExecutor()
        consumer.execute {
            try {
                for (i in 0 until totalFrames) {
                    val (frame, expectedLuma) = queue.poll(5, TimeUnit.SECONDS)
                        ?: error("Timed out waiting for frame $i")
                    // Hold frame briefly to force overflow beyond the 3-slot pool.
                    if (i % 4 == 0) Thread.sleep(10)
                    val seq = frame.frameSequence.toInt()
                    if (seq <= lastSeq.get()) corruptedCount.incrementAndGet()
                    lastSeq.set(seq)
                    if (frame.timestampMs <= lastTs[0]) corruptedCount.incrementAndGet()
                    lastTs[0] = frame.timestampMs

                    for (idx in frame.luma.indices) {
                        val actual = frame.luma[idx].toInt() and 0xFF
                        if (Math.abs(actual - expectedLuma) > 2) {
                            corruptedCount.incrementAndGet()
                            break
                        }
                    }
                    frame.release()
                }
            } finally {
                done.countDown()
            }
        }

        for (i in 1..totalFrames) {
            val expected = (i * 4) % 240
            val rgba = filledRgba(w, h, expected)
            val frame = converter.convert(rgba, w, h, 4, w * 4, 1_000L + i * 16L)
                ?: error("convert returned null on frame $i")
            queue.put(frame to expected)
        }

        assertTrue("Consumer timed out", done.await(10, TimeUnit.SECONDS))
        consumer.shutdownNow()
        assertEquals(0, corruptedCount.get())
        assertEquals(0, converter.activeLeasedCount())
        assertTrue("Expected overflow snapshots under slow consumer", converter.overflowSnapshotCount() > 0L)
    }

    @Test
    fun `reset during active lease does not corrupt held frame and retires old generation`() {
        val w = 160
        val h = 120
        val converter = RgbaToGrayscaleConverter(targetWidth = w, maxPoolSize = 2)
        val held = converter.convert(filledRgba(w, h, 180), w, h, 4, w * 4, 1_000L)!!
        val originalByte = held.luma[0]

        converter.reset()
        assertEquals(0, converter.pooledSlotCount())

        // Write a totally different color after reset; held frame MUST remain untouched.
        val replacement = converter.convert(filledRgba(w, h, 20), w, h, 4, w * 4, 1_050L)!!
        assertEquals(originalByte, held.luma[0])
        assertTrue(held.luma !== replacement.luma)
        assertEquals(1L, replacement.frameSequence)

        held.release()
        replacement.release()
        assertEquals(0, converter.activeLeasedCount())
    }
}
