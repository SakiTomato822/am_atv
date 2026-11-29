package dev.amatv.flyme

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class WelcomeInkPoint(val x: Float, val y: Float, val pressure: Float, val ms: Float) {
    fun interpolate(to: WelcomeInkPoint, timeMs: Float): WelcomeInkPoint {
        val fraction = (timeMs - ms) / (to.ms - ms).coerceAtLeast(SPEED)
        return WelcomeInkPoint(
            x + (to.x - x) * fraction,
            y + (to.y - y) * fraction,
            pressure + (to.pressure - pressure) * fraction,
            timeMs,
        )
    }
}

internal fun parseWelcomeInk(bytes: ByteArray): List<List<WelcomeInkPoint>> {
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    return List(buffer.short.toInt() and 0xffff) {
        List(buffer.short.toInt() and 0xffff) {
            WelcomeInkPoint(buffer.float, buffer.float, buffer.float, buffer.float)
        }
    }
}

internal data class WelcomeInkTip(val lastPointIndex: Int, val point: WelcomeInkPoint)

internal data class WelcomeInkFrame(
    val completedStrokes: Int,
    val tip: WelcomeInkTip? = null,
    val morph: Float = 0f,
    val reveal: Float = 0f,
    val finished: Boolean = false,
) {
    val inkAlpha: Float get() = welcomeInkAlpha(morph)
}

private const val SPEED = 2.3f
private fun welcomeInkAlpha(morph: Float): Float =
    1f - ((morph - 0.12f) / 0.45f).coerceIn(0f, 1f)

internal class WelcomeInkTimeline(val strokes: List<List<WelcomeInkPoint>>) {
    private val startTimes = FloatArray(strokes.size)
    private val endTimes = FloatArray(strokes.size)

    init {
        var time = 0f
        strokes.forEachIndexed { index, stroke ->
            startTimes[index] = time
            time += stroke.last().ms
            endTimes[index] = time
            time += GAP_MS
        }
    }

    val writingMs: Float get() = endTimes.last() / SPEED
    private val morphStartMs: Float get() = writingMs + HOLD_MS
    private val revealStartMs: Float get() = morphStartMs + MORPH_MS * 0.45f
    val durationMs: Float get() = revealStartMs + REVEAL_MS

    private fun morphAt(elapsedMs: Float): Float =
        ((elapsedMs - morphStartMs) / MORPH_MS).coerceIn(0f, 1f)

    fun hasVisibleInk(elapsedMs: Float): Boolean = welcomeInkAlpha(morphAt(elapsedMs)) > 0f

    fun revealAt(elapsedMs: Float): Float =
        ((elapsedMs - revealStartMs) / REVEAL_MS).coerceIn(0f, 1f)

    fun blobAlphaAt(elapsedMs: Float): Float {
        val fade = ((elapsedMs - morphStartMs) / (MORPH_MS + REVEAL_MS)).coerceIn(0f, 1f)
        return 0.75f * (1f - 0.6f * fade)
    }

    fun frameAt(elapsedMs: Float, skip: Boolean = false): WelcomeInkFrame {
        if (skip || elapsedMs >= durationMs) {
            return WelcomeInkFrame(strokes.size, morph = 1f, reveal = 1f, finished = true)
        }
        if (elapsedMs >= writingMs) {
            return WelcomeInkFrame(strokes.size, morph = morphAt(elapsedMs), reveal = revealAt(elapsedMs))
        }
        val penTime = elapsedMs * SPEED
        val index = endTimes.indexOfFirst { it > penTime }.let { if (it < 0) strokes.size else it }
        if (index == strokes.size || penTime <= startTimes[index]) return WelcomeInkFrame(index)

        val stroke = strokes[index]
        val localTime = penTime - startTimes[index]
        val next = stroke.binarySearchBy(localTime) { it.ms }
        val tip = if (next >= 0) {
            WelcomeInkTip(next, stroke[next])
        } else {
            val previous = -next - 2
            WelcomeInkTip(previous, stroke[previous].interpolate(stroke[previous + 1], localTime))
        }
        return WelcomeInkFrame(index, tip)
    }

    private companion object {
        const val GAP_MS = 140f
        const val HOLD_MS = 280f
        const val MORPH_MS = 650f
        const val REVEAL_MS = 900f
    }
}
