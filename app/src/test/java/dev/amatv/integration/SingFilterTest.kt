package dev.amatv.integration

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SingFilterTest {
    @Test fun aCentredVoiceIsTurnedRightDown() {
        assertTrue(peak(filtered(1_000.0, side = false)) < 0.2 * AMPLITUDE)
    }

    @Test fun centredBassStays() {
        assertTrue(peak(filtered(50.0, side = false)) > 0.8 * AMPLITUDE)
    }

    @Test fun anInstrumentOnOneSideIsUntouched() {
        val input = tone(1_000.0, side = true)
        assertArrayEquals(shorts(input), shorts(filtered(1_000.0, side = true)))
    }

    @Test fun zeroAmountLeavesTheSongAlone() {
        val input = tone(1_000.0, side = false)
        val output = tone(1_000.0, side = false).also { SingFilter().process(it, RATE, 0f) }
        assertArrayEquals(shorts(input), shorts(output))
    }

    private fun filtered(hz: Double, side: Boolean) = tone(hz, side).also { SingFilter().process(it, RATE, 1f) }

    /** One second; [side] puts the right channel in opposite phase, so nothing is in the centre. */
    private fun tone(hz: Double, side: Boolean): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(RATE * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(RATE) { frame ->
            val value = (AMPLITUDE * sin(2 * PI * hz * frame / RATE)).toInt().toShort()
            buffer.putShort(value).putShort(if (side) (-value).toShort() else value)
        }
        return buffer.flip() as ByteBuffer
    }

    private fun shorts(buffer: ByteBuffer) =
        ShortArray(RATE * 2) { buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).getShort(it * 2) }

    /** Loudest sample of the second half, after the filters have settled. */
    private fun peak(buffer: ByteBuffer) = shorts(buffer).drop(RATE).maxOf { abs(it.toInt()) }

    private companion object {
        const val RATE = 44_100
        const val AMPLITUDE = 10_000
    }
}
