package com.flaccuesplitter.flac

import com.flaccuesplitter.cue.AudioFileInfo
import com.flaccuesplitter.cue.CueParser
import com.flaccuesplitter.cue.MetadataBuilder
import com.flaccuesplitter.cue.SplitOptions
import com.flaccuesplitter.cue.SplitPlanBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class FlacEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testPngBytes(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x02, 0x00, 0x00, 0x00, 0x90.toByte(), 0x77, 0x53, 0xDE.toByte(),
        0x00, 0x00, 0x00, 0x0C, 0x49, 0x44, 0x41, 0x54,
        0x08, 0xD7.toByte(), 0x63, 0xF8.toByte(), 0xCF.toByte(), 0xC0.toByte(),
        0x00, 0x00, 0x03, 0x01, 0x01, 0x00, 0x18, 0xDD.toByte(), 0x8D.toByte(), 0xB0.toByte(),
        0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
        0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
    )

    private fun assertBitExactSplit(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        totalSeconds: Int,
        compressionLevel: Int = 5,
    ) {
        val dir = tempFolder.newFolder("split_${bitsPerSample}_${sampleRate}_L${compressionLevel}")
        val sourceFlac = File(dir, "album.flac")
        val totalSamples = sampleRate.toLong() * totalSeconds.toLong()
        val pic = FlacEngine.buildPictureFromBytes(testPngBytes(), "cover.png", "Front Cover")!!

        val genErr = NativeFlacBridge.nativeGenerateTestFlac(
            outputPath = sourceFlac.absolutePath,
            sampleRate = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample,
            totalSamples = totalSamples,
            compressionLevel = 5,
            commentKeys = arrayOf("ALBUM", "REPLAYGAIN_ALBUM_GAIN"),
            commentValues = arrayOf("Source Album", "-5.25 dB"),
            picture = pic,
            cueTrackOffsets = null,
        )
        assertNull("Failed to generate test FLAC: $genErr", genErr)
        val originalSourceBytes = sourceFlac.readBytes()

        val cue = CueParser.parseText(
            """
            REM GENRE "Electronic"
            REM DATE 2025
            CATALOG 0123456789012
            PERFORMER "Test Artist"
            TITLE "Bit-Exact Test"
            FILE "album.wav" WAVE
              TRACK 01 AUDIO
                TITLE "Opening"
                ISRC USTEST250001
                INDEX 00 00:00:00
                INDEX 01 00:01:00
              TRACK 02 AUDIO
                TITLE "Middle"
                ISRC USTEST250002
                INDEX 00 00:02:37
                INDEX 01 00:03:15
              TRACK 03 AUDIO
                TITLE "Finale"
                ISRC USTEST250003
                INDEX 01 00:05:00
            """.trimIndent(),
        ).cueSheet

        val meta = FlacEngine.inspectPath(sourceFlac.absolutePath)
        assertTrue(meta.ok)
        assertEquals(sampleRate, meta.sampleRate)
        assertEquals(channels, meta.channels)
        assertEquals(bitsPerSample, meta.bitsPerSample)
        assertEquals(totalSamples, meta.totalSamples)
        assertNotNull(meta.embeddedPicture)

        val planResult = SplitPlanBuilder.build(
            cueSheet = cue,
            audioFiles = mapOf("album.flac" to meta.toAudioFileInfo("album.flac")),
            options = SplitOptions(includePregapInPrevious = true, preserveHtoa = true),
        )
        // Track 00 (HTOA) + Tracks 01, 02, 03
        assertEquals(4, planResult.plans.size)
        assertTrue(planResult.plans[0].isHtoa)

        val outDir = File(dir, "out")
        val pairs = planResult.plans.map { plan ->
            val file = File(outDir, "%02d - %s.flac".format(plan.trackNumber, plan.displayTitle))
            plan to file
        }

        val outcomes = FlacEngine.splitToFilesAtomically(
            inputPath = sourceFlac.absolutePath,
            tracks = pairs,
            compressionLevel = compressionLevel,
            sourceComments = meta.vorbisComments,
            picture = meta.embeddedPicture,
        )

        assertEquals(4, outcomes.size)
        for ((idx, outcome) in outcomes.withIndex()) {
            assertTrue("Track $idx failed: ${outcome.errorMessage}", outcome.ok)
            assertEquals(pairs[idx].first.sampleCount, outcome.samplesWritten)
            assertTrue(pairs[idx].second.exists())
            assertTrue(outcome.bytesWritten > 0L)
        }

        // No stray .tmp files left behind
        assertTrue(outDir.listFiles()?.none { it.name.endsWith(".tmp") } == true)

        // Original source file untouched
        assertArrayEquals(originalSourceBytes, sourceFlac.readBytes())

        // Verify concatenated PCM matches original sample-for-sample, bit-for-bit!
        val trackPaths = pairs.map { it.second.absolutePath }.toTypedArray()
        val diff = NativeFlacBridge.nativeVerifyConcatenatedPcmEqual(sourceFlac.absolutePath, trackPaths)
        assertNull("PCM mismatch for $bitsPerSample/$sampleRate: $diff", diff)

        // Verify metadata and cover art round-trip on Track 02
        val t2Meta = FlacEngine.inspectPath(pairs[2].second.absolutePath)
        assertTrue(t2Meta.ok)
        assertEquals(sampleRate, t2Meta.sampleRate)
        assertEquals(bitsPerSample, t2Meta.bitsPerSample)
        assertEquals("Middle", t2Meta.vorbisComments["TITLE"])
        assertEquals("Test Artist", t2Meta.vorbisComments["ARTIST"])
        assertEquals("Bit-Exact Test", t2Meta.vorbisComments["ALBUM"])
        assertEquals("02", t2Meta.vorbisComments["TRACKNUMBER"])
        assertEquals("03", t2Meta.vorbisComments["TRACKTOTAL"])
        assertEquals("USTEST250002", t2Meta.vorbisComments["ISRC"])
        assertEquals("0123456789012", t2Meta.vorbisComments["CATALOG"])
        assertEquals("Electronic", t2Meta.vorbisComments["GENRE"])
        assertEquals("2025", t2Meta.vorbisComments["DATE"])
        assertEquals("-5.25 dB", t2Meta.vorbisComments["REPLAYGAIN_ALBUM_GAIN"])
        assertEquals(MetadataBuilder.ENCODER_TAG, t2Meta.vorbisComments["ENCODED-BY"])
        assertNotNull(t2Meta.embeddedPicture)
        assertEquals("image/png", t2Meta.embeddedPicture!!.mimeType)
        assertArrayEquals(testPngBytes(), t2Meta.embeddedPicture!!.data)
    }

    @Test
    fun bitExactSplit16Bit44_1kHz() {
        assertBitExactSplit(sampleRate = 44100, channels = 2, bitsPerSample = 16, totalSeconds = 7, compressionLevel = 5)
    }

    @Test
    fun bitExactSplit24Bit96kHz() {
        assertBitExactSplit(sampleRate = 96000, channels = 2, bitsPerSample = 24, totalSeconds = 7, compressionLevel = 5)
    }

    @Test
    fun bitExactSplit24Bit192kHz() {
        assertBitExactSplit(sampleRate = 192000, channels = 2, bitsPerSample = 24, totalSeconds = 6, compressionLevel = 5)
    }

    @Test
    fun compressionLevels0And8AreBothBitExact() {
        val dir = tempFolder.newFolder("levels")
        val src = File(dir, "src.flac")
        val sr = 44100
        val total = sr * 3L
        assertNull(
            NativeFlacBridge.nativeGenerateTestFlac(src.absolutePath, sr, 2, 16, total, 5, emptyArray(), emptyArray(), null, null),
        )

        val cue = CueParser.parseText(
            """
            FILE "src.flac" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
            """.trimIndent(),
        ).cueSheet
        val plan = SplitPlanBuilder.build(cue, mapOf("src.flac" to AudioFileInfo("src.flac", sr, total))).plans

        val out0 = File(dir, "l0.flac")
        val out8 = File(dir, "l8.flac")
        assertTrue(FlacEngine.splitToFilesAtomically(src.absolutePath, listOf(plan[0] to out0), compressionLevel = 0)[0].ok)
        assertTrue(FlacEngine.splitToFilesAtomically(src.absolutePath, listOf(plan[0] to out8), compressionLevel = 8)[0].ok)

        assertNull(NativeFlacBridge.nativeVerifyConcatenatedPcmEqual(src.absolutePath, arrayOf(out0.absolutePath)))
        assertNull(NativeFlacBridge.nativeVerifyConcatenatedPcmEqual(src.absolutePath, arrayOf(out8.absolutePath)))
        assertTrue("Level 8 (${out8.length()}) should be <= level 0 (${out0.length()})", out8.length() <= out0.length())
    }

    @Test
    fun embeddedCueSheetInspectsAndSplitsSampleExactly() {
        val dir = tempFolder.newFolder("embedded_cue")
        val src = File(dir, "embedded.flac")
        val sr = 44100
        val total = sr * 4L
        val offsets = longArrayOf(0L, sr * 1L + 588L, sr * 2L + 1764L)
        assertNull(
            NativeFlacBridge.nativeGenerateTestFlac(
                outputPath = src.absolutePath,
                sampleRate = sr,
                channels = 2,
                bitsPerSample = 16,
                totalSamples = total,
                compressionLevel = 5,
                commentKeys = arrayOf("ALBUM", "ARTIST", "TRACK_01_TITLE", "TRACK_02_TITLE", "TRACK_03_TITLE"),
                commentValues = arrayOf("Embedded Album", "Embedded Artist", "First", "Second", "Third"),
                picture = null,
                cueTrackOffsets = offsets,
            ),
        )

        val meta = FlacEngine.inspectPath(src.absolutePath)
        assertTrue(meta.ok)
        assertNotNull(meta.embeddedCueSheet)
        val cueModel = meta.toEmbeddedCueModel("embedded.flac")!!
        val plans = SplitPlanBuilder.build(cueModel, mapOf("embedded.flac" to meta.toAudioFileInfo("embedded.flac"))).plans
        assertEquals(3, plans.size)
        assertEquals("First", plans[0].displayTitle)
        assertEquals("Second", plans[1].displayTitle)
        assertEquals(offsets[1], plans[1].startSample)

        val outFiles = plans.mapIndexed { i, p -> p to File(dir, "t$i.flac") }
        val outcomes = FlacEngine.splitToFilesAtomically(src.absolutePath, outFiles)
        assertTrue(outcomes.all { it.ok })
        assertNull(
            NativeFlacBridge.nativeVerifyConcatenatedPcmEqual(
                src.absolutePath,
                outFiles.map { it.second.absolutePath }.toTypedArray(),
            ),
        )
    }

    @Test
    fun handlesCorruptedAndTruncatedFlacAndCleansTempFiles() {
        val dir = tempFolder.newFolder("corrupt")

        // 1. Garbage bytes
        val garbage = File(dir, "garbage.flac")
        garbage.writeBytes(ByteArray(4096) { (it * 31).toByte() })
        val garbageMeta = FlacEngine.inspectPath(garbage.absolutePath)
        assertFalse(garbageMeta.ok)
        assertEquals(FlacErrorCode.CORRUPT_FLAC, garbageMeta.errorCode)

        // 2. Truncated valid FLAC
        val good = File(dir, "good.flac")
        val sr = 44100
        val total = sr * 4L
        assertNull(NativeFlacBridge.nativeGenerateTestFlac(good.absolutePath, sr, 2, 16, total, 5, emptyArray(), emptyArray(), null, null))
        val goodBytes = good.readBytes()
        val truncated = File(dir, "truncated.flac")
        truncated.writeBytes(goodBytes.copyOf(goodBytes.size / 3))

        val cue = CueParser.parseText(
            """
            FILE "truncated.flac" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
            """.trimIndent(),
        ).cueSheet
        val truncMeta = FlacEngine.inspectPath(truncated.absolutePath)
        assertTrue(truncMeta.ok) // Header is intact
        val truncPlan = SplitPlanBuilder.build(cue, mapOf("truncated.flac" to truncMeta.toAudioFileInfo("truncated.flac"))).plans
        val outDir = File(dir, "out")
        val outFile = File(outDir, "01 - Track 01.flac")
        val outcomes = FlacEngine.splitToFilesAtomically(truncated.absolutePath, listOf(truncPlan[0] to outFile))
        assertFalse(outcomes[0].ok)
        assertEquals(FlacErrorCode.CORRUPT_FLAC, outcomes[0].error)
        assertFalse(outFile.exists())
        assertTrue(outDir.listFiles()?.isEmpty() == true)
    }

    @Test
    fun cancellationStopsEarlyAndDeletesTempFiles() {
        val dir = tempFolder.newFolder("cancel")
        val src = File(dir, "long.flac")
        val sr = 44100
        val total = sr * 6L
        assertNull(NativeFlacBridge.nativeGenerateTestFlac(src.absolutePath, sr, 2, 16, total, 5, emptyArray(), emptyArray(), null, null))

        val cue = CueParser.parseText(
            """
            FILE "long.flac" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                INDEX 01 00:03:00
            """.trimIndent(),
        ).cueSheet
        val plans = SplitPlanBuilder.build(cue, mapOf("long.flac" to AudioFileInfo("long.flac", sr, total))).plans
        val outDir = File(dir, "out")
        val calls = AtomicInteger(0)
        val outcomes = FlacEngine.splitToFilesAtomically(
            inputPath = src.absolutePath,
            tracks = plans.mapIndexed { i, p -> p to File(outDir, "t$i.flac") },
            onProgress = { _, _, _ -> calls.incrementAndGet() < 2 },
        )
        assertTrue(outcomes.any { it.error == FlacErrorCode.CANCELLED })
        assertTrue(outDir.listFiles()?.none { it.name.endsWith(".tmp") } == true)
    }
}
