package com.example.core

import java.security.MessageDigest

/**
 * Deterministic checksum and lightweight barcode/QR matrix generators for receipts and labels.
 */
object BarcodeAndChecksum {
    fun sha256Hex(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(content.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Generates a clean visual 1D barcode bar pattern (array of bar widths / on-off bits)
     * from any SKU or barcode string with start/stop guards.
     */
    fun generateBarcodeBits(code: String): BooleanArray {
        val normalized = code.ifBlank { "000000" }
        val bits = mutableListOf<Boolean>()
        // Quiet + Start guard
        bits.addAll(listOf(true, false, true, false, true, true, false))
        for (ch in normalized) {
            val v = ch.code and 0x7F
            for (bit in 6 downTo 0) {
                bits.add(((v shr bit) and 1) == 1)
            }
            // Separator bar
            bits.add(false)
            bits.add(true)
        }
        // Check digit
        val check = normalized.sumOf { it.code } and 0x1F
        for (bit in 4 downTo 0) {
            bits.add(((check shr bit) and 1) == 1)
        }
        // Stop guard
        bits.addAll(listOf(false, true, true, false, true, false, true))
        return bits.toBooleanArray()
    }

    /**
     * Generates a 21x21 QR-style matrix with real finder patterns and SHA-256 payload modules
     * for visual thermal receipt invoice verification codes.
     */
    fun generateQrMatrix(payload: String, size: Int = 21): Array<BooleanArray> {
        val matrix = Array(size) { BooleanArray(size) }

        fun drawFinder(top: Int, left: Int) {
            for (r in 0..6) {
                for (c in 0..6) {
                    val isBorder = r == 0 || r == 6 || c == 0 || c == 6
                    val isCenter = r in 2..4 && c in 2..4
                    matrix[top + r][left + c] = isBorder || isCenter
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        // Timing patterns
        for (i in 8 until size - 8) {
            matrix[6][i] = i % 2 == 0
            matrix[i][6] = i % 2 == 0
        }

        val hash = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        var bitIdx = 0
        for (r in 0 until size) {
            for (c in 0 until size) {
                val inTopLeft = r < 8 && c < 8
                val inTopRight = r < 8 && c >= size - 8
                val inBottomLeft = r >= size - 8 && c < 8
                val inTiming = r == 6 || c == 6
                if (!inTopLeft && !inTopRight && !inBottomLeft && !inTiming) {
                    val byteVal = hash[(bitIdx / 8) % hash.size].toInt() and 0xFF
                    matrix[r][c] = ((byteVal shr (bitIdx % 8)) and 1) == 1
                    bitIdx++
                }
            }
        }
        return matrix
    }
}
