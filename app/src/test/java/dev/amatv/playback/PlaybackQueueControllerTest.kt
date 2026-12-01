package dev.amatv.playback

import dev.amatv.integration.AppleMusicApi
import dev.amatv.integration.DeveloperTokenClient
import dev.amatv.integration.PlaybackRepeatMode
import dev.amatv.integration.PlaybackSession
import dev.amatv.model.Destination
import dev.amatv.integration.QueuePreferences
import dev.amatv.integration.RecommendationProvider
import dev.amatv.model.CatalogKind
import dev.amatv.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueControllerTest {

    private class FakeQueuePreferences : QueuePreferences {
        override var repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.Off
        override var shuffleEnabled: Boolean = false
        override var autoplayEnabled: Boolean = false
    }

    private class FakeRecommendationProvider : RecommendationProvider {
        var amStationTracks: List<Track> = emptyList()
        var deferredPage: CompletableDeferred<Pair<String?, List<Track>>>? = null
        val pages = mutableListOf<Pair<String?, List<Track>>>()
        val appleSeeds = mutableListOf<String>()
        val stationRequests = mutableListOf<String>()
        var timeOut = false

        override suspend fun createAmStation(songId: String): Pair<String?, List<Track>> {
            appleSeeds += songId
            if (timeOut) withTimeout(1) { delay(10_000) }
            deferredPage?.let { return it.await() }
            if (pages.isNotEmpty()) return pages.removeAt(0)
            return Pair("fake-station-$songId", amStationTracks)
        }

        override suspend fun amStationNextTracks(stationId: String): List<Track> {
            stationRequests += stationId
            if (timeOut) withTimeout(1) { delay(10_000) }
            deferredPage?.let { return it.await().second }
            if (pages.isNotEmpty()) return pages.removeAt(0).second
            return amStationTracks
        }
    }

    private fun testTrack(id: String, title: String, artist: String): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Test Album",
        durationMs = 210_000L,
        palette = emptyList(),
        lyrics = emptyList(),
        catalogId = id,
        catalogKind = CatalogKind.Song,
    )

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val prefs = FakeQueuePreferences()
    private val fakeRecommendations = FakeRecommendationProvider()
    private var playedTracks = mutableListOf<Track>()

    @Test fun libraryVoiceSongWithCatalogIdContinuesWhenItEnds() {
        val song = libraryVoiceSong(catalogId = "1465074689")
        prefs.autoplayEnabled = true
        val next = testTrack("1234567890", "Next Song", "Another Artist")
        fakeRecommendations.amStationTracks = listOf(next)
        val controller = createController()

        controller.playContext(listOf(song), 0, PlaybackContext(ContextKind.SongList, song.catalogId, song.album))

        assertEquals(CatalogKind.Song, song.catalogKind)
        assertEquals(listOf("1465074689"), fakeRecommendations.appleSeeds)
        assertEquals(next, controller.advanceNext(manual = false)?.track)
        assertEquals(EntryOrigin.Autoplay, controller.state.value.current?.origin)
    }

    @Test fun libraryOnlyVoiceSongEndsWithoutRequestingOrWaitingForAutoplay() {
        val song = libraryVoiceSong(catalogId = null)
        prefs.autoplayEnabled = true
        val controller = createController()

        controller.playContext(listOf(song), 0, PlaybackContext(ContextKind.SongList, song.catalogId, song.album))

        assertEquals(CatalogKind.Song, song.catalogKind)
        assertEquals("i.voiceSong", song.resourceId)
        assertNull(controller.advanceNext(manual = false))
        assertEquals(emptyList<String>(), fakeRecommendations.appleSeeds)
        assertFalse(controller.state.value.awaitingNext)
    }

    @Test fun libraryOnlyVoiceSongSeedsAutoplayAfterCatalogRelinking() {
        val song = libraryVoiceSong(catalogId = null)
        prefs.autoplayEnabled = true
        val controller = createController()
        controller.playContext(listOf(song), 0, PlaybackContext(ContextKind.SongList, song.catalogId, song.album))

        controller.updateCatalogIdentity(song, song.copy(catalogId = "1465074689"))

        assertEquals(listOf("1465074689"), fakeRecommendations.appleSeeds)
        assertEquals("1465074689", controller.state.value.recommendationSeed?.catalogId)
    }

    private fun libraryVoiceSong(catalogId: String?): Track {
        val playParams = JSONObject().put("id", "i.voiceSong").put("kind", "song")
            .put("isLibrary", true).put("catalogId", catalogId)
        val response = JSONObject("""
            {"results":{"library-songs":{
              "href":"/v1/me/library/search?term=Voice+Song&types=library-songs",
              "data":[{"id":"i.voiceSong","type":"library-songs","href":"/v1/me/library/songs/i.voiceSong",
                "attributes":{"name":"Voice Song","artistName":"Test Artist","albumName":"Test Album",
                  "durationInMillis":201000,"playParams":$playParams}}]
            }}}
        """.trimIndent())
        return AppleMusicApi("tw", DeveloperTokenClient("")) { null }.parseResources(response).single()
    }

    @Test fun libraryRelinkingPreservesEntryOrderHistoryAndRecommendationSeed() {
        val controller = createController()
        val old = testTrack("1465074689", "君はQueen", "Punipunidenki").copy(
            resourceId = "i.queen", resourceType = "library-songs",
        )
        val unrelated = testTrack("other", "Other", "Other")
        controller.playContext(listOf(old, unrelated, old), 0)
        val before = controller.state.value
        val callbacks = playedTracks.size
        val resolved = old.copy(id = "apple:6790045614", catalogId = "6790045614")
        controller.updateCatalogIdentity(old, resolved)
        val after = controller.state.value
        assertEquals(before.sessionEntries.map { it.entryId }, after.sessionEntries.map { it.entryId })
        assertEquals(before.sessionId, after.sessionId)
        assertEquals(before.current?.origin, after.current?.origin)
        assertEquals(listOf("6790045614", "other", "6790045614"), after.sessionEntries.map { it.track.catalogId })
        assertEquals("6790045614", after.recommendationSeed?.catalogId)
        assertEquals(listOf("6790045614", "other", "6790045614"), after.contextEntries.map { it.track.catalogId })
        assertEquals(callbacks, playedTracks.size)
    }

    @Test fun retiredCatalogQueueRepairKeepsDuplicateEntriesAndOriginalSources() {
        val controller = createController()
        val original = testTrack("1465074689", "君はQueen", "Punipunidenki")
        controller.playContext(listOf(original, original, testTrack("other", "Other", "Artist")), 0)
        val before = controller.state.value
        controller.updateCatalogIdentity(original, original.copy(id = "apple:6790045614", catalogId = "6790045614"))
        val after = controller.state.value
        assertEquals(before.sessionEntries.map { it.entryId }, after.sessionEntries.map { it.entryId })
        assertEquals(listOf("6790045614", "6790045614", "other"), after.sessionEntries.map { it.track.catalogId })
        assertEquals(listOf("1465074689", "1465074689"), after.sessionEntries.take(2).map { it.track.resourceId })
        assertEquals("6790045614", after.recommendationSeed?.catalogId)
    }

    private fun createController(): PlaybackQueueController {
        playedTracks.clear()
        return PlaybackQueueController(
            scope = scope,
            services = fakeRecommendations,
            playbackPrefs = prefs,
            onPlayTrack = { playedTracks.add(it) },
            recommendationDispatcher = Dispatchers.Unconfined,
        )
    }

    @Test
    fun testPlayContextSplitsHistoryCurrentAndUpNext() {
        val controller = createController()
        val tracks = (1..5).map { testTrack(it.toString(), "Track $it", "Artist") }

        controller.playContext(tracks, startIndex = 2)

        val state = controller.state.value
        assertEquals(2, state.history.size)
        assertEquals("Track 1", state.history[0].track.title)
        assertEquals("Track 2", state.history[1].track.title)

        assertEquals("Track 3", state.current?.track?.title)

        assertEquals(2, state.upNext.size)
        assertEquals("Track 4", state.upNext[0].track.title)
        assertEquals("Track 5", state.upNext[1].track.title)

        assertEquals(1, playedTracks.size)
        assertEquals("Track 3", playedTracks.first().title)
    }

    @Test
    fun testSelectEntryFromUpNext() {
        val controller = createController()
        val tracks = (1..5).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 0)

        // Select Track 3 from upNext
        val target = controller.state.value.upNext[1] // Track 3
        controller.selectEntry(target)

        val state = controller.state.value
        assertEquals(2, state.history.size) // Track 1 and skipped Track 2
        assertEquals("Track 1", state.history[0].track.title)
        assertEquals("Track 2", state.history[1].track.title)
        assertEquals("Track 3", state.current?.track?.title)
        assertEquals(2, state.upNext.size) // Track 4 and Track 5
    }

    @Test
    fun testAdvanceNextThroughContextQueue() {
        val controller = createController()
        val tracks = (1..3).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 0)

        val next1 = controller.advanceNext(manual = false)
        assertNotNull(next1)
        assertEquals("Track 2", next1?.track?.title)

        val next2 = controller.advanceNext(manual = false)
        assertNotNull(next2)
        assertEquals("Track 3", next2?.track?.title)

        val next3 = controller.advanceNext(manual = false)
        // With no autoplay tracks and repeat=Off, queue finishes
        assertNull(next3)
    }

    @Test
    fun peekAutoNextMatchesTheAutomaticAdvanceWithoutMovingTheQueue() {
        val controller = createController()
        val tracks = (1..3).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 0)

        val peeked = controller.peekAutoNext()
        assertEquals("Track 2", peeked?.track?.title)
        assertEquals("Track 1", controller.state.value.current?.track?.title)
        assertEquals(peeked?.entryId, controller.advanceNext(manual = false)?.entryId)

        controller.setRepeat(PlaybackRepeatMode.One)
        assertNull(controller.peekAutoNext())
    }

    @Test
    fun testRepeatOneReplaysCurrentTrack() {
        val controller = createController()
        val tracks = (1..3).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 0)
        controller.setRepeat(PlaybackRepeatMode.One)

        val advanced = controller.advanceNext(manual = false)
        assertEquals("Track 1", advanced?.track?.title)
        assertEquals(2, controller.state.value.upNext.size)
    }

    @Test
    fun testAdvancePreviousRestartsOrPopsHistory() {
        val controller = createController()
        val tracks = (1..3).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 1) // Track 2 is current, Track 1 in history

        // > 3000ms restarts current track
        val restarted = controller.advancePrevious(positionMs = 5000L)
        assertEquals("Track 2", restarted?.track?.title)
        assertEquals(1, controller.state.value.history.size)

        // <= 3000ms goes to previous track in history
        val prev = controller.advancePrevious(positionMs = 1200L)
        assertEquals("Track 1", prev?.track?.title)
        assertEquals(0, controller.state.value.history.size)
        assertEquals(2, controller.state.value.upNext.size) // Track 2 prepended back to upNext
    }

    @Test
    fun testClearUpcomingRemovesUpNextAndAutoplay() {
        val controller = createController()
        val tracks = (1..5).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 1)

        assertEquals(3, controller.state.value.upNext.size)
        controller.clearUpcoming()

        val state = controller.state.value
        assertEquals("Track 2", state.current?.track?.title)
        assertTrue(state.upNext.isEmpty())
        assertTrue(state.autoplay.isEmpty())
    }

    @Test
    fun testShuffleAndUnshuffleRestoresOrder() {
        val controller = createController()
        val tracks = (1..20).map { testTrack(it.toString(), "Track $it", "Artist") }
        controller.playContext(tracks, startIndex = 0)

        val originalOrder = controller.state.value.upNext.map { it.track.id }

        controller.setShuffle(true)
        assertTrue(controller.state.value.shuffle)
        assertNotNull(controller.state.value.unshuffledUpNext)

        controller.setShuffle(false)
        assertFalse(controller.state.value.shuffle)
        assertNull(controller.state.value.unshuffledUpNext)
        val restoredOrder = controller.state.value.upNext.map { it.track.id }
        assertEquals(originalOrder, restoredOrder)
    }

    @Test fun explicitCollectionShuffleIncludesSongsBeforeRandomStart() {
        val controller = createController()
        val tracks = (1..6).map { testTrack("$it", "Track $it", "Artist") }
        controller.playContext(tracks, 4, shuffle = true)
        assertEquals("5", controller.state.value.current?.track?.id)
        assertTrue(controller.state.value.history.isEmpty())
        assertEquals(setOf("1", "2", "3", "4", "6"), controller.state.value.upNext.map { it.track.id }.toSet())
        assertTrue(prefs.shuffleEnabled)
        controller.playContext(tracks, 2, shuffle = false)
        assertFalse(controller.state.value.shuffle)
        assertFalse(prefs.shuffleEnabled)
        assertEquals(listOf("4", "5", "6"), controller.state.value.upNext.map { it.track.id })
    }

    @Test
    fun duplicatePlaylistEntriesRetainSelectionIndexAndDistinctEntryIds() {
        val controller = createController()
        val repeated = testTrack("1", "Repeated", "Artist")
        val last = testTrack("2", "Last", "Other")
        controller.playContext(listOf(repeated, repeated, last), startIndex = 1)

        assertEquals("1", controller.state.value.current?.track?.id)
        assertEquals(1, controller.state.value.history.size)
        assertTrue(controller.state.value.history.single().entryId != controller.state.value.current?.entryId)
        assertEquals("2", controller.advanceNext()?.track?.id)
    }

    @Test
    fun stationPlayedAsSongsKeepsItsOwnSongsComingWithAutoplayOff() {
        prefs.autoplayEnabled = false
        fakeRecommendations.amStationTracks = listOf(testTrack("s2", "Station song 2", "Other"))
        val controller = createController()
        controller.playStationSongs(
            "ra.u-personal",
            listOf(testTrack("s1", "Station song 1", "Artist")),
            PlaybackContext(kind = ContextKind.SongList, id = "ra.u-personal", title = "Station"),
        )
        assertEquals("ra.u-personal", controller.state.value.stationFeed)
        assertEquals(listOf("ra.u-personal"), fakeRecommendations.stationRequests)
        assertTrue(fakeRecommendations.appleSeeds.isEmpty())
        assertEquals(listOf("s2"), controller.state.value.autoplay.map { it.track.id })

        controller.playContext(listOf(testTrack("3", "Other", "Artist")), 0)
        assertEquals(null, controller.state.value.stationFeed)
    }

    @Test
    fun repeatAllTakesPrecedenceOverAlreadyFetchedAutoplay() {
        prefs.autoplayEnabled = true
        fakeRecommendations.amStationTracks = listOf(testTrack("2", "Radio song", "Other"))
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Selected", "Artist")), 0)
        assertEquals(1, controller.state.value.autoplay.size)

        controller.setRepeat(PlaybackRepeatMode.All)
        assertEquals("1", controller.advanceNext()?.track?.id)
        assertEquals("1", controller.advanceNext(manual = false)?.track?.id)
    }

    @Test
    fun repeatAllRetainsEntireContextBeyondBoundedHistory() {
        val controller = createController()
        controller.playContext((1..250).map { testTrack("$it", "Track $it", "Artist") }, 249)
        assertEquals(249, controller.state.value.history.size)
        controller.setRepeat(PlaybackRepeatMode.All)
        assertEquals("1", controller.advanceNext()?.track?.id)
        assertEquals(249, controller.state.value.upNext.size)
    }

    @Test
    fun previousPreservesForwardEntryWhenShuffleIsDisabledLater() {
        val controller = createController()
        controller.playContext((1..5).map { testTrack("$it", "Track $it", "Artist") }, 2)
        controller.setShuffle(true)
        assertEquals("2", controller.advancePrevious(0)?.track?.id)
        controller.setShuffle(false)
        assertEquals(listOf("3", "4", "5"), controller.state.value.upNext.map { it.track.id })
        assertEquals("3", controller.advanceNext()?.track?.id)
    }

    @Test
    fun pendingNextAdvancesOnceWhenRecommendationsArrive() {
        prefs.autoplayEnabled = true
        val page = CompletableDeferred<Pair<String?, List<Track>>>()
        fakeRecommendations.deferredPage = page
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Current", "Artist")), 0)
        assertNull(controller.advanceNext())
        assertNull(controller.advanceNext())
        assertTrue(controller.state.value.awaitingNext)
        assertEquals(1, playedTracks.size)

        page.complete("station-1" to listOf(testTrack("2", "Next", "Other")))

        assertEquals("2", controller.state.value.current?.track?.id)
        assertFalse(controller.state.value.awaitingNext)
        assertEquals(listOf("1", "2"), playedTracks.map { it.id })
        assertEquals(listOf("1"), fakeRecommendations.appleSeeds)
        assertEquals("station-1", fakeRecommendations.stationRequests.last())
    }

    @Test
    fun previousCancelsPendingNextWithoutDroppingForwardHistory() {
        prefs.autoplayEnabled = true
        val page = CompletableDeferred<Pair<String?, List<Track>>>()
        fakeRecommendations.deferredPage = page
        val controller = createController()
        controller.playContext((1..2).map { testTrack("$it", "Track $it", "Artist") }, 1)
        controller.advanceNext()
        controller.advancePrevious()
        page.complete("station-1" to listOf(testTrack("3", "Radio", "Other")))

        assertEquals("1", controller.state.value.current?.track?.id)
        assertEquals("2", controller.state.value.upNext.first().track.id)
        assertFalse(controller.state.value.awaitingNext)
    }

    @Test
    fun startingAnotherContextDiscardsDelayedRecommendation() {
        prefs.autoplayEnabled = true
        val page = CompletableDeferred<Pair<String?, List<Track>>>()
        fakeRecommendations.deferredPage = page
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Old", "Artist")), 0)
        controller.advanceNext()
        controller.setInfinite(false)
        controller.playContext(listOf(testTrack("2", "New", "Other")), 0)
        page.complete("station-1" to listOf(testTrack("3", "Stale", "Artist")))

        assertEquals("2", controller.state.value.current?.track?.id)
        assertTrue(controller.state.value.autoplay.isEmpty())
        assertFalse(controller.state.value.awaitingNext)
    }

    @Test
    fun duplicateOnlyRadioPageContinuesToNextPageWithSameSeed() {
        prefs.autoplayEnabled = true
        val original = testTrack("1", "Song", "Artist")
        fakeRecommendations.pages += listOf(
            "station-1" to listOf(testTrack("2", "Song (Remastered)", "Artist")),
            "station-1" to listOf(testTrack("3", "Fresh", "Other")),
        )
        val controller = createController()
        controller.playContext(listOf(original), 0)

        assertEquals(listOf("3"), controller.state.value.autoplay.map { it.track.id })
        assertEquals(listOf("1"), fakeRecommendations.appleSeeds)
        assertEquals("station-1", fakeRecommendations.stationRequests.first())
    }

    @Test
    fun duplicateOnlyRadioPagesHaveBoundedRetries() {
        prefs.autoplayEnabled = true
        val original = testTrack("1", "Song", "Artist")
        fakeRecommendations.pages += (1..8).map {
            "station-1" to listOf(original)
        }
        val controller = createController()
        controller.playContext(listOf(original), 0)

        assertEquals(1, fakeRecommendations.appleSeeds.size)
        assertEquals(2, fakeRecommendations.stationRequests.size)
        assertTrue(controller.state.value.autoplayStatus is AutoplayStatus.Error)
        assertTrue(controller.state.value.autoplay.isEmpty())
    }
    @Test
    fun appleStationMetadataCannotPolluteManualNextOrReplaceExplicitQueue() {
        prefs.autoplayEnabled = true
        fakeRecommendations.amStationTracks = CatalogKind.entries
            .filter { it != CatalogKind.Song }.map { kind ->
                testTrack(kind.name, kind.name, "Provider").copy(catalogKind = kind)
            }
        val controller = createController()
        val selected = testTrack("1", "Selected", "Artist")
        controller.playContext(listOf(selected, selected, testTrack("2", "Explicit next", "Artist")), 1)

        assertTrue(controller.state.value.autoplay.isEmpty())
        assertEquals("2", controller.advanceNext()?.track?.id)
        assertNull(controller.advanceNext())
        assertEquals(listOf("1", "2"), playedTracks.map { it.id })
        assertTrue(playedTracks.all { it.catalogKind == CatalogKind.Song })
        assertEquals("2", controller.state.value.current?.track?.id)
    }

    @Test
    fun restoredAutoplayOriginsRejectMalformedResourcesAndRetainExplicitContext() {
        val controller = createController()
        val first = testTrack("1", "Explicit", "Artist")
        val bad = testTrack("bad", "Station", "Apple Music").copy(catalogKind = CatalogKind.Station)
        val next = testTrack("2", "Recommendation", "Other")
        controller.restoreFromSession(PlaybackSession(
            queue = listOf(first, bad, next), currentIndex = 0, positionMs = 0L,
            wasPlaying = false, destination = Destination.NowPlaying,
            previousDestination = Destination.Home, radioActive = true,
            radioSeed = first, autoplayEntryIndices = setOf(1, 2),
        ))

        assertTrue(controller.state.value.upNext.isEmpty())
        assertEquals(listOf("2"), controller.state.value.autoplay.map { it.track.id })
        assertEquals(EntryOrigin.Autoplay, controller.state.value.autoplay.single().origin)
        assertEquals(listOf("1"), controller.state.value.contextEntries.map { it.track.id })
        assertEquals("2", controller.advanceNext()?.track?.id)
        assertTrue(playedTracks.all { it.catalogKind == CatalogKind.Song })
    }

    @Test
    fun restoredRadioKeepsOriginalStationSeedAfterCurrentSongChanges() {
        prefs.autoplayEnabled = true
        val controller = createController()
        val first = testTrack("1", "Earlier", "Artist")
        val current = testTrack("2", "Current", "Artist")
        controller.restoreFromSession(PlaybackSession(
            queue = listOf(first, current), currentIndex = 1, positionMs = 10_000L,
            wasPlaying = true, destination = Destination.NowPlaying,
            previousDestination = Destination.Home, radioActive = true,
            radioSeed = first,
        ))
        assertTrue(fakeRecommendations.appleSeeds.isEmpty())
        controller.activatePlaybackSession()
        assertEquals(listOf("1"), fakeRecommendations.appleSeeds)
        assertEquals(first.id, controller.state.value.history.single().track.id)
        assertEquals(current.id, controller.state.value.current?.track?.id)
    }

    @Test
    fun restoredSessionFollowsTheAutoplaySettingNotItsSavedFlag() {
        prefs.autoplayEnabled = true
        val controller = createController()
        val song = testTrack("1", "Only", "Artist")
        controller.restoreFromSession(PlaybackSession(
            queue = listOf(song), currentIndex = 0, positionMs = 0L,
            wasPlaying = true, destination = Destination.NowPlaying,
            previousDestination = Destination.Home, radioActive = false,
            radioSeed = song,
        ))
        assertTrue(controller.state.value.infinite)
        assertTrue(fakeRecommendations.appleSeeds.isEmpty())
        controller.activatePlaybackSession()
        assertEquals(listOf("1"), fakeRecommendations.appleSeeds)
    }

    @Test
    fun restoredSessionStaysOffWhenAutoplayIsOff() {
        prefs.autoplayEnabled = false
        val controller = createController()
        val song = testTrack("1", "Only", "Artist")
        controller.restoreFromSession(PlaybackSession(
            queue = listOf(song), currentIndex = 0, positionMs = 0L,
            wasPlaying = true, destination = Destination.NowPlaying,
            previousDestination = Destination.Home, radioActive = true,
            radioSeed = song,
        ))
        assertFalse(controller.state.value.infinite)
        controller.activatePlaybackSession()
        assertTrue(fakeRecommendations.appleSeeds.isEmpty())
    }

    @Test fun timelineSelectionAndNextKeepTheRadioSeed() {
        val controller = createController()
        controller.playContext((1..4).map { testTrack("$it", "Track $it", "Artist") }, 0)
        controller.advanceNext()
        assertEquals("1", controller.state.value.recommendationSeed?.id)
        controller.selectEntry(controller.state.value.upNext.last())
        assertEquals("1", controller.state.value.recommendationSeed?.id)
    }

    @Test fun failuresIgnoreStaleEntriesAndBypassRepeatOneWithoutRecordingFailedHistory() {
        val controller = createController()
        val first = testTrack("1", "Unavailable", "Artist")
        controller.playContext(listOf(first, first, testTrack("2", "Good", "Other")), 0)
        controller.setRepeat(PlaybackRepeatMode.One)
        val failedId = controller.state.value.current!!.entryId
        assertEquals("2", controller.skipFailedCurrent(failedId)?.track?.id)
        assertEquals(1, controller.state.value.consecutiveFailures)
        assertTrue(controller.state.value.history.isEmpty())
        assertEquals(3, controller.state.value.contextEntries.size)
        assertNull(controller.skipFailedCurrent(failedId))
        assertEquals("2", controller.state.value.current?.track?.id)
        assertEquals(1, controller.state.value.consecutiveFailures)
    }

    @Test fun failureCircuitStopsAnUnboundedAutomaticSkipChainAndSuccessResetsIt() {
        val controller = createController()
        controller.playContext((1..10).map { testTrack("$it", "Track $it", "Artist") }, 0)
        repeat(3) { controller.skipFailedCurrent(controller.state.value.current!!.entryId) }
        assertEquals(3, controller.state.value.consecutiveFailures)
        controller.markCurrentPlaybackStarted(-1)
        assertEquals(3, controller.state.value.consecutiveFailures)
        controller.markCurrentPlaybackStarted(controller.state.value.current!!.entryId)
        assertEquals(0, controller.state.value.consecutiveFailures)
        repeat(PlaybackQueueController.MAX_CONSECUTIVE_FAILURES) {
            controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        }
        assertTrue(controller.state.value.failureLimitReached)
        val stopped = controller.state.value.current!!.entryId
        assertNull(controller.skipFailedCurrent(stopped))
        assertEquals(stopped, controller.state.value.current?.entryId)
        assertFalse(controller.state.value.awaitingNext)
        assertTrue(controller.state.value.autoplayStatus is AutoplayStatus.Error)
    }

    @Test fun repeatAllCyclesOnlyThePlayableRemainingContext() {
        val controller = createController()
        controller.playContext((1..3).map { testTrack("$it", "Track $it", "Artist") }, 0)
        controller.setRepeat(PlaybackRepeatMode.All)
        controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        assertEquals("3", controller.advanceNext(manual = false)?.track?.id)
        assertEquals("2", controller.advanceNext(manual = false)?.track?.id)
        assertEquals("3", controller.advanceNext(manual = false)?.track?.id)
    }

    @Test fun failedAutoplayCannotReturnThroughAnotherProviderPage() {
        prefs.autoplayEnabled = true
        fakeRecommendations.amStationTracks = (2..22).map { testTrack("$it", "Candidate $it", "Artist $it") }
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Anchor", "Original")), 0)
        controller.advanceNext()
        controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        repeat(10) { controller.advanceNext() }
        assertTrue(controller.state.value.autoplay.none { it.track.id == "2" })
        assertTrue(controller.state.value.history.none { it.track.id == "2" })
        assertEquals("1", controller.state.value.recommendationSeed?.id)
    }

    @Test fun failedSingleSeedCanStillWaitForItsOriginalRadioWithoutReplayingIt() {
        prefs.autoplayEnabled = true
        val pending = CompletableDeferred<Pair<String?, List<Track>>>()
        fakeRecommendations.deferredPage = pending
        val controller = createController()
        val anchor = testTrack("1", "Unavailable audio", "Artist")
        controller.playContext(listOf(anchor), 0)
        val failed = controller.state.value.current!!.entryId
        assertNull(controller.skipFailedCurrent(failed))
        assertTrue(controller.state.value.awaitingNext)
        assertEquals("1", controller.state.value.recommendationSeed?.id)
        pending.complete("station-1" to listOf(anchor, testTrack("2", "Playable next", "Other")))
        assertEquals("2", controller.state.value.current?.track?.id)
        assertEquals(listOf("1", "2"), playedTracks.map { it.id })
        assertFalse(controller.state.value.awaitingNext)
        assertEquals(1, controller.state.value.consecutiveFailures)
        assertEquals("2", controller.state.value.recommendationSeed?.id)
    }

    @Test fun failedHistoricalOccurrenceIsRemovedBeforePreviousNavigation() {
        val controller = createController()
        val unavailable = testTrack("1", "Unavailable", "Artist")
        val middle = testTrack("2", "Middle", "Other")
        val last = testTrack("3", "Last", "Another")
        controller.playContext(listOf(unavailable, middle, unavailable, last), 2)
        controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        assertEquals(listOf("2"), controller.state.value.history.map { it.track.id })
        assertEquals("2", controller.advancePrevious(0)?.track?.id)
        assertTrue(controller.state.value.history.isEmpty())
        assertEquals(listOf("3"), controller.state.value.upNext.map { it.track.id })
        assertTrue(playedTracks.drop(1).none { it.id == "1" })
    }

    @Test fun previousDoesNotRestartAKnownFailedCurrentWithoutAHealthyHistory() {
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Unavailable", "Artist")), 0)
        controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        assertNull(controller.advancePrevious(5_000))
        assertEquals(listOf("1"), playedTracks.map { it.id })
    }

    @Test fun unavailableAnchorUsesAHealthyQueuedFallbackRatherThanRecreatingItsBrokenStation() {
        prefs.autoplayEnabled = true
        fakeRecommendations.amStationTracks = (2..22).map { testTrack("$it", "Candidate $it", "Artist $it") }
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Removed anchor", "Original")), 0)
        fakeRecommendations.amStationTracks = (30..50).map { testTrack("$it", "Apple $it", "Artist $it") }
        controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        assertEquals("2", controller.state.value.current?.track?.id)
        assertEquals("2", controller.state.value.recommendationSeed?.id)
        assertNull(controller.state.value.amStationId)
        controller.clearUpcoming()
        assertEquals(listOf("1", "2"), fakeRecommendations.appleSeeds)
    }

    @Test fun recommendationTimeoutLeavesRetryableStateRatherThanPermanentLoading() = runBlocking {
        prefs.autoplayEnabled = true
        fakeRecommendations.timeOut = true
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Anchor", "Artist")), 0)
        controller.advanceNext()
        withTimeout(1_000) { controller.state.first { it.autoplayStatus is AutoplayStatus.Error } }
        assertFalse(controller.state.value.awaitingNext)
        fakeRecommendations.timeOut = false
        fakeRecommendations.amStationTracks = (2..22).map { testTrack("$it", "Fresh $it", "Other $it") }
        controller.advanceNext()
        assertEquals("2", controller.state.value.current?.track?.id)
    }

    @Test fun playedTimelineHasNoTwoHundredSongCutoffAndDropsOldLyrics() {
        val controller = createController()
        val lyrics = listOf(dev.amatv.model.LyricLine(words = listOf(dev.amatv.model.LyricWord("word", 0, 1_000))))
        controller.playContext((1..320).map { testTrack("$it", "Song $it", "Artist").copy(lyrics = lyrics) }, 0)
        repeat(310) {
            controller.markCurrentPlaybackStarted(controller.state.value.current!!.entryId)
            controller.advanceNext()
        }
        assertEquals(310, controller.state.value.history.size)
        assertEquals(310, controller.state.value.currentTimelineIndex)
        assertEquals(320, controller.state.value.timelineEntries.size)
        assertEquals("1", controller.state.value.history.first().track.id)
        assertTrue(controller.state.value.history.all { it.track.lyrics.isEmpty() && it.wasPlayed })
    }

    @Test fun unplayedAlbumPrefixRemainsNavigableWithoutPretendingToBePlayed() {
        val controller = createController()
        controller.playContext((1..5).map { testTrack("$it", "Song $it", "Artist") }, 2)
        assertEquals(2, controller.state.value.history.size)
        assertEquals(0, controller.state.value.currentTimelineIndex)
        assertEquals(listOf("3", "4", "5"), controller.state.value.timelineEntries.map { it.track.id })
        assertEquals(5, controller.state.value.sessionEntries.size)
        assertEquals("2", controller.advancePrevious(0)?.track?.id)
    }

    @Test fun tappingPlayedHistoryPreservesFutureRailSeedContextAndSessionIdentity() {
        prefs.autoplayEnabled = true
        fakeRecommendations.amStationTracks = (2..22).map { testTrack("$it", "Candidate $it", "Artist $it") }
        val controller = createController()
        controller.playContext(listOf(testTrack("1", "Anchor", "Original")), 0)
        controller.markCurrentPlaybackStarted(controller.state.value.current!!.entryId)
        controller.advanceNext()
        controller.markCurrentPlaybackStarted(controller.state.value.current!!.entryId)
        controller.advanceNext()
        val before = controller.state.value
        val future = before.autoplay.map { it.entryId }
        assertTrue(controller.selectTimelineEntry(before.history.first().entryId))
        val after = controller.state.value
        assertEquals(before.sessionId, after.sessionId)
        assertEquals(before.persistenceId, after.persistenceId)
        assertEquals(before.contextEntries, after.contextEntries)
        assertEquals(before.recommendationSeed, after.recommendationSeed)
        assertEquals(before.amStationId, after.amStationId)
        assertEquals(future, after.autoplay.map { it.entryId })
        assertEquals(listOf("2", "3"), after.upNext.map { it.track.id })
    }

    @Test fun timelineSelectUsesEntryIdToDistinguishRepeatedRecordings() {
        val controller = createController()
        val repeat = testTrack("1", "Repeated", "Artist")
        controller.playContext(listOf(repeat, repeat, testTrack("2", "Last", "Other")), 0)
        val firstId = controller.state.value.current!!.entryId
        controller.markCurrentPlaybackStarted(firstId)
        controller.advanceNext()
        val secondId = controller.state.value.current!!.entryId
        controller.markCurrentPlaybackStarted(secondId)
        controller.advanceNext()
        assertTrue(controller.selectTimelineEntry(firstId))
        assertEquals(firstId, controller.state.value.current?.entryId)
        assertEquals(secondId, controller.advanceNext()?.entryId)
    }

    @Test fun restoredSessionAndConfigurationChangesDoNotFetchBeforeExplicitPlay() {
        prefs.autoplayEnabled = true
        val controller = createController()
        val anchor = testTrack("1", "Anchor", "Artist")
        controller.restoreFromSession(PlaybackSession(
            listOf(anchor), 0, 10_000, true, Destination.NowPlaying, Destination.Home,
            true, anchor,
        ))
        controller.setInfinite(false)
        controller.setInfinite(true)
        controller.triggerRefillIfNeeded()
        assertTrue(fakeRecommendations.appleSeeds.isEmpty())
        controller.activatePlaybackSession()
        assertEquals(listOf("1"), fakeRecommendations.appleSeeds)
    }

    @Test fun confirmedPlayedHistoryRemainsVisibleWhenLaterOccurrenceFailsAndPreviousSkipsIt() {
        val controller = createController()
        val first = testTrack("1", "First", "One")
        val unavailable = testTrack("2", "Later unavailable", "Two")
        val middle = testTrack("3", "Middle", "Three")
        val last = testTrack("4", "Last", "Four")
        controller.playContext(listOf(first, unavailable, middle, unavailable, last), 0)
        repeat(3) {
            controller.markCurrentPlaybackStarted(controller.state.value.current!!.entryId)
            controller.advanceNext()
        }
        controller.skipFailedCurrent(controller.state.value.current!!.entryId)
        val timelineIds = controller.state.value.timelineEntries.map { it.entryId }
        assertEquals(listOf("1", "2", "3", "4"), controller.state.value.timelineEntries.map { it.track.id })
        assertEquals("3", controller.advancePrevious(0)?.track?.id)
        assertEquals("1", controller.advancePrevious(0)?.track?.id)
        assertEquals("3", controller.advanceNext()?.track?.id)
        assertEquals(timelineIds, controller.state.value.timelineEntries.map { it.entryId })
        val oldSeed = controller.state.value.recommendationSeed
        val historicalUnavailable = controller.state.value.history.first { it.track.id == "2" }
        assertTrue(controller.selectTimelineEntry(historicalUnavailable.entryId))
        assertEquals(oldSeed, controller.state.value.recommendationSeed)
    }

    @Test fun resetClearsAllQueuesAndRestoresDefaultState() {
        val controller = createController()
        val current = testTrack("1", "Current", "First")
        controller.playContext(listOf(current, testTrack("2", "Upcoming", "Second")), startIndex = 0)
        assertNotNull(controller.state.value.current)
        assertEquals(1, controller.state.value.upNext.size)

        controller.reset()
        assertNull(controller.state.value.current)
        assertTrue(controller.state.value.upNext.isEmpty())
        assertTrue(controller.state.value.autoplay.isEmpty())
        assertTrue(controller.state.value.history.isEmpty())
    }
}
