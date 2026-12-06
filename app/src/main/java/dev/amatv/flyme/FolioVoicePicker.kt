package dev.amatv.flyme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.amatv.R
import dev.amatv.integration.FlymeVoicePicker

/**
 * "Other versions" after a voice song request. Each row is one button whose text is exactly what it shows, so the
 * car assistant's say-what-you-see can tap "第二个" or an artist name as well as a finger can.
 */
@Composable
internal fun FolioVoicePicker(
    picker: FlymeVoicePicker,
    lowPerformance: Boolean,
    modifier: Modifier = Modifier,
) {
    val offer by picker.offer.collectAsState()
    BackHandler(enabled = offer != null) { picker.dismiss("back") }
    AnimatedVisibility(
        visible = offer != null,
        enter = if (lowPerformance) fadeIn(tween(150))
            else fadeIn(tween(FolioMotion.FAST_MS)) + slideInVertically(tween(220)) { it / 6 },
        exit = fadeOut(tween(FolioMotion.FAST_MS)),
        modifier = modifier,
    ) {
        // Keeps the last rows on screen while the sheet fades out.
        val shown = offer ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .shadow(16.dp, shape)
                .clip(shape)
                .background(Color(0xFF1B1922).copy(alpha = 0.96f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
                .padding(vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.flyme_voice_picker_title),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .folioPressable(role = Role.Button, lowPerformance = lowPerformance) {
                            picker.dismiss("close")
                        }
                        .padding(horizontal = 16.dp),
                ) {
                    Text(stringResource(R.string.flyme_voice_picker_close), color = Color.White, fontSize = 16.sp)
                }
            }
            shown.tracks.forEachIndexed { index, track ->
                val number = stringResource(R.string.flyme_voice_picker_index, index + 1)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 72.dp)
                        .semantics(mergeDescendants = true) {}
                        .folioPressable(role = Role.Button, lowPerformance = lowPerformance) {
                            picker.pick(shown, index)
                        }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = number,
                        color = if (index == 0) Color(0xFFFF5C7A) else Color.White.copy(alpha = 0.6f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (index == 0) {
                        Text(
                            text = stringResource(R.string.flyme_voice_picker_playing),
                            color = Color(0xFFFF5C7A),
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
}
