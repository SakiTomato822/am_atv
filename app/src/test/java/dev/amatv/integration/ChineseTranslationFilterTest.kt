package dev.amatv.integration

import dev.amatv.flyme.FolioLyricsOptionStatus
import dev.amatv.flyme.lyricTranslationAvailable
import dev.amatv.flyme.resolveLyricsOptionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ChineseTranslationFilterTest {
    @Test
    fun dropsScriptOnlyAndFormattingOnlyTranslationsPerLine() {
        val lines = parse(
            inlineLine("紙龍搬書", "纸龙搬书") +
                inlineLine("【纸 龙】&#xA0;搬书！🧪", "(紙龍)，搬書") +
                inlineLine("A paper dragon sorts buttons", "纸龙整理纽扣") +
                inlineLine("紙の竜が本を運ぶ", "纸龙搬书") +
                inlineLine("阮毋搬書", "我们不搬书") +
                inlineLine("佢搬書", "他搬书"),
        )

        assertEquals(
            listOf(null, null, "纸龙整理纽扣", "纸龙搬书", "我们不搬书", "他搬书"),
            lines.map { it.translation },
        )
        assertTrue(lyricTranslationAvailable(lines, enhancementsReady = true))
    }

    @Test
    fun dropsIdenticalEnglishTranslation() {
        val line = AppleTtmlParser.parse(
            ttml(inlineLine("A robot counts spoons", "A robot counts spoons")),
            includeTranslations = true,
        ).single()

        assertNull(line.translation)
    }

    @Test
    fun filtersBackgroundAndMainTranslationsIndependently() {
        val lines = parse(
            body = """
                <p begin="0s" end="1s" itunes:key="L1">
                  <span begin="0s" end="1s">紙龍搬書</span>
                  <span role="x-bg"><span begin="0s" end="1s">木鳥搬書</span></span>
                </p>
                <p begin="1s" end="2s" itunes:key="L2">
                  <span begin="1s" end="2s">紙龍搬書</span>
                  <span role="x-bg"><span begin="1s" end="2s">The wooden bird counts</span></span>
                </p>
            """,
            localized = ttml(
                body = "",
                head = translationHead(
                    """
                    <itunes:text for="L1">The paper dragon carries books<span role="x-bg">木鸟搬书</span></itunes:text>
                    <itunes:text for="L2">纸龙搬书<span role="x-bg">木鸟数数</span></itunes:text>
                    """,
                ),
            ),
        )

        assertEquals("The paper dragon carries books", lines[0].translation)
        assertNull(lines[0].backgroundTranslation)
        assertNull(lines[1].translation)
        assertEquals("木鸟数数", lines[1].backgroundTranslation)
        assertTrue(lyricTranslationAvailable(listOf(lines[1]), enhancementsReady = true))
    }

    @Test
    fun duplicateLocalizedTextDoesNotMaskAnInlineTranslation() {
        val line = parse(
            body = """
                <p begin="0s" end="1s" itunes:key="L1">
                  A robot counts spoons<span role="x-translation">机器人数勺子</span>
                </p>
            """,
            localized = ttml("""<p begin="0s" end="1s" itunes:key="L1">A robot counts spoons</p>"""),
        ).single()

        assertEquals("机器人数勺子", line.translation)
    }

    @Test
    fun settingsReportUnavailableWhenEveryTranslationIsDropped() {
        val lines = parse(
            body = """<p begin="0s" end="1s" itunes:key="L1">紙龍搬書</p>""" +
                inlineLine("TINY ROBOT！", "tiny robot"),
            head = translationHead("""<itunes:text for="L1">纸龙搬书</itunes:text>"""),
        )

        assertEquals(listOf(null, null), lines.map { it.translation })
        val available = lyricTranslationAvailable(lines, enhancementsReady = true)
        assertFalse(available)
        assertEquals(
            FolioLyricsOptionStatus.Unavailable,
            resolveLyricsOptionStatus(
                optionEnabled = true,
                optionAvailable = available,
                enhancementsReady = true,
                enhancementsFailed = false,
            ),
        )
    }

    private fun parse(body: String, head: String = "", localized: String? = null) = AppleTtmlParser.parse(
        canonicalTtml = ttml(body, head),
        localizationTtml = localized,
        translationLocale = Locale.SIMPLIFIED_CHINESE,
        includeTranslations = true,
        includePronunciations = false,
        // Local JVM tests supply mappings for the fixture characters in place of Android ICU.
        simplify = { it.replace('紙', '纸').replace('龍', '龙').replace('書', '书').replace('鳥', '鸟') },
    )

    private fun inlineLine(original: String, translation: String) =
        """<p>$original<span role="x-translation">$translation</span></p>"""

    private fun translationHead(text: String) = """
        <head><metadata><itunes:translations>
          <itunes:translation xml:lang="zh-Hans">$text</itunes:translation>
        </itunes:translations></metadata></head>
    """.trimIndent()

    private fun ttml(body: String, head: String = "") = """
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
          $head
          <body><div>$body</div></body>
        </tt>
    """.trimIndent()
}
