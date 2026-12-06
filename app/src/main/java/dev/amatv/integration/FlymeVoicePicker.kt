package dev.amatv.integration

import android.util.Log
import dev.amatv.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The "other versions" sheet shown after a voice song request. The car assistant never shows our candidate list,
 * so the app offers the versions itself; the first song keeps playing until one is picked.
 */
internal class FlymeVoicePicker(
    private val scope: CoroutineScope,
    private val play: (Track) -> Unit,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    data class Offer(val serial: Long, val tracks: List<Track>)

    private val mutableOffer = MutableStateFlow<Offer?>(null)
    val offer: StateFlow<Offer?> = mutableOffer
    private var serial = 0L
    private var timeout: Job? = null

    /** [candidates] starts with the playing song; fewer than two versions means there is nothing to choose. */
    fun show(candidates: List<Track>) {
        val tracks = candidates.distinctBy(Track::lyricsIdentity).take(MAX_ROWS)
        if (tracks.size < 2) {
            log("skipped count=${tracks.size}")
            return
        }
        val next = Offer(++serial, tracks)
        mutableOffer.value = next
        log("shown count=${tracks.size} ids=${tracks.joinToString(",") { it.catalogId ?: it.id }}")
        timeout?.cancel()
        timeout = scope.launch {
            delay(TIMEOUT_MS)
            if (mutableOffer.compareAndSet(next, null)) log("dismissed reason=timeout")
        }
    }

    fun pick(offer: Offer, index: Int) {
        if (!mutableOffer.compareAndSet(offer, null)) return
        timeout?.cancel()
        val track = offer.tracks[index]
        log("picked index=${index + 1} id=${track.catalogId ?: track.id}")
        if (index > 0) play(track)
    }

    fun dismiss(reason: String) {
        if (mutableOffer.value == null) return
        mutableOffer.value = null
        timeout?.cancel()
        log("dismissed reason=$reason")
    }

    companion object {
        const val TAG = "AMATV-VoicePicker"
        const val MAX_ROWS = 5
        const val TIMEOUT_MS = 15_000L
    }
}
