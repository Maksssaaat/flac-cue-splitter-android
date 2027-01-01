package com.flaccuesplitter.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputFileNameFormatterTest {

    private fun samplePlan(trackNumber: Int = 3, title: String = "AC/DC: Live? *Best*"): TrackSplitPlan {
        val sheet = CueSheet(
            title = "Album",
            performer = "Artist",
            rem = mapOf("DATE" to "1999", "GENRE" to "Rock", "DISC" to "1"),
        )
        val track = CueTrack(number = trackNumber, title = title, performer = "Band", isrc = "US1234567890")
        return TrackSplitPlan(
            trackNumber = trackNumber,
            isHtoa = trackNumber == 0,
            sourceFileName = "album.flac",
            startSample = 0L,
            endSample = 44100L,
            sampleRate = 44100,
            totalSamples = 44100L,
            channels = 2,
            bitsPerSample = 16,
            track = track,
            album = sheet,
            hasPregapIncluded = false,
            totalAudioTracks = 12,
        )
    }

    @Test
    fun formatsDefaultTemplateAndSanitizesIllegalChars() {
        val name = OutputFileNameFormatter.format(OutputFileNameFormatter.DEFAULT_TEMPLATE, samplePlan())
        assertEquals("03 - AC_DC_ Live_ _Best_.flac", name)
    }

    @Test
    fun handlesReservedWindowsNamesAndLongNames() {
        assertEquals("CON_.flac", OutputFileNameFormatter.sanitizeFileName("CON.flac"))
        assertEquals("nul_.flac", OutputFileNameFormatter.sanitizeFileName("nul"))
        val veryLong = "a".repeat(260) + ".flac"
        val sanitized = OutputFileNameFormatter.sanitizeFileName(veryLong)
        assertTrue(sanitized.length <= 200)
        assertTrue(sanitized.endsWith(".flac"))
    }

    @Test
    fun formatsCustomTemplateWithArtistAndYear() {
        val name = OutputFileNameFormatter.format(
            "{disc}-{track:02} {artist} - {title} ({year})",
            samplePlan(trackNumber = 1, title = "Intro"),
        )
        assertEquals("1-01 Band - Intro (1999).flac", name)
    }

    @Test
    fun resolvesNameConflictsForAllStrategies() {
        val existing = setOf("01 - intro.flac", "01 - intro (1).flac")
        assertEquals(
            "01 - intro (2).flac",
            OutputFileNameFormatter.resolveConflict("01 - intro.flac", existing, ConflictStrategy.RENAME),
        )
        assertNull(
            OutputFileNameFormatter.resolveConflict("01 - intro.flac", existing, ConflictStrategy.SKIP),
        )
        assertEquals(
            "01 - intro.flac",
            OutputFileNameFormatter.resolveConflict("01 - intro.flac", existing, ConflictStrategy.OVERWRITE),
        )
    }
}
