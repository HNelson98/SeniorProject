package com.henrynelson.urbansafe.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Owns the Android Keystore key that wraps DEK copy 1 (R-06).
 *
 * The key never leaves the Keystore. It requires user authentication for every use
 * (timeout 0), so the DEK can only be wrapped or unwrapped inside a successful
 * BiometricPrompt. Enrolling a new biometric permanently invalidates it (R-31).
 *
 * StrongBox is tried first and falls back to the TEE. On the emulator both are absent,
 * and Keystore runs in software with the same API and the same authentication rules.
 */
class KeystoreManager(
    private val hasStrongBox: Boolean,
    private val alias: String = "urbansafe_dek_wrap_v1",
) {
    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    fun hasKey(): Boolean = keyStore.containsAlias(alias)

    fun deleteKey() {
        if (hasKey()) keyStore.deleteEntry(alias)
    }

    /** Replaces any existing key with a new authentication-bound key. */
    fun createKey() {
        deleteKey()
        if (hasStrongBox) {
            try {
                generate(strongBox = true)
                return
            } catch (e: ProviderException) {
                // StrongBoxUnavailableException or an unsupported parameter: use the TEE.
                deleteKey()
            }
        }
        generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean) {
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .setUnlockedDeviceRequired(true)
            .setIsStrongBoxBacked(strongBox)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+: strong biometric or device credential, authenticated per use.
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
        }
        // Android 9-10: the default (validity -1) means a strong biometric for every use;
        // the recovery passphrase is the fallback there (SRS 3.2, constraint 4).
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply {
            init(builder.build())
            generateKey()
        }
    }

    /** Cipher for wrapping; usable only after BiometricPrompt succeeds with it. */
    fun encryptCipher(): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, requireKey()) }

    /**
     * Cipher for unwrapping.
     * @throws android.security.keystore.KeyPermanentlyInvalidatedException after a new enrollment.
     * @throws KeyMissingException if the key does not exist.
     */
    fun decryptCipher(iv: ByteArray): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, requireKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        }

    fun securityLevel(): KeySecurityLevel {
        if (!hasKey()) return KeySecurityLevel.NONE
        val key = requireKey()
        val info = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeySecurityLevel.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeySecurityLevel.TEE
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeySecurityLevel.SOFTWARE
                else -> KeySecurityLevel.UNKNOWN
            }
        } else {
            @Suppress("DEPRECATION")
            if (info.isInsideSecureHardware) KeySecurityLevel.TEE else KeySecurityLevel.SOFTWARE
        }
    }

    private fun requireKey(): SecretKey =
        keyStore.getKey(alias, null) as? SecretKey ?: throw KeyMissingException()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

enum class KeySecurityLevel(val label: String) {
    STRONGBOX("StrongBox secure element (hardware)"),
    TEE("Trusted Execution Environment (hardware)"),
    SOFTWARE("Software Keystore (emulator or older device)"),
    UNKNOWN("Unknown"),
    NONE("No key"),
}

class KeyMissingException : java.security.GeneralSecurityException("Keystore key missing")
