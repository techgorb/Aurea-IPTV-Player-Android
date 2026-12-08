package com.techgorb.iptv.nativeapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadedSubtitleParserTest {
    @Test fun parsesSrtAndCleansMarkupAndEntities() {
        val cues = DownloadedSubtitleParser.parseText(
            "1\r\n00:00:01,000 --> 00:00:02,500\r\nHello <i>world</i> &amp; friends\r\n"
        )
        assertEquals(1, cues.size)
        assertEquals(1_000L, cues.single().startMs)
        assertEquals(2_500L, cues.single().endMs)
        assertEquals("Hello world & friends", cues.single().text)
    }

    @Test fun parsesWebVttCueSettingsAndOffsets() {
        val cues = DownloadedSubtitleParser.parseText(
            "WEBVTT\n\n00:00:05.000 --> 00:00:06.000 align:start\n<v Speaker>Hi there</v>",
            500L
        )
        assertEquals(1, cues.size)
        assertEquals(5_500L, cues.single().startMs)
        assertEquals(6_500L, cues.single().endMs)
        assertEquals("Hi there", cues.single().text)
    }

    @Test fun parsesAssDialogueWithCommasAndLineBreaks() {
        val ass = """[Script Info]
Title: test
[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Dialogue: 0,0:00:01.20,0:00:03.50,Default,,0,0,0,,Hello, world!\NSecond line
"""
        val cues = DownloadedSubtitleParser.parseText(ass)
        assertEquals(1, cues.size)
        assertEquals(1_200L, cues.single().startMs)
        assertEquals(3_500L, cues.single().endMs)
        assertEquals("Hello, world!\nSecond line", cues.single().text)
    }

    @Test fun cueLookupHonoursGapsAndEndExclusiveTiming() {
        val cues = DownloadedSubtitleParser.parseText(
            "00:00:01.000 --> 00:00:02.000\nA\n\n00:00:03.000 --> 00:00:04.000\nB"
        )
        assertEquals("A", DownloadedSubtitleParser.cueAt(cues, 1_000L)?.text)
        assertEquals("A", DownloadedSubtitleParser.cueAt(cues, 1_999L)?.text)
        assertNull(DownloadedSubtitleParser.cueAt(cues, 2_000L)) // End is exclusive.
        assertNull(DownloadedSubtitleParser.cueAt(cues, 2_500L)) // Gap between cues.
        assertEquals("B", DownloadedSubtitleParser.cueAt(cues, 3_000L)?.text) // Start is inclusive.
        assertEquals("B", DownloadedSubtitleParser.cueAt(cues, 3_999L)?.text)
        assertTrue(DownloadedSubtitleParser.cueAt(cues, 4_000L) == null) // Final end is exclusive.
    }

    @Test fun writesWebVttForCastingThatParsesBack() {
        val cues = DownloadedSubtitleParser.parseText(
            "1\n00:00:01,000 --> 00:00:02,500\nTom & Jerry <3\n\n2\n01:02:03,004 --> 01:02:05,000\nLine one\nLine two\n", 500L)
        val vtt = DownloadedSubtitleParser.toWebVtt(cues)
        assertTrue(vtt.startsWith("WEBVTT\n\n"))
        assertTrue(vtt.contains("00:00:01.500 --> 00:00:03.000\nTom &amp; Jerry &lt;3\n"))
        val back = DownloadedSubtitleParser.parseText(vtt)
        assertEquals(2, back.size)
        assertEquals("Tom & Jerry <3", back[0].text)
        assertEquals(3_723_504L, back[1].startMs)
        assertEquals("Line one\nLine two", back[1].text)
    }
}
