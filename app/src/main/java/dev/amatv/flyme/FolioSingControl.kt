package dev.amatv.flyme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.amatv.R
import kotlin.math.roundToInt

/** Sing strength in percent, as Settings stores it; the last step is the stronger one above full. */
internal val FOLIO_SING_LEVELS = listOf(0, 25, 50, 75, 100, 125)

/** The Sing level and how to change it, provided by the player so its header can offer the control. */
internal class FolioSingControl(val level: State<Int>, val setLevel: (Int) -> Unit)

internal val LocalFolioSing = staticCompositionLocalOf<FolioSingControl?> { null }

@Composable
internal fun folioSingLevelLabel(level: Int): String = when (level) {
    0 -> stringResource(R.string.playback_loudness_off)
    FOLIO_SING_LEVELS.last() -> stringResource(R.string.sing_level_stronger)
    else -> "$level%"
}

/**
 * The player's Sing button, after Apple Music Sing: a microphone that lights up while Sing is on and opens a
 * vertical slider; up takes more of the voice away, and the top step is the stronger one. A double tap switches
 * between off and 100% without opening the slider.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolioSingButton(
    control: FolioSingControl,
    size: Dp,
    tint: Color,
    accent: Color,
    glassIsLight: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    val level = control.level.value
    val on = level > 0
    val description = stringResource(R.string.sing_reduce_vocals)
    Box {
        Box(
            modifier = Modifier
                .size(size)
                .folioPlayerGlass(isLight = glassIsLight, shape = CircleShape)
                .clip(CircleShape)
                .then(if (on) Modifier.background(accent.copy(alpha = 0.85f)) else Modifier)
                .combinedClickable(
                    role = Role.Button,
                    onClick = { open = !open },
                    onDoubleClick = { control.setLevel(if (on) 0 else FULL_LEVEL) },
                )
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = if (on) Color.White else tint,
                modifier = Modifier.size(size * 0.46f),
            )
        }
        if (open) {
            val offset = with(LocalDensity.current) { IntOffset(0, (size + 10.dp).roundToPx()) }
            Popup(
                alignment = Alignment.TopCenter,
                offset = offset,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                FolioSingSlider(
                    level = level,
                    onLevel = control.setLevel,
                    accent = accent,
                    isLight = glassIsLight,
                )
            }
        }
    }
}

@Composable
private fun FolioSingSlider(level: Int, onLevel: (Int) -> Unit, accent: Color, isLight: Boolean) {
    val fontFamily = LocalFolioFontFamily.current
    val haptics = LocalHapticFeedback.current
    val panel = if (isLight) Color.White.copy(alpha = 0.94f) else Color(0xFF1E1E22).copy(alpha = 0.94f)
    val fg = if (isLight) Color(0xFF1C1C1E) else Color.White
    val steps = FOLIO_SING_LEVELS.size - 1
    val currentLevel by rememberUpdatedState(level)
    val setLevel by rememberUpdatedState(onLevel)
    // While a finger is down the fill follows it exactly; it settles on the nearest step when the finger lifts.
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val settled = FOLIO_SING_LEVELS.indexOf(level).coerceAtLeast(0).toFloat() / steps
    val fill by animateFloatAsState(dragFraction ?: settled, label = "singFill")
    val shownLevel = dragFraction?.let { FOLIO_SING_LEVELS[(it * steps).roundToInt()] } ?: level
    fun follow(y: Float, height: Float) {
        val fraction = (1f - y / height).coerceIn(0f, 1f)
        dragFraction = fraction
        val next = FOLIO_SING_LEVELS[(fraction * steps).roundToInt()]
        if (next != currentLevel) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            setLevel(next)
        }
    }
    Column(
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(panel)
            .border(1.dp, fg.copy(alpha = 0.08f), RoundedCornerShape(30.dp))
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = folioSingLevelLabel(shownLevel),
            color = fg,
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        )
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(SLIDER_HEIGHT)
                .clip(RoundedCornerShape(22.dp))
                .background(fg.copy(alpha = 0.12f))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val height = size.height.toFloat()
                        follow(down.position.y, height)
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.pressed) {
                                change.consume()
                                follow(change.position.y, height)
                            }
                        } while (change.pressed)
                        dragFraction = null
                    }
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(fill)
                    .background(accent),
            )
            // The stronger step sits above full: a line marks where full is.
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = SLIDER_HEIGHT / steps)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(fg.copy(alpha = 0.35f)),
            )
        }
        Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = null,
            tint = fg.copy(alpha = 0.7f),
            modifier = Modifier.size(22.dp),
        )
    }
}

private const val FULL_LEVEL = 100
private val SLIDER_HEIGHT = 260.dp
