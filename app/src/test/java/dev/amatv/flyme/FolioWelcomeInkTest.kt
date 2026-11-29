package dev.amatv.flyme

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FolioWelcomeInkTest {
    private val first = WelcomeInkPoint(0f, 0.125f, 0f, 0f)
    private val second = WelcomeInkPoint(1f, 0.25f, 1f, 160f)
    private val timeline = WelcomeInkTimeline(listOf(listOf(first, second), listOf(first, second)))

    @Test
    fun parsesLittleEndianStrokesInWritingOrder() {
        val fixture = ByteBuffer.allocate(2 + 2 + 32 + 2 + 16).order(ByteOrder.LITTLE_ENDIAN)
        fixture.putShort(2).putShort(2)
        listOf(first, second).forEach { fixture.putFloat(it.x).putFloat(it.y).putFloat(it.pressure).putFloat(it.ms) }
        fixture.putShort(1).putFloat(0.5f).putFloat(0.125f).putFloat(0.75f).putFloat(0f)

        assertEquals(
            listOf(listOf(first, second), listOf(WelcomeInkPoint(0.5f, 0.125f, 0.75f, 0f))),
            parseWelcomeInk(fixture.array()),
        )
    }

    @Test
    fun usesTheRecordedDurationsAndOneGapAtTwoPointThreeTimesSpeed() {
        assertEquals((160f + 140f + 160f) / 2.3f, timeline.writingMs, 0f)
        assertEquals(1672.5f, timeline.durationMs, 0.001f)
    }

    @Test
    fun interpolatesTheTipAndHoldsTheCompletedPrefixBetweenStrokes() {
        assertEquals(WelcomeInkFrame(0), timeline.frameAt(0f))
        val halfway = timeline.frameAt(80f / 2.3f)
        assertEquals(0, halfway.completedStrokes)
        val halfwayTip = requireNotNull(halfway.tip)
        assertEquals(0, halfwayTip.lastPointIndex)
        assertEquals(0.5f, halfwayTip.point.x, 0.0001f)
        assertEquals(0.1875f, halfwayTip.point.y, 0.0001f)
        assertEquals(WelcomeInkFrame(1), timeline.frameAt(160f / 2.3f))
        assertEquals(WelcomeInkFrame(1), timeline.frameAt(299f / 2.3f))
        val nextStroke = timeline.frameAt(340f / 2.3f)
        assertEquals(1, nextStroke.completedStrokes)
        assertEquals(0.25f, requireNotNull(nextStroke.tip).point.x, 0.0001f)
        assertEquals(WelcomeInkFrame(2), timeline.frameAt(timeline.writingMs))
    }

    @Test
    fun holdsThenMorphsAndBeginsTheRevealBeforeTheInkDisappears() {
        val morphStart = timeline.writingMs + 280f
        assertEquals(WelcomeInkFrame(2), timeline.frameAt(morphStart))
        val midMorph = timeline.frameAt(morphStart + 325f)
        assertEquals(2, midMorph.completedStrokes)
        assertEquals(0.5f, midMorph.morph, 0.0001f)
        assertEquals(32.5f / 900f, midMorph.reveal, 0.0001f)
        assertEquals(1f - 0.38f / 0.45f, midMorph.inkAlpha, 0.0001f)
        assertFalse(timeline.hasVisibleInk(morphStart + 650f))
    }

    @Test
    fun skipProducesTheSameEndStateFromWritingHoldMorphAndReveal() {
        val end = timeline.frameAt(timeline.durationMs)
        assertEquals(WelcomeInkFrame(2, morph = 1f, reveal = 1f, finished = true), end)
        assertEquals(0f, end.inkAlpha, 0f)
        listOf(50f, 400f, 800f, 1200f).forEach { elapsed ->
            assertFalse(timeline.frameAt(elapsed).finished)
            assertEquals(end, timeline.frameAt(elapsed, skip = true))
        }
    }
}
