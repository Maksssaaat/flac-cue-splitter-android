package com.flaccuesplitter.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CueParserTest {

    @Test
    fun parsesAllStandardDirectives() {
        val cue = """
            REM GENRE "Progressive Rock"
            REM DATE 1973
            REM DISCID 750A1B09
            REM COMMENT "ExactAudioCopy v1.6"
            REM DISCNUMBER 1
            REM TOTALDISCS 2
            CATALOG 0077774600125
            PERFORMER "Pink Floyd"
            TITLE "The \"Dark\" Side"
            SONGWRITER "Roger Waters"
            FILE "Album Image.wav" WAVE
              TRACK 01 AUDIO
                TITLE "Speak to Me"
                PERFORMER "Pink Floyd"
                ISRC GBAYE7300001
                FLAGS DCP PRE
                PREGAP 00:02:00
                INDEX 00 00:00:00
                INDEX 01 00:00:32
                POSTGAP 00:01:00
              TRACK 02 AUDIO
                TITLE "Breathe"
                ISRC GBAYE7300002
                FLAGS 4CH SCMS
                REM COMPOSER "Gilmour / Wright"
                INDEX 00 01:05:10
                INDEX 01 01:07:20
        """.trimIndent()

        val result = CueParser.parseText(cue)
        val sheet = result.cueSheet

        assertEquals("0077774600125", sheet.catalog)
        assertEquals("Pink Floyd", sheet.performer)
        assertEquals("The \"Dark\" Side", sheet.title)
        assertEquals("Roger Waters", sheet.songwriter)
        assertEquals("Progressive Rock", sheet.genre)
        assertEquals("1973", sheet.date)
        assertEquals("750A1B09", sheet.discId)
        assertEquals("ExactAudioCopy v1.6", sheet.comment)
        assertEquals("1", sheet.discNumber)
        assertEquals("2", sheet.discTotal)
        assertEquals(1, sheet.files.size)

        val file = sheet.files[0]
        assertEquals("Album Image.wav", file.fileName)
        assertEquals("WAVE", file.fileType)
        assertEquals(2, file.tracks.size)

        val t1 = file.tracks[0]
        assertEquals(1, t1.number)
        assertEquals("Speak to Me", t1.title)
        assertEquals("GBAYE7300001", t1.isrc)
        assertEquals(setOf(CueFlag.DCP, CueFlag.PRE), t1.flags)
        assertEquals(CueTime(0, 2, 0), t1.pregap)
        assertEquals(CueTime(0, 1, 0), t1.postgap)
        assertEquals(CueTime(0, 0, 0), t1.index00?.time)
        assertEquals(CueTime(0, 0, 32), t1.index01?.time)

        val t2 = file.tracks[1]
        assertEquals(setOf(CueFlag.FOUR_CH, CueFlag.SCMS), t2.flags)
        assertEquals("Gilmour / Wright", t2.rem["COMPOSER"])
        assertEquals(CueTime(1, 5, 10), t2.index00?.time)
        assertEquals(CueTime(1, 7, 20), t2.index01?.time)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun parsesMultipleFileDirectivesAndCrlf() {
        val cue = "TITLE \"Multi\"\r\n" +
            "FILE \"side_a.flac\" WAVE\r\n" +
            "  TRACK 01 AUDIO\r\n" +
            "    TITLE \"A1\"\r\n" +
            "    INDEX 01 00:00:00\r\n" +
            "FILE \"side_b.flac\" WAVE\r\n" +
            "  TRACK 02 AUDIO\r\n" +
            "    TITLE \"B1\"\r\n" +
            "    INDEX 01 00:00:00\r\n"

        val result = CueParser.parseText(cue)
        assertEquals(2, result.cueSheet.files.size)
        assertEquals("side_a.flac", result.cueSheet.files[0].fileName)
        assertEquals("side_b.flac", result.cueSheet.files[1].fileName)
        assertEquals(1, result.cueSheet.files[0].tracks.size)
        assertEquals(1, result.cueSheet.files[1].tracks.size)
    }

    @Test
    fun reportsMalformedTimesAndDuplicateIndices() {
        val cue = """
            FILE "bad.flac" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:65:00
                INDEX 01 00:00:75
                INDEX 01 00:00:10
                INDEX 01 00:00:20
              TRACK 01 AUDIO
                INDEX 01 01:00:00
        """.trimIndent()

        val result = CueParser.parseText(cue)
        val codes = result.warnings.map { it.code }
        assertTrue(codes.contains(CueWarningCode.INVALID_TIME))
        assertTrue(codes.contains(CueWarningCode.DUPLICATE_INDEX))
        assertTrue(codes.contains(CueWarningCode.DUPLICATE_TRACK))
        assertNotNull(result.cueSheet.files[0].tracks[0].index01)
    }

    @Test
    fun convertsCueTimeToExactSamplesInLong() {
        // 1 second = 75 frames
        assertEquals(44100L, CueTime(0, 1, 0).toSample(44100))
        assertEquals(96000L, CueTime(0, 1, 0).toSample(96000))
        assertEquals(192000L, CueTime(0, 1, 0).toSample(192000))
        // Long overflow check at 192 kHz, 120 minutes
        val t = CueTime(120, 0, 0)
        val expected = (120L * 60L * 75L * 192000L) / 75L
        assertEquals(expected, t.toSample(192000))
        // Non-integer division uses exact integer formula totalFrames * sampleRate / 75
        assertEquals((1L * 44100L) / 75L, CueTime(0, 0, 1).toSample(44100))
    }

    @Test
    fun parsesUnquotedFileAndHandlesTrackBeforeFile() {
        val cue = """
            TRACK 01 AUDIO
            FILE album.flac WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
        """.trimIndent()

        val result = CueParser.parseText(cue)
        assertTrue(result.warnings.any { it.code == CueWarningCode.SYNTAX_ERROR })
        assertEquals("album.flac", result.cueSheet.files[0].fileName)
    }
}
