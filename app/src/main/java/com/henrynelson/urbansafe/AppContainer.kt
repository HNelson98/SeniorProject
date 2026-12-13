package com.henrynelson.urbansafe

import android.content.Context
import android.content.pm.PackageManager
import com.henrynelson.urbansafe.crypto.DekManager
import com.henrynelson.urbansafe.crypto.KeystoreManager
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.service.BackupService
import com.henrynelson.urbansafe.service.DocumentRepository
import com.henrynelson.urbansafe.service.EmergencyInfoRepository
import com.henrynelson.urbansafe.service.SessionManager
import com.henrynelson.urbansafe.service.VaultService
import com.henrynelson.urbansafe.storage.TempFileManager
import com.henrynelson.urbansafe.storage.VaultPaths

/** Manual dependency wiring. Dependencies point downward only (design doc 2.1). */
class AppContainer(context: Context) {
    val paths = VaultPaths(context.filesDir, context.cacheDir)
    val tempFiles = TempFileManager(paths)
    val kdf = PassphraseKdf()
    val keystore = KeystoreManager(
        hasStrongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE),
    )
    val dekManager = DekManager(keystore, kdf)
    val session = SessionManager(tempFiles)
    val documents = DocumentRepository(paths, session, tempFiles)
    val emergency = EmergencyInfoRepository(paths, session)
    val vault = VaultService(paths, dekManager, keystore, session, documents, emergency)
    val backup = BackupService(context.contentResolver, paths, dekManager, keystore, kdf, session, documents, vault)
}
