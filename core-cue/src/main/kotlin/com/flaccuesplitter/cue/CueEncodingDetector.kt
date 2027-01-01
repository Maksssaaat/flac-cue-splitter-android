package com.flaccuesplitter.cue

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object CueEncodingDetector {

    private val UTF8: Charset = Charsets.UTF_8
    private val UTF16LE: Charset = Charsets.UTF_16LE
    private val UTF16BE: Charset = Charsets.UTF_16BE
    private val WINDOWS_1251: Charset = Charset.forName("windows-1251")
    private val SHIFT_JIS: Charset = Charset.forName("Shift_JIS")

    data class DecodedCueText(
        val text: String,
        val encoding: CueEncoding,
        val usedFallback: Boolean = false,
    )

    fun decode(bytes: ByteArray, requested: CueEncoding = CueEncoding.AUTO): DecodedCueText {
        if (bytes.isEmpty()) {
            val enc = if (requested == CueEncoding.AUTO) CueEncoding.UTF_8 else requested
            return DecodedCueText("", enc)
        }

        if (requested != CueEncoding.AUTO) {
            return decodeWith(bytes, requested)
        }

        val detected = detect(bytes)
        return decodeWith(bytes, detected)
    }

    fun detect(bytes: ByteArray): CueEncoding {
        if (bytes.isEmpty()) return CueEncoding.UTF_8

        // 1. Check explicit BOMs
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return CueEncoding.UTF_8
        }
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return CueEncoding.UTF_16_LE
            }
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return CueEncoding.UTF_16_BE
            }
        }

        // 2. Check UTF-16 without BOM using null-byte distribution
        detectUtf16WithoutBom(bytes)?.let { return it }

        // 3. Strict UTF-8 check
        if (isValidUtf8(bytes)) {
            return CueEncoding.UTF_8
        }

        // 4. Distinguish Windows-1251 vs Shift-JIS
        return compareCyrillicAndShiftJis(bytes)
    }

    private fun decodeWith(bytes: ByteArray, encoding: CueEncoding): DecodedCueText {
        val (offset, charset) = when (encoding) {
            CueEncoding.UTF_8, CueEncoding.AUTO -> {
                val hasBom = bytes.size >= 3 &&
                    bytes[0] == 0xEF.toByte() &&
                    bytes[1] == 0xBB.toByte() &&
                    bytes[2] == 0xBF.toByte()
                (if (hasBom) 3 else 0) to UTF8
            }
            CueEncoding.UTF_16_LE -> {
                val hasBom = bytes.size >= 2 &&
                    bytes[0] == 0xFF.toByte() &&
                    bytes[1] == 0xFE.toByte()
                (if (hasBom) 2 else 0) to UTF16LE
            }
            CueEncoding.UTF_16_BE -> {
                val hasBom = bytes.size >= 2 &&
                    bytes[0] == 0xFE.toByte() &&
                    bytes[1] == 0xFF.toByte()
                (if (hasBom) 2 else 0) to UTF16BE
            }
            CueEncoding.WINDOWS_1251 -> 0 to WINDOWS_1251
            CueEncoding.SHIFT_JIS -> 0 to SHIFT_JIS
        }

        val text = String(bytes, offset, bytes.size - offset, charset)
        val effectiveEncoding = if (encoding == CueEncoding.AUTO) CueEncoding.UTF_8 else encoding
        return DecodedCueText(text = text, encoding = effectiveEncoding)
    }

    private fun detectUtf16WithoutBom(bytes: ByteArray): CueEncoding? {
        if (bytes.size < 4 || bytes.size % 2 != 0) return null
        val sampleLen = minOf(bytes.size, 4096)
        var evenNulls = 0
        var oddNulls = 0
        var pairs = 0
        var i = 0
        while (i + 1 < sampleLen) {
            if (bytes[i] == 0.toByte()) evenNulls++
            if (bytes[i + 1] == 0.toByte()) oddNulls++
            pairs++
            i += 2
        }
        if (pairs < 2) return null
        val oddRatio = oddNulls.toDouble() / pairs
        val evenRatio = evenNulls.toDouble() / pairs
        // ASCII-heavy CUE files in UTF-16LE have many 0x00 at odd indices, almost none at even indices
        if (oddRatio >= 0.30 && evenRatio < 0.05) return CueEncoding.UTF_16_LE
        if (evenRatio >= 0.30 && oddRatio < 0.05) return CueEncoding.UTF_16_BE
        return null
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = UTF8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }

    private fun compareCyrillicAndShiftJis(bytes: ByteArray): CueEncoding {
        var sjisScore = 0
        var sjisInvalid = 0
        var sjisKanaPairs = 0
        var sjisHalfWidthKana = 0
        var win1251Score = 0
        var highByteCount = 0

        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b < 0x80) {
                i++
                continue
            }
            highByteCount++

            // Shift-JIS double-byte lead check
            val isSjisLead = (b in 0x81..0x9F) || (b in 0xE0..0xEF)
            if (isSjisLead) {
                if (i + 1 < bytes.size) {
                    val b2 = bytes[i + 1].toInt() and 0xFF
                    val isSjisTrail = (b2 in 0x40..0x7E) || (b2 in 0x80..0xFC)
                    if (isSjisTrail) {
                        // Strong signal for Japanese hiragana (0x82 0x9F..0xF1) or katakana (0x83 0x40..0x96)
                        if ((b == 0x82 && b2 in 0x9F..0xF1) ||
                            (b == 0x83 && b2 in 0x40..0x96) ||
                            (b == 0x81 && b2 in 0x40..0xAC)
                        ) {
                            sjisKanaPairs++
                            sjisScore += 8
                        } else if (b in 0x88..0x9F && b2 in 0x40..0xFC) {
                            // JIS level-1 kanji block — strong Shift-JIS indicator
                            sjisScore += 3
                        } else if (b in 0xE0..0xEA && b2 in 0x40..0xFC) {
                            // Could be JIS level-2 kanji OR two Russian lowercase cp1251 letters!
                            sjisScore += 1
                        }
                        i += 2
                        continue
                    } else {
                        // Lead byte followed by space/quote/newline/etc. — NOT Shift-JIS!
                        sjisInvalid += 5
                        i++
                        continue
                    }
                } else {
                    sjisInvalid += 5
                    i++
                    continue
                }
            } else if (b in 0xA1..0xDF) {
                // Half-width katakana in Shift-JIS; uppercase Cyrillic in Windows-1251
                // Single isolated 0xA1..0xDF followed by lowercase cp1251 (0xE0..0xFF) is classic Russian capitalized word
                val next = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
                if (b in 0xC0..0xDF && next in 0xE0..0xFF) {
                    win1251Score += 4
                } else if (b in 0xA1..0xDF && (next in 0xA1..0xDF)) {
                    sjisHalfWidthKana++
                }
                i++
                continue
            } else {
                // 0x80, 0xA0, 0xF0..0xFF are invalid single/lead bytes in standard Shift-JIS
                if (b in 0xF0..0xFF) {
                    sjisInvalid += 3
                } else {
                    sjisInvalid += 1
                }
                i++
            }
        }

        // Count Windows-1251 Cyrillic quality independently over all bytes
        val cp1251CyrillicLetters = bytes.count { byte ->
            val u = byte.toInt() and 0xFF
            u in 0xC0..0xFF || u == 0xA8 || u == 0xB8
        }
        val cp1251CommonLower = bytes.count { byte ->
            val u = byte.toInt() and 0xFF
            // о, е, а, и, н, т, с, р, в, л, к, м in cp1251
            u == 0xEE || u == 0xE5 || u == 0xE0 || u == 0xE8 || u == 0xED ||
                u == 0xF2 || u == 0xF1 || u == 0xF0 || u == 0xE2 || u == 0xEB ||
                u == 0xEA || u == 0xEC || u == 0xFF || u == 0xF3 || u == 0xE9
        }
        // Bytes 0xF0..0xFF are extremely common in Russian (р,с,т,у,ф,х,ц,ч,ш,щ,ъ,ы,ь,э,ю,я)
        val cp1251HighF = bytes.count { (it.toInt() and 0xFF) in 0xF0..0xFF }
        val win1251WordStarts = countCapitalizedCyrillicRuns(bytes)

        win1251Score += cp1251CommonLower * 2 + cp1251HighF * 3 + win1251WordStarts * 5
        if (cp1251CyrillicLetters > 0 && sjisInvalid > 0) {
            win1251Score += sjisInvalid * 4
        }

        // If Shift-JIS has real kana pairs and almost no invalid bytes, prefer Shift-JIS
        val totalSjisScore = sjisScore + sjisHalfWidthKana * 2 - sjisInvalid * 6
        if (sjisKanaPairs > 0 && sjisInvalid == 0 && totalSjisScore >= win1251Score / 2) {
            return CueEncoding.SHIFT_JIS
        }
        if (sjisInvalid == 0 && highByteCount > 0 && totalSjisScore > win1251Score && sjisKanaPairs > 0) {
            return CueEncoding.SHIFT_JIS
        }
        if (win1251Score > totalSjisScore) {
            return CueEncoding.WINDOWS_1251
        }
        return if (sjisInvalid == 0 && totalSjisScore > 0) {
            CueEncoding.SHIFT_JIS
        } else {
            CueEncoding.WINDOWS_1251
        }
    }

    private fun countCapitalizedCyrillicRuns(bytes: ByteArray): Int {
        var count = 0
        for (i in 0 until bytes.size - 2) {
            val prev = if (i == 0) 0x20 else bytes[i - 1].toInt() and 0xFF
            val cur = bytes[i].toInt() and 0xFF
            val next = bytes[i + 1].toInt() and 0xFF
            val next2 = bytes[i + 2].toInt() and 0xFF
            val isBoundary = prev == 0x20 || prev == 0x22 || prev == 0x2D || prev == 0x28
            if (isBoundary && cur in 0xC0..0xDF && next in 0xE0..0xFF && next2 in 0xE0..0xFF) {
                count++
            }
        }
        return count
    }
}
