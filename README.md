# UrbanSafe

**An offline, encrypted vault for emergency documents on Android.**

UrbanSafe stores birth certificates, insurance cards and medical records encrypted on the
phone, unlocks them with a fingerprint, and puts the information a first responder needs
(insurance IDs, contacts, conditions, allergies, medications) one tap away. There is no
account, no server and no internet permission. A single encrypted backup file, protected by
a recovery passphrase, restores everything on a new phone.

CSE 499 Senior Project, BYU-Idaho · Henry Nelson · Kotlin, Jetpack Compose, Google Tink, Android Keystore

---

## Features

| | |
|---|---|
| **Encrypted vault** | Every document, the document list and all emergency information are encrypted with AES-256-GCM before they touch disk. File names on disk are random. |
| **Biometric unlock** | The vault key is wrapped by an Android Keystore key that requires a Class 3 biometric or the device PIN *for every use*. |
| **Recovery passphrase** | A second copy of the vault key is wrapped with PBKDF2-HMAC-SHA256 (600,000 iterations, random salt). It recovers the vault when a new fingerprint invalidates the Keystore key, and protects backups. |
| **Import and scan** | PDF, JPEG and PNG through the system file picker, or scan paper with the ML Kit Document Scanner. Files are encrypted while streaming, up to 100 MB each and 1 GB total. |
| **Tamper detection** | Each 1 MB segment carries its own authentication tag. Change one byte and the document is refused with an integrity error. |
| **Emergency Quick Access** | One large-text, high-contrast screen with only the items you choose, reachable from the lock screen in one tap plus authentication. |
| **Encrypted backup** | One file with a readable, versioned header and a streaming-encrypted payload. Restore verifies everything in a staging area and asks before replacing the vault. |
| **Hardened by default** | Auto-lock after 60 s in the background or at screen-off, screenshots blocked, no network permission, excluded from Android cloud backup and device transfer, plaintext temp files purged on close and at launch. |

## Key hierarchy

```
                   ┌───────────────────────────────┐
                   │  DEK: random 256-bit key       │  encrypts documents, index,
                   │  (Tink AES-256-GCM-HKDF, 1 MB)  │  emergency info (Streaming AEAD)
                   └──────────────┬────────────────┘
                 wrapped twice    │
          ┌───────────────────────┴───────────────────────┐
          ▼                                               ▼
  keys/dek.keystore                                keys/dek.recovery
  AES-GCM by an Android Keystore key               AES-GCM by PBKDF2-HMAC-SHA256(passphrase,
  (StrongBox → TEE → software), auth per use,      16-byte salt, 600k iterations)
  invalidated by new biometric enrollment          used for recovery (R-31) and restore
```

The plaintext DEK exists only in memory while the vault is unlocked. Associated data binds
every ciphertext to its purpose and file name, so encrypted files can't be swapped or renamed
undetected.

## Architecture

MVVM, single activity, Compose UI. Dependencies point down only; the UI never touches crypto.

```
ui/          Compose screens + ViewModels (setup, lock/recovery, vault list, viewer,
             emergency editor, Quick Access, backup & security)
service/     VaultService (setup, unlock, recovery), SessionManager (DEK in memory, auto-lock),
             DocumentRepository, EmergencyInfoRepository, BackupService
crypto/      KeystoreManager, DekManager, PassphraseKdf, CryptoService (Tink), RecoveryKeyFile,
             Authenticator (BiometricPrompt abstraction)
storage/     VaultLayout, TempFileManager, BackupHeader, BackupCodec, JSON models
```

Design rules: no hand-written cryptography (Tink and the platform only); every slow step shows
progress; every multi-file change is staged and swapped atomically.

## Build and run

Requirements: Android Studio (Ladybug or newer), an emulator with a **Google Play** system image
(API 28+; API 35 recommended), a screen lock and an enrolled fingerprint on the emulator.

1. Open this folder in Android Studio and let Gradle sync.
2. **Build ▸ Select Build Variant ▸ app: `demo`.** This is the release build (R8 shrinking,
   same code paths) signed with the debug key and left debuggable so the `adb run-as` storage
   tests work. Use `debug` for day-to-day development.
3. Run. See **[DEMO.md](DEMO.md)** for emulator setup and the full demo script.

```
gradlew testDebugUnitTest     # crypto + backup-format unit tests (JVM)
gradlew ktlintCheck           # style (Android Kotlin style guide)
gradlew assembleDemo          # production-configured APK for the emulator
```

## Requirement traceability (SRS 2a)

| Area | Requirements | Where |
|---|---|---|
| Authentication | R-01 – R-04 | `AuthManager`, `VaultService.unlock`, `SessionManager`, `MainActivity` (FLAG_SECURE) |
| Key management | R-05 – R-08, R-31, R-32, R-47 | `TinkKeys`, `KeystoreManager`, `DekManager`, `RecoveryKeyFile`, `PassphraseKdf`, `VaultService.recover` |
| Documents | R-09 – R-18, R-33 – R-40 | `DocumentRepository`, `VaultListScreen` (pickers, scanner), `ViewerController`, `TempFileManager` |
| Tamper detection | R-19 | `CryptoService` (Tink segment tags), `ViewerController` verifies before rendering |
| Quick Access | R-20 – R-23, R-41 | `EmergencyInfoRepository`, `EmergencyScreens`, `NoPersonalizedLearning` |
| Backup | R-24 – R-26, R-42 – R-46 | `BackupHeader`, `BackupCodec`, `BackupService`, `BackupScreen` |
| Platform | R-27 – R-30 | `AndroidManifest.xml` (permissions removed, backup rules), `minSdk 28` |

## Threat model and limitations

UrbanSafe protects against unauthorized access after a lost or stolen phone. It does not
defend against a rooted or compromised OS, or against memory forensics while the vault is
unlocked (the JVM can't guarantee key bytes are erased). On the emulator the Keystore runs in
software, so the "hardware-backed" property (R-06) is only realized on a physical phone; the
app reports which one it got under **Backup & security ▸ Vault key storage**. On Android 9–10
the Keystore can't combine a device PIN with per-use crypto, so those versions use a strong
biometric with the recovery passphrase as the fallback.

## Credits

[Google Tink](https://github.com/tink-crypto/tink) (Apache 2.0) ·
[ML Kit Document Scanner](https://developers.google.com/ml-kit/vision/doc-scanner) ·
AndroidX Biometric, Jetpack Compose, Material 3. Sample documents in `samples/` are synthetic.
