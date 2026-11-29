package dev.amatv.flyme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.util.lerp
import dev.amatv.R
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun rememberWelcomeInkTimeline(): WelcomeInkTimeline {
    val resources = LocalContext.current.resources
    return remember(resources) {
        val bytes = resources.openRawResource(R.raw.folio_handwriting).use { it.readBytes() }
        WelcomeInkTimeline(parseWelcomeInk(bytes))
    }
}

private val welcomeBlobColors = listOf(Color(0xFFFA2D48), Color(0xFF6A2BB8), Color(0xFF3640C8))
private val welcomeBlobCenters = listOf(Offset(0.24f, 0.38f), Offset(0.72f, 0.28f), Offset(0.60f, 0.82f))

@Composable
internal fun WelcomeIntroGradient(
    elapsed: () -> Float,
    blobAlpha: (Float) -> Float,
    modifier: Modifier,
) {
    Box(modifier.drawWithCache {
        val blobs = welcomeBlobColors.map { color ->
            Brush.radialGradient(
                listOf(color.copy(alpha = 0xAA / 255f), color.copy(alpha = 0f)),
                center = Offset.Zero,
                radius = size.width * 0.5f,
            )
        }
        onDrawBehind {
            val ms = elapsed()
            val alpha = blobAlpha(ms)
            drawRect(Color(0xFF120F18))
            blobs.forEachIndexed { i, brush ->
                val center = welcomeBlobCenters[i]
                val x = (center.x + sin(ms / 3200f + i * 1.7f) * 0.08f) * size.width
                val y = (center.y + cos(ms / 4100f + i) * 0.08f) * size.height
                translate(x, y) { drawRect(brush, topLeft = Offset(-x, -y), size = size, alpha = alpha) }
            }
        }
    })
}

@Composable
internal fun WelcomeIntroInk(
    timeline: WelcomeInkTimeline,
    elapsed: () -> Float,
    titleBounds: () -> Rect,
    onSkip: () -> Unit,
    modifier: Modifier,
) {
    val ink = remember(timeline) { WelcomeInkPaths(timeline.strokes) }
    val origin = remember { mutableStateOf(Offset.Zero) }
    Canvas(
        modifier
            .onGloballyPositioned { origin.value = it.positionInRoot() }
            .clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = stringResource(R.string.welcome_skip),
                role = Role.Button,
                onClick = onSkip,
            ),
    ) {
        val frame = timeline.frameAt(elapsed())
        val alpha = frame.inkAlpha
        if (alpha <= 0f) return@Canvas

        val fromWidth = size.width * 0.56f
        val fromX = (size.width - fromWidth) / 2f
        val fromY = size.height * 0.46f - ink.height * fromWidth / 2f
        val title = titleBounds().translate(-origin.value)
        val m = frame.morph
        val eased = if (m < 0.5f) 4f * m * m * m else {
            val remaining = 1f - m
            1f - 4f * remaining * remaining * remaining
        }
        val width = lerp(fromWidth, title.width, eased)
        val x = lerp(fromX, title.left, eased)
        val y = lerp(fromY, title.center.y - ink.height * title.width / 2f, eased)
        withTransform({
            translate(x, y)
            scale(width, width, pivot = Offset.Zero)
        }) {
            with(ink) { draw(frame, alpha) }
        }
    }
}

private class WelcomeInkPaths(private val strokes: List<List<WelcomeInkPoint>>) {
    private val minY = strokes.minOf { stroke -> stroke.minOf { it.y } }
    val height = strokes.maxOf { stroke -> stroke.maxOf { it.y } } - minY
    private val paths = strokes.map { stroke ->
        Path().apply {
            moveTo(stroke.first().x, stroke.first().y - minY)
            for (i in 1 until stroke.size) lineTo(stroke[i].x, stroke[i].y - minY)
        }
    }
    private val style = Stroke(width = 0.0132f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val prefix = Path()
    private var activeStroke = -1
    private var lastPoint = 0

    fun DrawScope.draw(frame: WelcomeInkFrame, alpha: Float) {
        for (i in 0 until frame.completedStrokes) {
            drawPath(paths[i], Color.White, alpha = alpha, style = style)
        }
        val tip = frame.tip ?: return
        val stroke = strokes[frame.completedStrokes]
        if (activeStroke != frame.completedStrokes) {
            activeStroke = frame.completedStrokes
            lastPoint = 0
            prefix.rewind()
            prefix.moveTo(stroke.first().x, stroke.first().y - minY)
        }
        while (lastPoint < tip.lastPointIndex) {
            val point = stroke[++lastPoint]
            prefix.lineTo(point.x, point.y - minY)
        }
        drawPath(prefix, Color.White, style = style)
        val point = stroke[lastPoint]
        if (point.ms != tip.point.ms) {
            // The interpolated segment moves every frame. Keep it out of the cached prefix.
            drawLine(
                Color.White,
                Offset(point.x, point.y - minY),
                Offset(tip.point.x, tip.point.y - minY),
                strokeWidth = style.width,
                cap = style.cap,
            )
        }
    }
}
