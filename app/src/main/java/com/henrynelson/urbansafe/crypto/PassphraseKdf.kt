package com.henrynelson.urbansafe.crypto

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Derives a 256-bit key from the recovery passphrase with PBKDF2-HMAC-SHA256 (R-07).
 *
 * Tink has no PBKDF2, so this uses the platform SecretKeyFactory (SRS 3.2, constraint 6).
 * The passphrase is never stored; callers pass a CharArray and clear it afterwards.
 */
class PassphraseKdf(val iterations: Int = DEFAULT_ITERATIONS, private val random: SecureRandom = SecureRandom()) {
    fun newSalt(): ByteArray = ByteArray(SALT_LENGTH).also(random::nextBytes)

    fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int = this.iterations): ByteArray {
        require(salt.size == SALT_LENGTH) { "Salt must be $SALT_LENGTH bytes" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS || iterations == this.iterations) {
            "Unsupported iteration count $iterations"
        }
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_LENGTH_BITS)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val ALGORITHM = "PBKDF2WithHmacSHA256"
        const val DEFAULT_ITERATIONS = 600_000
        const val SALT_LENGTH = 16
        const val KEY_LENGTH_BITS = 256
        const val MIN_PASSPHRASE_LENGTH = 12 // R-08

        /** Files claiming fewer iterations are refused (downgrade); more than this is a DoS. */
        const val MIN_ITERATIONS = DEFAULT_ITERATIONS
        const val MAX_ITERATIONS = 10_000_000
    }
}
