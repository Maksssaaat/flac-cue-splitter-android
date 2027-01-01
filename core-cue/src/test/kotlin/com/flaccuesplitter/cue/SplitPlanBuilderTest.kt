package com.flaccuesplitter.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitPlanBuilderTest {

    @Test
    fun resolvesWavToFlacCaseInsensitivelyAndStripsWindowsPath() {
        val resolved = AudioFileResolver.resolve(
            requestedFileName = """C:\Rips\My Album.WAV""",
            availableFiles = listOf("my album.flac", "cover.jpg"),
        )
        assertEquals("my album.flac", resolved.resolvedName)
        assertTrue(resolved.substitutedFromWav)
    }

    @Test
    fun appendsIndex00ToPreviousTrackWhenEnabled() {
        val cue = CueParser.parseText(
            """
            TITLE "Gap Test"
            FILE "disc.wav" WAVE
              TRACK 01 AUDIO
                TITLE "One"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Two"
                INDEX 00 00:08:00
                INDEX 01 00:10:00
            """.trimIndent(),
        ).cueSheet

        val totalSamples = 20L * 44100L
        val info = mapOf("disc.flac" to AudioFileInfo("disc.flac", 44100, totalSamples))

        val included = SplitPlanBuilder.build(
            cue,
            info,
            SplitOptions(includePregapInPrevious = true, preserveHtoa = true),
        )
        assertTrue(included.warnings.any { it.code == CueWarningCode.WAV_SUBSTITUTED_WITH_FLAC })
        assertEquals(2, included.plans.size)
        // Track 1 ends at Track 2's INDEX 01 (10s), so Track 2's INDEX 00 gap [8s, 10s) is appended to Track 1
        assertEquals(0L, included.plans[0].startSample)
        assertEquals(10L * 44100L, included.plans[0].endSample)
        assertTrue(included.plans[0].hasPregapIncluded)
        assertEquals(10L * 44100L, included.plans[1].startSample)
        assertEquals(totalSamples, included.plans[1].endSample)

        val excluded = SplitPlanBuilder.build(
            cue,
            info,
            SplitOptions(includePregapInPrevious = false, preserveHtoa = true),
        )
        // Track 1 ends at Track 2's INDEX 00 (8s); gap [8s, 10s) excluded
        assertEquals(8L * 44100L, excluded.plans[0].endSample)
        assertFalse(excluded.plans[0].hasPregapIncluded)
        assertEquals(10L * 44100L, excluded.plans[1].startSample)
    }

    @Test
    fun emitsHtoaAsTrack00WhenEnabled() {
        val cue = CueParser.parseText(
            """
            FILE "htoa.flac" WAVE
              TRACK 01 AUDIO
                TITLE "Opening"
                INDEX 00 00:00:00
                INDEX 01 00:05:00
              TRACK 02 AUDIO
                TITLE "Second"
                INDEX 01 00:10:00
            """.trimIndent(),
        ).cueSheet

        val info = mapOf("htoa.flac" to AudioFileInfo("htoa.flac", 44100, 15L * 44100L))
        val withHtoa = SplitPlanBuilder.build(cue, info, SplitOptions(preserveHtoa = true))
        assertEquals(3, withHtoa.plans.size)
        assertTrue(withHtoa.plans[0].isHtoa)
        assertEquals(0, withHtoa.plans[0].trackNumber)
        assertEquals(0L, withHtoa.plans[0].startSample)
        assertEquals(5L * 44100L, withHtoa.plans[0].endSample)
        assertEquals(2, withHtoa.plans[0].totalAudioTracks)
        assertEquals(1, withHtoa.plans[1].trackNumber)

        val withoutHtoa = SplitPlanBuilder.build(cue, info, SplitOptions(preserveHtoa = false))
        assertEquals(2, withoutHtoa.plans.size)
        assertEquals(1, withoutHtoa.plans[0].trackNumber)
        assertEquals(5L * 44100L, withoutHtoa.plans[0].startSample)
    }

    @Test
    fun validatesInvalidNonMonotonicAndOutOfRangeIndices() {
        val cue = CueParser.parseText(
            """
            FILE "album.flac" WAVE
              TRACK 01 AUDIO
                TITLE "No Index"
              TRACK 02 MODE1/2352
                TITLE "Data"
                INDEX 01 00:00:00
              TRACK 03 AUDIO
                TITLE "Valid"
                INDEX 01 00:05:00
              TRACK 04 AUDIO
                TITLE "Backwards"
                INDEX 01 00:04:00
              TRACK 05 AUDIO
                TITLE "Beyond EOF"
                INDEX 01 00:50:00
            """.trimIndent(),
        ).cueSheet

        val info = mapOf("album.flac" to AudioFileInfo("album.flac", 44100, 10L * 44100L))
        val result = SplitPlanBuilder.build(cue, info, SplitOptions(preserveHtoa = false))
        val codes = result.warnings.map { it.code }.toSet()
        assertTrue(codes.contains(CueWarningCode.MISSING_INDEX_01))
        assertTrue(codes.contains(CueWarningCode.NON_MONOTONIC_INDEX))
        assertTrue(codes.contains(CueWarningCode.INDEX_OUT_OF_RANGE))
        assertEquals(1, result.plans.size)
        assertEquals(3, result.plans[0].trackNumber)
    }

    @Test
    fun embeddedCueSheetPreservesExactSampleOffsetsAt192kHz() {
        val embedded = EmbeddedCueSheet(
            mediaCatalogNumber = "1234567890123",
            tracks = listOf(
                EmbeddedCueTrack(
                    number = 1,
                    offsetSamples = 0L,
                    isrc = "USABC2500001",
                    indices = listOf(EmbeddedCueIndex(1, 0L)),
                ),
                EmbeddedCueTrack(
                    number = 2,
                    offsetSamples = 192_123L, // Not aligned to 1/75s CD frame boundary!
                    isrc = "USABC2500002",
                    indices = listOf(EmbeddedCueIndex(1, 0L)),
                ),
                EmbeddedCueTrack(
                    number = 170, // Lead-out
                    offsetSamples = 500_000L,
                ),
            ),
        )

        val sheet = EmbeddedCueSheetConverter.toCueSheet(
            embedded = embedded,
            audioFileName = "hires.flac",
            sampleRate = 192000,
            vorbisComments = mapOf(
                "ALBUM" to "HiRes Album",
                "ARTIST" to "HiRes Artist",
                "TRACK_01_TITLE" to "Part I",
                "TRACK_02_TITLE" to "Part II",
            ),
        )

        val plan = SplitPlanBuilder.build(
            sheet,
            mapOf("hires.flac" to AudioFileInfo("hires.flac", 192000, 500_000L, 2, 24)),
        )
        assertEquals(2, plan.plans.size)
        assertEquals(0L, plan.plans[0].startSample)
        assertEquals(192_123L, plan.plans[0].endSample)
        assertEquals(192_123L, plan.plans[1].startSample)
        assertEquals(500_000L, plan.plans[1].endSample)
        assertEquals("Part I", plan.plans[0].displayTitle)
        assertEquals("Part II", plan.plans[1].displayTitle)
        assertEquals("1234567890123", sheet.catalog)
    }
}
