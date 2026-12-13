package com.henrynelson.urbansafe

import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.crypto.TinkKeys
import com.henrynelson.urbansafe.storage.BackupAuthenticationException
import com.henrynelson.urbansafe.storage.BackupCodec
import com.henrynelson.urbansafe.storage.BackupHeader
import com.henrynelson.urbansafe.storage.Category
import com.henrynelson.urbansafe.storage.DocumentEntry
import com.henrynelson.urbansafe.storage.EmergencyCategory
import com.henrynelson.urbansafe.storage.EmergencyEntry
import com.henrynelson.urbansafe.storage.NotABackupException
import com.henrynelson.urbansafe.storage.UnsupportedBackupVersionException
import com.henrynelson.urbansafe.storage.VaultJson
import com.henrynelson.urbansafe.storage.VaultLayout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class BackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val kdf = PassphraseKdf(iterations = 1_000)
    private val passphrase = "a long recovery passphrase"

    private fun sampleVault(): Triple<VaultLayout, ByteArray, List<String>> {
        val layout = VaultLayout(tmp.newFolder("vault")).apply { create() }
        val dek = TinkKeys.newDekKeyset()
        val crypto = CryptoService(TinkKeys.parseDekKeyset(dek.copyOf()))
        val ids = listOf("0".repeat(32), "f".repeat(32))
        ids.forEach { id ->
            layout.docFile(id).writeBytes(
                crypto.encryptBytes(Random.nextBytes(300_000), CryptoService.associatedDataForDocument(id)),
            )
        }
        layout.indexFile.writeBytes(crypto.encryptBytes("index".toByteArray(), CryptoService.AD_INDEX))
        layout.emergencyFile.writeBytes(crypto.encryptBytes("emergency".toByteArray(), CryptoService.AD_EMERGENCY))
        return Triple(layout, dek, ids)
    }

    private fun export(layout: VaultLayout, dek: ByteArray, ids: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCodec.export(out, passphrase.toCharArray(), kdf, dek, layout, ids)
        return out.toByteArray()
    }

    private fun restore(bytes: ByteArray, pass: String = passphrase): Pair<VaultLayout, ByteArray> {
        val staging = VaultLayout(java.io.File(tmp.root, "staging"))
        val input = ByteArrayInputStream(bytes)
        val (header, headerBytes) = BackupHeader.read(input)
        val dek = BackupCodec.restore(input, header, headerBytes, pass.toCharArray(), kdf, staging, bytes.size.toLong())
        return staging to dek
    }

    @Test
    fun `R-24 R-25 backup round trips every file byte for byte`() {
        val (layout, dek, ids) = sampleVault()
        val (staging, restoredDek) = restore(export(layout, dek, ids))
        assertArrayEquals(dek, restoredDek)
        ids.forEach { assertArrayEquals(layout.docFile(it).readBytes(), staging.docFile(it).readBytes()) }
        assertArrayEquals(layout.indexFile.readBytes(), staging.indexFile.readBytes())
        assertArrayEquals(layout.emergencyFile.readBytes(), staging.emergencyFile.readBytes())
    }

    @Test
    fun `R-42 header holds version, salt, iterations and algorithm id`() {
        val (layout, dek, ids) = sampleVault()
        val (header, _) = BackupHeader.read(ByteArrayInputStream(export(layout, dek, ids)))
        assertEquals(1, header.version)
        assertEquals(16, header.salt.size)
        assertEquals(1_000, header.iterations)
        assertEquals(BackupHeader.ALGORITHM_ID, header.algorithmId)
    }

    @Test
    fun `R-24 backup contents are unreadable`() {
        val (layout, dek, ids) = sampleVault()
        val text = String(export(layout, dek, ids), Charsets.ISO_8859_1)
        assertFalse(text.contains("USPL"))
        assertTrue(text.startsWith("USBK"))
    }

    @Test
    fun `R-26 wrong passphrase is rejected and staging is removed`() {
        val (layout, dek, ids) = sampleVault()
        val bytes = export(layout, dek, ids)
        assertThrows(BackupAuthenticationException::class.java) { restore(bytes, "not the passphrase") }
        assertFalse(java.io.File(tmp.root, "staging").exists())
    }

    @Test
    fun `R-26 any modified byte is rejected`() {
        val (layout, dek, ids) = sampleVault()
        val bytes = export(layout, dek, ids)
        // salt, payload start, middle and the last tag byte
        for (position in listOf(15, 60, bytes.size / 2, bytes.size - 1)) {
            val tampered = bytes.copyOf().also { it[position] = (it[position].toInt() xor 0x01).toByte() }
            assertThrows(BackupAuthenticationException::class.java) { restore(tampered) }
        }
    }

    @Test
    fun `R-26 a truncated backup is rejected`() {
        val (layout, dek, ids) = sampleVault()
        val bytes = export(layout, dek, ids)
        assertThrows(BackupAuthenticationException::class.java) { restore(bytes.copyOf(bytes.size - 100)) }
    }

    @Test
    fun `R-43 unsupported version is refused and reported`() {
        val (layout, dek, ids) = sampleVault()
        val bytes = export(layout, dek, ids).also { it[5] = 7 } // version is bytes 4-5
        val e = assertThrows(UnsupportedBackupVersionException::class.java) {
            BackupHeader.read(ByteArrayInputStream(bytes))
        }
        assertEquals(7, e.found)
    }

    @Test
    fun `random files are not backups`() {
        assertThrows(NotABackupException::class.java) {
            BackupHeader.read(ByteArrayInputStream(Random.nextBytes(100)))
        }
        assertThrows(NotABackupException::class.java) { BackupHeader.read(ByteArrayInputStream(ByteArray(2))) }
    }

    @Test
    fun `document ids are validated against path traversal`() {
        assertTrue(VaultLayout.isValidDocId("0123456789abcdef0123456789abcdef"))
        assertFalse(VaultLayout.isValidDocId("../../shared_prefs/x"))
        assertFalse(VaultLayout.isValidDocId("ABCDEF0123456789abcdef0123456789"))
    }

    @Test
    fun `index and emergency JSON round trip`() {
        val docs = listOf(
            DocumentEntry("a".repeat(32), "Birth certificate", Category.IDENTITY, DocumentEntry.MIME_PDF, 10, 50, 1L),
            DocumentEntry("b".repeat(32), "Insurance card", Category.INSURANCE, DocumentEntry.MIME_PNG, 20, 60, 2L),
        )
        assertEquals(docs, VaultJson.decodeDocuments(VaultJson.encodeDocuments(docs)))
        val entries = listOf(
            EmergencyEntry("1", EmergencyCategory.ALLERGIES, "Penicillin", "Hives", true),
            EmergencyEntry("2", EmergencyCategory.CONTACTS, "Joel (dad)", "555-0100", false),
        )
        assertEquals(entries, VaultJson.decodeEmergency(VaultJson.encodeEmergency(entries)))
    }
}
