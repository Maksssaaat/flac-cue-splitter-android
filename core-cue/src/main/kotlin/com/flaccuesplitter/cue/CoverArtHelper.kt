package com.flaccuesplitter.cue

data class CoverArtInfo(
    val mimeType: String,
    val width: Int,
    val height: Int,
    val depth: Int,
    val colors: Int = 0,
    val pictureType: Int = 3, // Front cover
    val description: String = "",
)

object CoverArtHelper {

    private val COVER_PRIORITY_NAMES = listOf(
        "cover.jpg",
        "folder.jpg",
        "cover.jpeg",
        "folder.jpeg",
        "cover.png",
        "folder.png",
    )

    fun findBestCoverFileName(availableFiles: Collection<String>): String? {
        val byLower = availableFiles.associateBy { it.lowercase() }
        for (candidate in COVER_PRIORITY_NAMES) {
            byLower[candidate]?.let { return it }
        }
        return null
    }

    fun inspectImageBytes(bytes: ByteArray, fileName: String? = null): CoverArtInfo? {
        if (bytes.size < 10) return null

        // Check PNG signature
        if (isPng(bytes)) {
            val (w, h, depth) = parsePngDimensions(bytes) ?: Triple(0, 0, 0)
            return CoverArtInfo(
                mimeType = "image/png",
                width = w,
                height = h,
                depth = depth,
                pictureType = 3,
            )
        }

        // Check JPEG signature
        if (isJpeg(bytes)) {
            val (w, h, depth) = parseJpegDimensions(bytes) ?: Triple(0, 0, 24)
            return CoverArtInfo(
                mimeType = "image/jpeg",
                width = w,
                height = h,
                depth = depth,
                pictureType = 3,
            )
        }

        // Fallback MIME based on filename
        val lower = fileName?.lowercase().orEmpty()
        val mime = when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            else -> return null
        }
        return CoverArtInfo(mimeType = mime, width = 0, height = 0, depth = 0, pictureType = 3)
    }

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 24 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()

    private fun parsePngDimensions(bytes: ByteArray): Triple<Int, Int, Int>? {
        if (bytes.size < 26) return null
        val width = readIntBE(bytes, 16)
        val height = readIntBE(bytes, 20)
        val bitDepth = bytes[24].toInt() and 0xFF
        val colorType = bytes[25].toInt() and 0xFF
        val channels = when (colorType) {
            0 -> 1 // grayscale
            2 -> 3 // RGB
            3 -> 1 // indexed
            4 -> 2 // gray + alpha
            6 -> 4 // RGBA
            else -> 3
        }
        return Triple(width, height, bitDepth * channels)
    }

    private fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte()

    private fun parseJpegDimensions(bytes: ByteArray): Triple<Int, Int, Int>? {
        var i = 2
        while (i + 3 < bytes.size) {
            if ((bytes[i].toInt() and 0xFF) != 0xFF) {
                i++
                continue
            }
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) {
                i++
            }
            if (i >= bytes.size) break
            val marker = bytes[i].toInt() and 0xFF
            i++
            if (marker == 0xD9 || marker == 0xDA) break // EOI or SOS
            if (marker == 0x01 || marker in 0xD0..0xD7) continue // standalone markers
            if (i + 1 >= bytes.size) break
            val segmentLength = readUShortBE(bytes, i)
            if (segmentLength < 2 || i + segmentLength > bytes.size) break

            val isSof = marker in 0xC0..0xCF &&
                marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isSof && segmentLength >= 8 && i + 7 < bytes.size) {
                val precision = bytes[i + 2].toInt() and 0xFF
                val height = readUShortBE(bytes, i + 3)
                val width = readUShortBE(bytes, i + 5)
                val components = bytes[i + 7].toInt() and 0xFF
                return Triple(width, height, precision * components)
            }
            i += segmentLength
        }
        return null
    }

    private fun readIntBE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readUShortBE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or
            (bytes[offset + 1].toInt() and 0xFF)
}
