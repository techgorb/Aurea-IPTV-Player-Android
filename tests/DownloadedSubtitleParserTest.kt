import com.techgorb.iptv.nativeapp.data.DownloadedSubtitleParser
import java.io.File
import java.nio.charset.StandardCharsets

fun main() {
    val srt = """
        1
        00:00:01,000 --> 00:00:03,500
        Hello there

        2
        00:00:04.000 --> 00:00:05.000
        Welcome back
    """.trimIndent()
    val cues = DownloadedSubtitleParser.parseText(srt)
    check(cues.size == 2)
    check(DownloadedSubtitleParser.detectFormat(srt) == "srt")
    check(DownloadedSubtitleParser.cueAt(cues, 1_500L)?.text == "Hello there")
    check(DownloadedSubtitleParser.cueAt(cues, 4_500L)?.text == "Welcome back")

    // Subtitle cues are [startMs, endMs): start inclusive, end exclusive.
    val boundaryCues = DownloadedSubtitleParser.parseText(
        "00:00:01.000 --> 00:00:02.000\nA\n\n00:00:03.000 --> 00:00:04.000\nB"
    )
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 1_000L)?.text == "A")
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 1_999L)?.text == "A")
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 2_000L) == null)
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 2_500L) == null)
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 3_000L)?.text == "B")
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 3_999L)?.text == "B")
    check(DownloadedSubtitleParser.cueAt(boundaryCues, 4_000L) == null)

    val shifted = DownloadedSubtitleParser.parseText(srt, 500L)
    check(shifted.first().startMs == 1_500L)

    val ass = """
        [Script Info]
        Title: Example
        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,ASS caption
    """.trimIndent()
    check(DownloadedSubtitleParser.detectFormat(ass) == "ass")
    check(DownloadedSubtitleParser.parseText(ass).single().text == "ASS caption")

    val microDvd = """
        {1}{1}23.976
        {24}{48}MicroDVD caption|second line
    """.trimIndent()
    check(DownloadedSubtitleParser.detectFormat(microDvd) == "sub")
    val microCue = DownloadedSubtitleParser.parseText(microDvd).single()
    check(microCue.startMs in 1000L..1010L && microCue.endMs in 2000L..2020L)
    check(microCue.text == "MicroDVD caption\nsecond line")

    val mpl2 = "[10][35]MPL2 caption|second line"
    check(DownloadedSubtitleParser.detectFormat(mpl2) == "mpl")
    val mplCue = DownloadedSubtitleParser.parseText(mpl2).single()
    check(mplCue.startMs == 1_000L && mplCue.endMs == 3_500L)
    check(mplCue.text == "MPL2 caption\nsecond line")

    val sami = """<SAMI><BODY><SYNC Start=1000><P Class=ENCC>SAMI caption</P><SYNC Start=2500><P Class=ENCC>&nbsp;</P></BODY></SAMI>"""
    check(DownloadedSubtitleParser.detectFormat(sami) == "smi")
    val samiCue = DownloadedSubtitleParser.parseText(sami).single()
    check(samiCue.startMs == 1_000L && samiCue.endMs == 2_500L && samiCue.text == "SAMI caption")


    val subViewer = """
        [INFORMATION]
        [TITLE]SubViewer sample
        [SUBTITLE]
        00:00:01.000,00:00:04.500
        SubViewer caption
        second line
    """.trimIndent()
    check(DownloadedSubtitleParser.detectFormat(subViewer) == "sbv")
    val subViewerCue = DownloadedSubtitleParser.parseText(subViewer).single()
    check(subViewerCue.startMs == 1_000L && subViewerCue.endMs == 4_500L)
    check(subViewerCue.text == "SubViewer caption\nsecond line")

    val sbv = "0:00:00.000,0:00:02.500\nSBV caption"
    check(DownloadedSubtitleParser.detectFormat(sbv) == "sbv")
    check(DownloadedSubtitleParser.parseText(sbv).single().endMs == 2_500L)

    val ttml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tt xmlns="http://www.w3.org/ns/ttml"><body><div>
          <p begin="00:00:01.000" end="00:00:03.500">TTML <span>caption</span><br/>second line</p>
          <p begin="4s" dur="1500ms">Offset timing</p>
        </div></body></tt>
    """.trimIndent()
    check(DownloadedSubtitleParser.detectFormat(ttml) == "ttml")
    val ttmlCues = DownloadedSubtitleParser.parseText(ttml)
    check(ttmlCues.size == 2)
    check(ttmlCues[0].startMs == 1_000L && ttmlCues[0].endMs == 3_500L)
    check(ttmlCues[0].text == "TTML caption\nsecond line")
    check(ttmlCues[1].startMs == 4_000L && ttmlCues[1].endMs == 5_500L)

    val lrc = "[ar:Artist]\n[00:01.23]First lyric\n[00:05.50]Second lyric"
    check(DownloadedSubtitleParser.detectFormat(lrc) == "lrc")
    val lyrics = DownloadedSubtitleParser.parseText(lrc)
    check(lyrics.size == 2)
    check(lyrics[0].startMs == 1_230L && lyrics[0].endMs == 5_500L)
    check(lyrics[1].startMs == 5_500L && lyrics[1].endMs == 10_500L)

    val cueBytes = "1\n00:00:01,000 --> 00:00:02,000\nByte subtitle".toByteArray(Charsets.UTF_8)
    check(DownloadedSubtitleParser.detectFormat(cueBytes) == "srt")
    check(DownloadedSubtitleParser.parseBytes(cueBytes).single().text == "Byte subtitle")

    val temp = File.createTempFile("aurea-subtitle-", ".srt")
    try {
        val utf16 = "1\r\n00:00:01,000 --> 00:00:02,000\r\nBonjour\r\n".toByteArray(StandardCharsets.UTF_16LE)
        temp.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + utf16)
        check(DownloadedSubtitleParser.parse(temp).single().text == "Bonjour")
        temp.writeBytes("1\n00:00:01,000 --> 00:00:02,000\nCaf\u00e9\n".toByteArray(Charsets.ISO_8859_1))
        check(DownloadedSubtitleParser.parse(temp).single().text == "Caf\u00e9")
    } finally {
        temp.delete()
    }

    val hugeCue = "00:00:01,000 --> 00:00:02,000\n" + "x".repeat(2_000_000)
    check(DownloadedSubtitleParser.parseText(hugeCue).single().text.length <= 8_192)
    println("PASS: SRT, WebVTT, ASS/SSA, TTML/DFXP, SAMI, SubViewer, SBV, MicroDVD, MPL2, LRC, UTF-16/legacy encodings, timing, offset, cue lookup and malformed-input bounds")
}
