package com.flaccuesplitter.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class CueEncodingDetectorTest {

    private val russianCue = """
        REM GENRE Рок
        REM DATE 1990
        PERFORMER "Кино"
        TITLE "Чёрный альбом"
        FILE "album.flac" WAVE
          TRACK 01 AUDIO
            TITLE "Кончится лето"
            INDEX 01 00:00:00
          TRACK 02 AUDIO
            TITLE "Красно-жёлтые дни"
            INDEX 01 05:55:00
    """.trimIndent()

    private val japaneseCue = """
        REM GENRE Soundtrack
        REM DATE 2001
        PERFORMER "久石譲"
        TITLE "千と千尋の神隠し"
        FILE "spirited.flac" WAVE
          TRACK 01 AUDIO
            TITLE "あの夏へ"
            INDEX 01 00:00:00
          TRACK 02 AUDIO
            TITLE "とおり道"
            INDEX 01 03:09:00
    """.trimIndent()

    @Test
    fun detectsUtf8WithBom() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = bom + russianCue.toByteArray(Charsets.UTF_8)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.UTF_8, result.detectedEncoding)
        assertEquals("Чёрный альбом", result.cueSheet.title)
        assertEquals("Кончится лето", result.cueSheet.files[0].tracks[0].title)
    }

    @Test
    fun detectsUtf8WithoutBom() {
        val bytes = russianCue.toByteArray(Charsets.UTF_8)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.UTF_8, result.detectedEncoding)
        assertEquals("Кино", result.cueSheet.performer)
    }

    @Test
    fun detectsUtf16LeWithBom() {
        val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val bytes = bom + russianCue.toByteArray(Charsets.UTF_16LE)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.UTF_16_LE, result.detectedEncoding)
        assertEquals("Чёрный альбом", result.cueSheet.title)
    }

    @Test
    fun detectsUtf16BeWithBom() {
        val bom = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        val bytes = bom + japaneseCue.toByteArray(Charsets.UTF_16BE)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.UTF_16_BE, result.detectedEncoding)
        assertEquals("千と千尋の神隠し", result.cueSheet.title)
    }

    @Test
    fun detectsUtf16LeWithoutBom() {
        val bytes = russianCue.toByteArray(Charsets.UTF_16LE)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.UTF_16_LE, result.detectedEncoding)
        assertEquals("Красно-жёлтые дни", result.cueSheet.files[0].tracks[1].title)
    }

    @Test
    fun detectsUtf16BeWithoutBom() {
        val bytes = russianCue.toByteArray(Charsets.UTF_16BE)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.UTF_16_BE, result.detectedEncoding)
        assertEquals("Кончится лето", result.cueSheet.files[0].tracks[0].title)
    }

    @Test
    fun detectsWindows1251() {
        val cp1251 = Charset.forName("windows-1251")
        val bytes = russianCue.toByteArray(cp1251)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.WINDOWS_1251, result.detectedEncoding)
        assertEquals("Кино", result.cueSheet.performer)
        assertEquals("Чёрный альбом", result.cueSheet.title)
        assertEquals("Кончится лето", result.cueSheet.files[0].tracks[0].title)
        assertEquals("Красно-жёлтые дни", result.cueSheet.files[0].tracks[1].title)
    }

    @Test
    fun detectsShiftJis() {
        val sjis = Charset.forName("Shift_JIS")
        val bytes = japaneseCue.toByteArray(sjis)
        val result = CueParser.parse(bytes, CueEncoding.AUTO)
        assertEquals(CueEncoding.SHIFT_JIS, result.detectedEncoding)
        assertEquals("久石譲", result.cueSheet.performer)
        assertEquals("千と千尋の神隠し", result.cueSheet.title)
        assertEquals("あの夏へ", result.cueSheet.files[0].tracks[0].title)
        assertEquals("とおり道", result.cueSheet.files[0].tracks[1].title)
    }

    @Test
    fun manualEncodingOverrideWorks() {
        val cp1251 = Charset.forName("windows-1251")
        val bytes = russianCue.toByteArray(cp1251)
        val result = CueParser.parse(bytes, CueEncoding.WINDOWS_1251)
        assertEquals(CueEncoding.WINDOWS_1251, result.detectedEncoding)
        assertEquals("Кончится лето", result.cueSheet.files[0].tracks[0].title)

        val sjis = Charset.forName("Shift_JIS")
        val sjisBytes = japaneseCue.toByteArray(sjis)
        val forcedSjis = CueParser.parse(sjisBytes, CueEncoding.SHIFT_JIS)
        assertEquals(CueEncoding.SHIFT_JIS, forcedSjis.detectedEncoding)
        assertEquals("久石譲", forcedSjis.cueSheet.performer)
        assertTrue(forcedSjis.cueSheet.files[0].tracks.size == 2)
    }
}
