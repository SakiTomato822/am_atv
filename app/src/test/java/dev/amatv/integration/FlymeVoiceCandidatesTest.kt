package dev.amatv.integration

import dev.amatv.integration.FlymeVoiceCommand.Search
import dev.amatv.integration.FlymeVoiceCommand.SelectCandidate
import dev.amatv.model.Track
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlymeVoiceCandidatesTest {
    private val tracks = (1..12).map { index ->
        Track("song-$index", "Song $index", "Artist", "Album", 1000, emptyList(), emptyList(),
            artworkUrl = "https://example.test/art.jpg")
    }
    private val search = JSONObject("""
        {"semantic":67371008,"titleName":"First","artistName":"Artist",
         "needListFeedback":false,"needTtsFeedback":true,"needAutoPlay":false,"pageSize":3,
         "messageId":" msg ","sessionId":"session-1","domain":"media",
         "searchId":"search-1","mediaId":"20","albumId":"30"}
    """.trimIndent())
    private val request = FlymeVoiceDebugRequest.parse(search)

    @Test fun parsesDebugFieldsAndGatesNewSemanticsAndLegacySearchBehavior() {
        assertEquals(FlymeVoiceDebugRequest(67371008, false, true, false, 3,
            " msg ", "session-1", "media", "search-1", "20", "30"), request)
        assertEquals(Search(Search.Kind.ArtistSong, "First", "Artist", debug = request),
            FlymeVoiceProtocol.parseSemantic(search, request))
        assertEquals(FlymeVoiceCommand.Ignored(67371008), FlymeVoiceProtocol.parseSemantic(search))

        val selection = JSONObject("""{"semantic":71303168,"searchId":"search-1","mediaId":2,"albumId":null}""")
        val selectionRequest = FlymeVoiceDebugRequest.parse(selection)
        assertEquals("2", selectionRequest.mediaId)
        assertNull(selectionRequest.albumId)
        assertTrue(selectionRequest.needAutoPlay)
        assertEquals(SelectCandidate(selectionRequest), FlymeVoiceProtocol.parseSemantic(selection, selectionRequest))
        assertEquals(FlymeVoiceCommand.Ignored(71303168), FlymeVoiceProtocol.parseSemantic(selection))

        val legacy = JSONObject("""{"semantic":67125248,"titleName":"First","needAutoPlay":false}""")
        assertEquals(Search(Search.Kind.Song, "First", "", searchOnly = true), FlymeVoiceProtocol.parseSemantic(legacy))
        assertFalse((FlymeVoiceProtocol.parseSemantic(legacy, FlymeVoiceDebugRequest.parse(legacy)) as Search)
            .debug!!.needAutoPlay)
    }

    @Test fun debugDeclarationAddsExactlyTwoSemantics() {
        fun declared(debug: Boolean): List<Int> {
            val array = FlymeVoiceProtocol.declaration("dev.amatv.flyme", "test", debug).getJSONArray("semanticsTypes")
            return List(array.length(), array::getInt)
        }
        assertEquals(declared(false) + listOf(67371008, 71303168), declared(true))
    }

    @Test fun sendsQqEnvelopeEvenWithoutListFeedbackAndUsesNumericIds() = runTest {
        val sent = mutableListOf<JSONObject>()
        val exchange = FlymeVoiceCandidates("dev.amatv.flyme") { sent.add(JSONObject(it)) }

        val feedback = exchange.report(request, tracks)
        val result = sent.single()
        assertEquals(setOf("messageId", "sessionId", "domain", "packageName", "appName", "code", "msg",
            "nlgParams", "data"), result.keys().asSequence().toSet())
        assertEquals(" msg ", result.getString("messageId"))
        assertEquals("session-1", result.getString("sessionId"))
        assertEquals("media", result.getString("domain"))
        assertEquals("dev.amatv.flyme", result.getString("packageName"))
        assertEquals("AM Folio", result.getString("appName"))
        assertEquals(0, result.getInt("code"))
        assertEquals("调试：已发送 5 个候选", feedback.text)
        assertTrue(feedback.debug)
        assertEquals(feedback.text, result.getString("msg"))
        val nlg = result.getJSONObject("nlgParams")
        assertEquals("Song 1", nlg.getString("songName"))
        assertEquals("Artist", nlg.getString("singerName"))
        assertEquals("Album", nlg.getString("albumName"))
        val data = result.getJSONObject("data")
        val searchId = data.getString("searchId")
        assertEquals(searchId, UUID.fromString(searchId).toString())
        val items = data.getJSONArray("mediaItems")
        assertEquals(5, items.length())
        assertEquals((1L..5L).toList(), List(items.length()) { (items.getJSONObject(it).get("id") as Number).toLong() })
        val song = items.getJSONObject(1)
        assertEquals(setOf("id", "songName", "singerName", "albumId", "albumName", "albumPic", "vip"),
            song.keys().asSequence().toSet())
        assertEquals("Song 2", song.getString("songName"))
        assertEquals(0L, song.getLong("albumId"))
        assertEquals(tracks[1].artworkUrl, song.getString("albumPic"))
        assertEquals(0, song.getInt("vip"))
    }

    @Test fun onlyLatestSearchIdAndValidMediaIdsCanBeSelected() = runTest {
        var sent = JSONObject()
        val exchange = FlymeVoiceCandidates("dev.amatv.flyme") { sent = JSONObject(it).getJSONObject("data") }
        exchange.report(request.copy(pageSize = 100), tracks)
        val first = sent.getString("searchId")
        assertEquals(10, sent.getJSONArray("mediaItems").length())
        assertEquals(tracks[1], exchange.find(first, "2"))
        for (invalidId in listOf("0", "11", "-1", "2.0", "4294967297", null)) {
            assertNull(exchange.find(first, invalidId))
        }
        assertNull(exchange.find(null, "2"))

        exchange.report(request.copy(pageSize = 7), tracks.reversed())
        val latest = sent.getString("searchId")
        assertNotEquals(first, latest)
        assertEquals(7, sent.getJSONArray("mediaItems").length())
        assertNull(exchange.find(first, "2"))
        assertEquals(tracks[10], exchange.find(latest, "2"))
        exchange.clear()
        assertNull(exchange.find(latest, "2"))
    }

    @Test fun emptySearchSendsAnEmptyListAndInvalidatesThePreviousResult() = runTest {
        var sent = JSONObject()
        val exchange = FlymeVoiceCandidates("dev.amatv.flyme") { sent = JSONObject(it) }
        exchange.report(request, tracks)
        val previous = sent.getJSONObject("data").getString("searchId")
        val feedback = exchange.report(request, emptyList())
        val data = sent.getJSONObject("data")
        assertEquals("调试：已发送 0 个候选", feedback.text)
        assertFalse(sent.has("nlgParams"))
        assertEquals(0, data.getJSONArray("mediaItems").length())
        assertNull(exchange.find(previous, "1"))
        assertNull(exchange.find(data.getString("searchId"), "1"))
    }
}
