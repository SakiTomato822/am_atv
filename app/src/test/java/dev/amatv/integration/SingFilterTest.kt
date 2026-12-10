package dev.amatv.integration

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic signals only: a centred voice-like tone with vibrato and syllables, and a held overdriven chord. */
class SingFilterTest {
    @Test fun aCentredVoiceGoesDownWhileAHeldCentredChordStays() {
        val voice = voice(8_000.0)
        assertTrue(gainDb(voice, filtered(voice)) <= -12.0)
        val guitar = guitar(8_000.0)
        assertTrue(gainDb(guitar, filtered(guitar)) >= -1.5)
    }

    @Test fun inAMixTheChordStaysWellAboveTheVoice() {
        val voice = voice(8_000.0)
        val guitar = guitar(8_000.0)
        val out = filtered(ShortArray(voice.size) { (voice[it] + guitar[it]).toShort() })
        assertTrue(projectionDb(out, guitar) - projectionDb(out, voice) >= 10.0)
    }

    @Test fun halfStrengthTakesLessOfTheVoice() {
        val voice = voice(8_000.0)
        val full = gainDb(voice, filtered(voice, 1f))
        val half = gainDb(voice, filtered(voice, 0.5f))
        assertTrue(half > full + 3.0)
    }

    @Test fun theStrongerStepTakesMoreThanFull() {
        val voice = voice(8_000.0)
        val full = gainDb(voice, filtered(voice, 1f))
        val stronger = gainDb(voice, filtered(voice, SingFilter.MAX_STRENGTH))
        assertTrue(stronger < full - 3.0)
    }

    @Test fun bassAndSideInstrumentsPassUnchanged() {
        val bass = sine(60.0, side = false)
        assertTrue(abs(gainDb(bass, filtered(bass))) < 0.2)
        val side = sine(1_000.0, side = true)
        assertTrue(abs(gainDb(side, filtered(side))) < 0.2)
    }

    @Test fun chunkSizeDoesNotChangeTheResult() {
        val voice = voice(6_000.0)
        val guitar = guitar(6_000.0)
        val mix = ShortArray(voice.size) { (voice[it] + guitar[it]).toShort() }
        assertArrayEquals(filtered(mix, chunkFrames = 6_144), filtered(mix, chunkFrames = 1_000))
    }

    @Test fun resetStartsOverWithTheSameOutput() {
        val voice = voice(6_000.0)
        val filter = SingFilter()
        val first = run(filter, voice, 1f, 6_144)
        filter.reset()
        assertArrayEquals(first, run(filter, voice, 1f, 6_144))
    }

    private fun filtered(input: ShortArray, amount: Float = 1f, chunkFrames: Int = 6_144) =
        run(SingFilter(), input, amount, chunkFrames)

    /** Feeds the filter the way MusicKit does: one direct buffer per chunk, read from its position. */
    private fun run(filter: SingFilter, input: ShortArray, amount: Float, chunkFrames: Int): ShortArray {
        val output = ShortArray(input.size)
        var frame = 0
        while (frame < FRAMES) {
            val count = minOf(chunkFrames, FRAMES - frame)
            val buffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count * 2) buffer.putShort(input[frame * 2 + i])
            buffer.flip()
            filter.process(buffer, RATE, amount)
            for (i in 0 until count * 2) output[frame * 2 + i] = buffer.getShort(i * 2)
            frame += count
        }
        return output
    }

    private fun voice(amp: Double): ShortArray {
        val out = ShortArray(FRAMES * 2)
        var phase = 0.0
        for (i in 0 until FRAMES) {
            val t = i.toDouble() / RATE
            phase += 2.0 * PI * 260.0 * (1.0 + 0.035 * sin(2.0 * PI * 5.5 * t)) / RATE
            val syllables = 0.65 + 0.35 * sin(2.0 * PI * 3.5 * t)
            var v = 0.0
            for (h in 1..8) v += sin(h * phase) / h.toDouble().pow(0.9)
            val s = (amp * syllables * v * 0.45).roundToInt().toShort()
            out[2 * i] = s
            out[2 * i + 1] = s
        }
        return out
    }

    private fun guitar(amp: Double): ShortArray {
        val out = ShortArray(FRAMES * 2)
        for (i in 0 until FRAMES) {
            val t = i.toDouble() / RATE
            val v = sin(2.0 * PI * 164.81 * t) + sin(2.0 * PI * 246.94 * t) + sin(2.0 * PI * 329.63 * t)
            val s = (amp * tanh(0.6 * v)).roundToInt().toShort()
            out[2 * i] = s
            out[2 * i + 1] = s
        }
        return out
    }

    private fun sine(hz: Double, side: Boolean) = ShortArray(FRAMES * 2).also { out ->
        for (i in 0 until FRAMES) {
            val s = (8_000.0 * sin(2.0 * PI * hz * i / RATE)).roundToInt().toShort()
            out[2 * i] = s
            out[2 * i + 1] = if (side) (-s).toShort() else s
        }
    }

    /** Level change over the last two seconds, after the filter has settled. */
    private fun gainDb(input: ShortArray, output: ShortArray) = rmsDb(output) - rmsDb(input)

    private fun rmsDb(buffer: ShortArray): Double {
        var sum = 0.0
        for (i in SKIP * 2 until buffer.size) sum += buffer[i].toDouble() * buffer[i]
        return 10 * log10(sum / (buffer.size - SKIP * 2) + 1e-12)
    }

    /** How much of [part], delayed by the filter's latency, is left in [output]. */
    private fun projectionDb(output: ShortArray, part: ShortArray): Double {
        val delay = SingFilter.LATENCY_FRAMES
        var dot = 0.0
        var norm = 0.0
        for (f in SKIP until FRAMES) {
            val p = part[2 * (f - delay)].toDouble()
            dot += output[2 * f] * p
            norm += p * p
        }
        return 20 * log10(abs(dot / norm) + 1e-12)
    }

    private companion object {
        const val RATE = 44_100
        const val FRAMES = RATE * 3
        const val SKIP = RATE
    }
}
