package dev.amatv.integration

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Vocal reduction in the frequency domain (after Avendano & Jot's centre extraction). Each 11.6 ms hop the last
 * 2048 frames are split into 1024 bands of 21.5 Hz, and only bands that are both in the centre and moving like
 * a voice are turned down:
 * - centre: the band is the same in both channels (a guitar with any stereo width keeps its bands);
 * - voice: the band's level swings with syllables and vibrato (3-9 Hz) or rises above its own steady floor,
 *   while a held guitar chord stays level;
 * - a gate over the formant range opens only while something sings, so intros, breaks and solos pass.
 * Output runs [LATENCY_FRAMES] behind the input (34.8 ms at 44.1 kHz). Design and constants come from the
 * Sing and loudness research report (branch research/sing-loudness).
 */
internal class SingFilter {
    private val window = FloatArray(N) { sin(PI * (it + 0.5) / N).toFloat() }
    private val twiddleRe = FloatArray(HALF) { cos(-2.0 * PI * it / N).toFloat() }
    private val twiddleIm = FloatArray(HALF) { sin(-2.0 * PI * it / N).toFloat() }
    private val reversed = IntArray(N) { Integer.reverse(it) ushr (32 - BITS) }

    private val ringL = FloatArray(N)
    private val ringR = FloatArray(N)
    private val olaL = FloatArray(N)
    private val olaR = FloatArray(N)
    private val outL = FloatArray(N)
    private val outR = FloatArray(N)
    private var ringWrite = 0
    private var hop = 0
    private var outRead = 0
    private var outWrite = 0
    private var warmup = LATENCY_FRAMES

    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val mRe = FloatArray(HALF + 1)
    private val mIm = FloatArray(HALF + 1)
    private val sRe = FloatArray(HALF + 1)
    private val sIm = FloatArray(HALF + 1)
    private val centre = FloatArray(HALF + 1)
    private val pan = FloatArray(HALF + 1)
    private val fastEnv = FloatArray(HALF + 1)
    private val slowEnv = FloatArray(HALF + 1)
    private val floorEnv = FloatArray(HALF + 1)
    private val modulation = FloatArray(HALF + 1)
    private val cut = FloatArray(HALF + 1)
    /** How open the voice gate is, 0..1, as of the last hop. */
    var gate = 0f
        private set
    /** The average cut over the voice band in the last hop, 0..1. */
    var meanCut = 0f
        private set
    private var frames = 0

    private var rate = 0
    private var band = FloatArray(HALF + 1)
    private var kMin = 0
    private var kMax = 0
    private var kFormantLo = 0
    private var kFormantHi = 0

    /** Forgets the song so far; output restarts after a fresh [LATENCY_FRAMES] of silence. */
    fun reset() {
        ringL.fill(0f); ringR.fill(0f); olaL.fill(0f); olaR.fill(0f); outL.fill(0f); outR.fill(0f)
        fastEnv.fill(0f); slowEnv.fill(0f); floorEnv.fill(0f); modulation.fill(0f); cut.fill(0f)
        ringWrite = 0; hop = 0; outRead = 0; outWrite = 0; warmup = LATENCY_FRAMES; gate = 0f; frames = 0
    }

    /**
     * Filters 16-bit stereo PCM in place from position to limit. [amount] 0..1 scales how far a voice goes down;
     * 1..[MAX_STRENGTH] is the stronger step above full.
     */
    fun process(pcm: ByteBuffer, sampleRate: Int, amount: Float) {
        if (sampleRate != rate) design(sampleRate)
        val samples = pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var at = pcm.position()
        val end = pcm.limit() - 3
        while (at < end) {
            ringL[ringWrite] = samples.getShort(at).toFloat()
            ringR[ringWrite] = samples.getShort(at + 2).toFloat()
            ringWrite = (ringWrite + 1) and MASK
            if (++hop == H) {
                hop = 0
                frame(amount)
            }
            if (warmup > 0) {
                warmup--
                samples.putShort(at, 0)
                samples.putShort(at + 2, 0)
            } else {
                samples.putShort(at, outL[outRead].roundToInt().coerceIn(-32768, 32767).toShort())
                samples.putShort(at + 2, outR[outRead].roundToInt().coerceIn(-32768, 32767).toShort())
                outRead = (outRead + 1) and MASK
            }
            at += 4
        }
    }

    private fun design(sampleRate: Int) {
        rate = sampleRate
        band = FloatArray(HALF + 1) { k ->
            val f = k.toDouble() * sampleRate / N
            when {
                f < 110.0 -> 0.0
                f < 200.0 -> 0.5 * (1.0 - cos(PI * (f - 110.0) / 90.0))
                f <= 4200.0 -> 1.0
                f < 7500.0 -> 0.25 + 0.375 * (1.0 + cos(PI * (f - 4200.0) / 3300.0))
                f < 8500.0 -> 0.125 * (1.0 + cos(PI * (f - 7500.0) / 1000.0))
                else -> 0.0
            }.toFloat()
        }
        kMin = (110.0 * N / sampleRate).toInt()
        kMax = (8500.0 * N / sampleRate).toInt().coerceAtMost(HALF)
        kFormantLo = (250.0 * N / sampleRate).toInt()
        kFormantHi = (3550.0 * N / sampleRate).toInt().coerceAtMost(HALF)
    }

    private fun frame(strength: Float) {
        // Above 1 the extra step widens what counts as centre and deepens the cut, up to the "stronger" setting.
        val amount = min(strength, 1f)
        val extra = ((strength - 1f) / (MAX_STRENGTH - 1f)).coerceIn(0f, 1f)
        for (n in 0 until N) {
            val p = (ringWrite + n) and MASK
            re[n] = ringL[p] * window[n]
            im[n] = ringR[p] * window[n]
        }
        fft(inverse = false)

        // One complex FFT carries both channels: left in the real part, right in the imaginary part.
        mRe[0] = 0.5f * (re[0] + im[0]); mIm[0] = 0f
        sRe[0] = 0.5f * (re[0] - im[0]); sIm[0] = 0f
        mRe[HALF] = 0.5f * (re[HALF] + im[HALF]); mIm[HALF] = 0f
        sRe[HALF] = 0.5f * (re[HALF] - im[HALF]); sIm[HALF] = 0f
        for (k in 1 until HALF) {
            val nk = N - k
            val lRe = 0.5f * (re[k] + re[nk])
            val lIm = 0.5f * (im[k] - im[nk])
            val rRe = 0.5f * (im[k] + im[nk])
            val rIm = 0.5f * (re[nk] - re[k])
            mRe[k] = 0.5f * (lRe + rRe); mIm[k] = 0.5f * (lIm + rIm)
            sRe[k] = 0.5f * (lRe - rRe); sIm[k] = 0.5f * (lIm - rIm)
        }

        var centreEnergy = 0.0
        var modulationEnergy = 0.0
        for (k in kMin..kMax) {
            val mid = mRe[k] * mRe[k] + mIm[k] * mIm[k]
            val side = sRe[k] * sRe[k] + sIm[k] * sIm[k]
            val ratio = max(0f, mid - side) / (mid + side + EPS)
            pan[k] = if (extra == 0f) ratio * sqrt(ratio) else ratio.pow(1.5f - extra)
            val level = sqrt(mid) * pan[k]
            centre[k] = level
            fastEnv[k] += ALPHA_FAST * (level - fastEnv[k])
            slowEnv[k] += ALPHA_SLOW * (level - slowEnv[k])
            floorEnv[k] += (if (level >= floorEnv[k]) ALPHA_FLOOR_UP else ALPHA_FLOOR_DOWN) * (level - floorEnv[k])
            modulation[k] += ALPHA_MOD * (abs(fastEnv[k] - slowEnv[k]) - modulation[k])
            if (k in kFormantLo..kFormantHi) {
                centreEnergy += (level * level).toDouble()
                modulationEnergy += (modulation[k] * modulation[k]).toDouble()
            }
        }
        val score = if (frames < 4) 0f else
            ((sqrt(modulationEnergy / (centreEnergy + 1.0)).toFloat() - GATE_FROM) / GATE_SPAN).coerceIn(0f, 1f)
        gate += (if (score > gate) ALPHA_GATE_OPEN else ALPHA_GATE_CLOSE) * (score - gate)

        var cutSum = 0f
        for (k in 0..HALF) {
            var keep = 1f
            if (k in kMin..kMax) {
                val level = centre[k]
                val excess = max(0f, level - 0.75f * floorEnv[k]) / (level + 1f)
                val moving = min(1f, 2.8f * modulation[k] / (slowEnv[k] + 1f))
                val voice = min(1f, 0.65f * moving + 0.55f * excess)
                val target = (amount * band[k] * pan[k] * gate * voice).coerceIn(0f, 1f)
                cut[k] = 0.5f * (cut[k] + target)
                cutSum += cut[k]
                keep = if (extra == 0f) 1f - cut[k] else (1f - cut[k]).pow(1f + 2f * extra)
            }
            val outMRe = mRe[k] * keep
            val outMIm = mIm[k] * keep
            val lRe = outMRe + sRe[k]; val lIm = outMIm + sIm[k]
            val rRe = outMRe - sRe[k]; val rIm = outMIm - sIm[k]
            if (k == 0 || k == HALF) {
                re[k] = lRe; im[k] = rRe
            } else {
                re[k] = lRe - rIm; im[k] = lIm + rRe
                re[N - k] = lRe + rIm; im[N - k] = rRe - lIm
            }
        }
        meanCut = cutSum / (kMax - kMin + 1)
        fft(inverse = true)

        // Sine analysis and synthesis windows at 75% overlap sum to 2.
        for (n in 0 until N) {
            val w = window[n] * 0.5f
            olaL[n] += re[n] * w
            olaR[n] += im[n] * w
        }
        for (n in 0 until H) {
            outL[outWrite] = olaL[n]
            outR[outWrite] = olaR[n]
            outWrite = (outWrite + 1) and MASK
        }
        olaL.copyInto(olaL, 0, H, N); olaL.fill(0f, N - H, N)
        olaR.copyInto(olaR, 0, H, N); olaR.fill(0f, N - H, N)
        frames++
    }

    private fun fft(inverse: Boolean) {
        for (i in 0 until N) {
            val j = reversed[i]
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val m = im[i]; im[i] = im[j]; im[j] = m
            }
        }
        val sign = if (inverse) -1f else 1f
        var len = 2
        while (len <= N) {
            val half = len shr 1
            val step = N / len
            var i = 0
            while (i < N) {
                for (k in 0 until half) {
                    val wRe = twiddleRe[k * step]
                    val wIm = sign * twiddleIm[k * step]
                    val u = i + k
                    val v = u + half
                    val vRe = re[v] * wRe - im[v] * wIm
                    val vIm = re[v] * wIm + im[v] * wRe
                    re[v] = re[u] - vRe; im[v] = im[u] - vIm
                    re[u] += vRe; im[u] += vIm
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until N) { re[i] /= N; im[i] /= N }
    }

    companion object {
        private const val BITS = 11
        private const val N = 1 shl BITS
        private const val MASK = N - 1
        private const val H = 512
        private const val HALF = N / 2
        const val LATENCY_FRAMES = N - H
        const val MAX_STRENGTH = 1.25f
        private const val EPS = 1e-6f
        private const val ALPHA_FAST = 0.40f
        private const val ALPHA_SLOW = 0.044f
        private const val ALPHA_FLOOR_UP = 0.025f
        private const val ALPHA_FLOOR_DOWN = 0.19f
        private const val ALPHA_MOD = 0.18f
        private const val ALPHA_GATE_OPEN = 0.25f
        private const val ALPHA_GATE_CLOSE = 0.035f
        private const val GATE_FROM = 0.06f
        private const val GATE_SPAN = 0.14f
    }
}
