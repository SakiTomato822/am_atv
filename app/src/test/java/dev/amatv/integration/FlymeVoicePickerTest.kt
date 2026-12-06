package dev.amatv.integration

import dev.amatv.core.SettingsState
import dev.amatv.model.Track
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlymeVoicePickerTest {
    private val played = mutableListOf<Track>()
    private val logs = mutableListOf<String>()

    @Test fun oneVersionShowsNothing() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("a")))
        assertNull(picker.offer.value)
    }

    @Test fun showsAtMostFiveDistinctVersionsWithThePlayingSongFirst() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("b"), song("b")) + (1..6).map { song("x$it") })
        val offer = checkNotNull(picker.offer.value)
        assertEquals(listOf("a", "b", "x1", "x2", "x3"), offer.tracks.map { it.id })
    }

    @Test fun pickingAnotherVersionPlaysItAndClosesTheSheet() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("b")))
        picker.pick(checkNotNull(picker.offer.value), 1)
        assertEquals(listOf("b"), played.map { it.id })
        assertNull(picker.offer.value)
    }

    @Test fun pickingThePlayingSongOnlyCloses() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("b")))
        picker.pick(checkNotNull(picker.offer.value), 0)
        assertTrue(played.isEmpty())
        assertNull(picker.offer.value)
    }

    @Test fun aStaleSheetCannotPlay() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("b")))
        val old = checkNotNull(picker.offer.value)
        picker.dismiss("new-command")
        picker.pick(old, 1)
        assertTrue(played.isEmpty())
    }

    @Test fun closesItselfAfterFifteenSeconds() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("b")))
        advanceTimeBy(FlymeVoicePicker.TIMEOUT_MS - 1)
        runCurrent()
        assertNotNull(picker.offer.value)
        advanceTimeBy(2)
        runCurrent()
        assertNull(picker.offer.value)
        assertEquals("dismissed reason=timeout", logs.last())
    }

    @Test fun aNewSheetRestartsTheTimer() = runTest {
        val picker = FlymeVoicePicker(backgroundScope, played::add, logs::add)
        picker.show(listOf(song("a"), song("b")))
        advanceTimeBy(10_000)
        picker.show(listOf(song("c"), song("d")))
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf("c", "d"), checkNotNull(picker.offer.value).tracks.map { it.id })
    }

    @Test fun thePickerIsOnByDefault() {
        assertTrue(SettingsState().flymeVoicePickerEnabled)
    }

    private fun song(id: String) = Track(id, "Song $id", "Artist", "Album", 0, emptyList(), emptyList(), catalogId = id)
}
