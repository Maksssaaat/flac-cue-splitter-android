package com.flaccuesplitter.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MetadataBuilderAndCoverTest {

    @Test
    fun buildsAllStandardVorbisCommentsWithPriority() {
        val sheet = CueSheet(
            catalog = "0001234567890",
            title = "Cue Album",
            performer = "Cue AlbumArtist",
            songwriter = "Main Composer",
            rem = mapOf(
                "DATE" to "2024",
                "GENRE" to "Jazz",
                "DISCID" to "AB123456",
                "DISCNUMBER" to "1",
                "DISCTOTAL" to "2",
                "COMMENT" to "Hi-Res rip",
            ),
        )
        val track = CueTrack(
            number = 2,
            title = "Blue Note",
            performer = "Guest Trio",
            isrc = "JPTEST240002",
        )
        val plan = TrackSplitPlan(
            trackNumber = 2,
            isHtoa = false,
            sourceFileName = "album.flac",
            startSample = 0L,
            endSample = 44100L,
            sampleRate = 44100,
            totalSamples = 88200L,
            channels = 2,
            bitsPerSample = 24,
            track = track,
            album = sheet,
            hasPregapIncluded = false,
            totalAudioTracks = 9,
        )

        val comments = MetadataBuilder.buildVorbisComments(
            plan = plan,
            sourceComments = mapOf(
                "ALBUM" to "Old Source Album",
                "REPLAYGAIN_ALBUM_GAIN" to "-6.50 dB",
                "LABEL" to "Blue Label",
            ),
        ).toMap()

        assertEquals("Blue Note", comments["TITLE"])
        assertEquals("Guest Trio", comments["ARTIST"])
        assertEquals("Cue Album", comments["ALBUM"])
        assertEquals("Cue AlbumArtist", comments["ALBUMARTIST"])
        assertEquals("02", comments["TRACKNUMBER"])
        assertEquals("09", comments["TRACKTOTAL"])
        assertEquals("1", comments["DISCNUMBER"])
        assertEquals("2", comments["DISCTOTAL"])
        assertEquals("2024", comments["DATE"])
        assertEquals("Jazz", comments["GENRE"])
        assertEquals("Main Composer", comments["COMPOSER"])
        assertEquals("JPTEST240002", comments["ISRC"])
        assertEquals("0001234567890", comments["CATALOG"])
        assertEquals("AB123456", comments["DISCID"])
        assertEquals("Hi-Res rip", comments["COMMENT"])
        assertEquals("-6.50 dB", comments["REPLAYGAIN_ALBUM_GAIN"])
        assertEquals("Blue Label", comments["LABEL"])
        assertEquals(MetadataBuilder.ENCODER_TAG, comments["ENCODED-BY"])
    }

    @Test
    fun findsCoverArtByPriorityAndParsesPngAndJpegHeaders() {
        assertEquals(
            "Cover.JPG",
            CoverArtHelper.findBestCoverFileName(listOf("folder.png", "Folder.jpg", "Cover.JPG")),
        )
        assertEquals(
            "Folder.JPG",
            CoverArtHelper.findBestCoverFileName(listOf("back.jpg", "Folder.JPG")),
        )

        // Minimal valid PNG header with 600x400, 8-bit RGB (depth 24)
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x02, 0x58, // width = 600
            0x00, 0x00, 0x01, 0x90.toByte(), // height = 400
            0x08, 0x02, 0x00, 0x00, 0x00,
        )
        val pngInfo = CoverArtHelper.inspectImageBytes(png)
        assertNotNull(pngInfo)
        assertEquals("image/png", pngInfo!!.mimeType)
        assertEquals(600, pngInfo.width)
        assertEquals(400, pngInfo.height)
        assertEquals(24, pngInfo.depth)

        // Minimal JPEG with SOF0 marker: 800x800, 8-bit 3 components (depth 24)
        val jpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(),
            0x00, 0x11, // length = 17
            0x08, // precision = 8
            0x03, 0x20, // height = 800
            0x03, 0x20, // width = 800
            0x03, // components = 3
            0x01, 0x11, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
            0xFF.toByte(), 0xD9.toByte(),
        )
        val jpegInfo = CoverArtHelper.inspectImageBytes(jpeg)
        assertNotNull(jpegInfo)
        assertEquals("image/jpeg", jpegInfo!!.mimeType)
        assertEquals(800, jpegInfo.width)
        assertEquals(800, jpegInfo.height)
        assertEquals(24, jpegInfo.depth)
    }
}
