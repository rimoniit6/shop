package com.example.core

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Salted SHA-256 PIN hashing with constant-time comparison and failed-attempt lockout.
 * PIN hashes and salts are local-only and never uploaded to Drive.
 */
object PinSecurity {
    const val MAX_ATTEMPTS = 5
    const val LOCKOUT_MS = 30_000L

    fun generateSaltHex(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hashPin(pin: String, saltHex: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = "$saltHex:$pin".toByteArray(Charsets.UTF_8)
        val hashed = digest.digest(input)
        return hashed.joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(pin: String, saltHex: String, expectedHashHex: String): Boolean {
        if (saltHex.isBlank() || expectedHashHex.isBlank()) return false
        val actual = hashPin(pin, saltHex).toByteArray(Charsets.UTF_8)
        val expected = expectedHashHex.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(actual, expected)
    }

    fun isLockedOut(failedAttempts: Int, lockedUntilMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return failedAttempts >= MAX_ATTEMPTS && nowMs < lockedUntilMs
    }

    fun nextLockoutUntil(failedAttempts: Int, nowMs: Long = System.currentTimeMillis()): Long {
        return if (failedAttempts >= MAX_ATTEMPTS) nowMs + LOCKOUT_MS else 0L
    }
}
