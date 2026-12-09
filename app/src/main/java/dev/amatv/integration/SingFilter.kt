package dev.amatv.integration

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp

/**
 * Turns the lead vocal down in 16-bit stereo PCM. A lead vocal is mixed to the centre, the same in both
 * channels, so the centre is taken out of each channel. Its bass (below ~150 Hz) and its air (above ~6 kHz)
 * stay, which keeps the kick, the bass line and the cymbals; instruments panned to a side are untouched.
 */
internal class SingFilter {
    private var low = 0f
    private var band = 0f

    /** [amount] runs from 0 (untouched) to 1 (the whole centre band removed). Changes [pcm] in place. */
    fun process(pcm: ByteBuffer, sampleRate: Int, amount: Float) {
        val samples = pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val lowStep = 1f - exp(-2.0 * PI * LOW_HZ / sampleRate).toFloat()
        val bandStep = 1f - exp(-2.0 * PI * HIGH_HZ / sampleRate).toFloat()
        var at = pcm.position()
        val end = pcm.limit() - 3
        while (at < end) {
            val left = samples.getShort(at).toFloat()
            val right = samples.getShort(at + 2).toFloat()
            val mid = (left + right) / 2f
            low += (mid - low) * lowStep
            band += (mid - band) * bandStep
            val cut = (band - low) * amount
            samples.putShort(at, (left - cut).coerceIn(-32768f, 32767f).toInt().toShort())
            samples.putShort(at + 2, (right - cut).coerceIn(-32768f, 32767f).toInt().toShort())
            at += 4
        }
    }

    private companion object {
        const val LOW_HZ = 150.0
        const val HIGH_HZ = 6_000.0
    }
}
