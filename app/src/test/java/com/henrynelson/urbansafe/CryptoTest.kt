package com.henrynelson.urbansafe

import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.crypto.IntegrityException
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.crypto.RecoveryKeyFile
import com.henrynelson.urbansafe.crypto.TinkKeys
import com.henrynelson.urbansafe.crypto.WrongPassphraseException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CryptoTest {
    private val fastKdf = PassphraseKdf(iterations = 1_000)
    private val passphrase = "correct horse battery".toCharArray()

    @Test
    fun `R-07 default KDF parameters meet the SRS`() {
        val kdf = PassphraseKdf()
        assertTrue(kdf.iterations >= 600_000)
        assertEquals(16, kdf.newSalt().size)
        assertFalse(kdf.newSalt().contentEquals(kdf.newSalt()))
    }

    @Test
    fun `KDF is deterministic for the same salt and differs for another`() {
        val salt = fastKdf.newSalt()
        val a = fastKdf.deriveKey(passphrase.copyOf(), salt)
        val b = fastKdf.deriveKey(passphrase.copyOf(), salt)
        assertArrayEquals(a, b)
        assertEquals(32, a.size)
        assertFalse(a.contentEquals(fastKdf.deriveKey(passphrase.copyOf(), fastKdf.newSalt())))
    }

    @Test
    fun `KDF refuses downgraded iteration counts`() {
        val kdf = PassphraseKdf()
        assertThrows(IllegalArgumentException::class.java) {
            kdf.deriveKey(passphrase.copyOf(), kdf.newSalt(), 10_000)
        }
    }

    @Test
    fun `R-05 DEK keysets are random`() {
        assertFalse(TinkKeys.newDekKeyset().contentEquals(TinkKeys.newDekKeyset()))
    }

    @Test
    fun `R-12 streaming encryption round trips and hides plaintext`() {
        val crypto = CryptoService(TinkKeys.parseDekKeyset(TinkKeys.newDekKeyset()))
        val plain = "%PDF-1.7 Member ID 12345".toByteArray() + Random.nextBytes(3 * 1024 * 1024)
        val ad = CryptoService.associatedDataForDocument("a".repeat(32))
        val ct = crypto.encryptBytes(plain, ad)
        assertFalse(String(ct, Charsets.ISO_8859_1).contains("Member ID"))
        assertFalse(String(ct, Charsets.ISO_8859_1).startsWith("%PDF"))
        assertArrayEquals(plain, crypto.decryptBytes(ct, ad))
    }

    @Test
    fun `R-19 one flipped byte is rejected`() {
        val crypto = CryptoService(TinkKeys.parseDekKeyset(TinkKeys.newDekKeyset()))
        val ad = CryptoService.AD_INDEX
        val ct = crypto.encryptBytes(Random.nextBytes(200_000), ad)
        for (position in listOf(0, 40, ct.size / 2, ct.size - 1)) {
            val tampered = ct.copyOf().also { it[position] = (it[position].toInt() xor 1).toByte() }
            assertThrows(IntegrityException::class.java) { crypto.decryptBytes(tampered, ad) }
        }
    }

    @Test
    fun `ciphertext is bound to its associated data`() {
        val crypto = CryptoService(TinkKeys.parseDekKeyset(TinkKeys.newDekKeyset()))
        val ct = crypto.encryptBytes("x".toByteArray(), CryptoService.associatedDataForDocument("a".repeat(32)))
        assertThrows(IntegrityException::class.java) {
            crypto.decryptBytes(ct, CryptoService.associatedDataForDocument("b".repeat(32)))
        }
    }

    @Test
    fun `another DEK cannot decrypt`() {
        val a = CryptoService(TinkKeys.parseDekKeyset(TinkKeys.newDekKeyset()))
        val b = CryptoService(TinkKeys.parseDekKeyset(TinkKeys.newDekKeyset()))
        val ct = a.encryptBytes("secret".toByteArray(), CryptoService.AD_EMERGENCY)
        assertThrows(IntegrityException::class.java) { b.decryptBytes(ct, CryptoService.AD_EMERGENCY) }
    }

    @Test
    fun `R-07 recovery file unwraps with the right passphrase only`() {
        val dek = TinkKeys.newDekKeyset()
        val file = RecoveryKeyFile.create(dek, passphrase.copyOf(), fastKdf)
        assertEquals(1_000, RecoveryKeyFile.iterationsOf(file))
        assertFalse(String(file, Charsets.ISO_8859_1).contains("correct horse"))
        assertArrayEquals(dek, RecoveryKeyFile.open(file, passphrase.copyOf(), fastKdf))
        assertThrows(WrongPassphraseException::class.java) {
            RecoveryKeyFile.open(file, "wrong passphrase!".toCharArray(), fastKdf)
        }
    }

    @Test
    fun `recovery files use a fresh salt each time`() {
        val dek = TinkKeys.newDekKeyset()
        assertNotEquals(
            RecoveryKeyFile.create(dek, passphrase.copyOf(), fastKdf).toList(),
            RecoveryKeyFile.create(dek, passphrase.copyOf(), fastKdf).toList(),
        )
    }
}
