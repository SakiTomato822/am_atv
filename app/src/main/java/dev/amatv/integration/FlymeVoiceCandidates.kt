package dev.amatv.integration

import dev.amatv.model.Track
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class FlymeVoiceDebugRequest(
    val semantic: Int,
    val needListFeedback: Boolean,
    val needTtsFeedback: Boolean,
    val needAutoPlay: Boolean,
    val pageSize: Int,
    val messageId: String?,
    val sessionId: String?,
    val domain: String?,
    val searchId: String?,
    val mediaId: String?,
    val albumId: String?,
) {
    companion object {
        fun parse(json: JSONObject): FlymeVoiceDebugRequest {
            fun field(name: String): String? = if (json.isNull(name)) null else json.optString(name)
            return FlymeVoiceDebugRequest(
                json.optInt("semantic"),
                json.optBoolean("needListFeedback"),
                json.optBoolean("needTtsFeedback"),
                json.optBoolean("needAutoPlay", true),
                json.optInt("pageSize"),
                field("messageId"),
                field("sessionId"),
                field("domain"),
                field("searchId"),
                field("mediaId"),
                field("albumId"),
            )
        }
    }
}

internal class FlymeVoiceCandidates(
    private val packageName: String,
    private val send: suspend (String) -> Unit,
) {
    private data class Session(val searchId: String, val tracks: List<Track>)

    private var latest: Session? = null

    fun clear() {
        latest = null
    }

    fun find(searchId: String?, mediaId: String?): Track? {
        val session = latest?.takeIf { it.searchId == searchId } ?: return null
        val id = mediaId?.toLongOrNull() ?: return null
        return if (id in 1L..session.tracks.size.toLong()) session.tracks[id.toInt() - 1] else null
    }

    suspend fun report(request: FlymeVoiceDebugRequest, tracks: List<Track>): FlymeVoiceFeedback {
        val session = Session(UUID.randomUUID().toString(), tracks.take(request.pageSize.coerceIn(5, 10)))
        val feedback = FlymeVoiceFeedback("调试：已发送 ${session.tracks.size} 个候选", debug = true)
        val data = JSONObject()
            .put("searchId", session.searchId)
            .put("mediaItems", JSONArray(session.tracks.mapIndexed { index, track ->
                trackFields(track)
                    .put("id", index + 1L)
                    .put("albumId", 0L)
                    .put("albumPic", track.artworkUrl.orEmpty())
                    .put("vip", 0)
            }))
        val result = JSONObject()
            .put("messageId", request.messageId)
            .put("sessionId", request.sessionId)
            .put("domain", request.domain)
            .put("appName", "AM Folio")
            .put("packageName", packageName)
            .put("code", 0)
            .put("msg", feedback.text)
            .put("data", data)
        session.tracks.firstOrNull()?.let { result.put("nlgParams", trackFields(it)) }
        latest = session
        send(result.toString())
        return feedback
    }

    private fun trackFields(track: Track): JSONObject = JSONObject()
        .put("songName", track.title)
        .put("singerName", track.artist)
        .put("albumName", track.album)

    companion object {
        const val TAG = "AMATV-VoiceDebug"
    }
}
