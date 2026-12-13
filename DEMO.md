# UrbanSafe demo on the Android emulator

This follows the SRS demo plan (Section 4.1) step by step, using only synthetic data.
Helper scripts are in `tools/` (PowerShell, run from the project folder). `adb` must be on
your PATH (`%LOCALAPPDATA%\Android\Sdk\platform-tools`).

## One-time emulator setup

1. **Device Manager ▸ Create Virtual Device ▸ Pixel 8 ▸ API 35 "Google Play"** image.
   The Google Play image is required for the document scanner (R-11).
   *Optional for R-30:* a second emulator with an API 28 Google Play image.
2. Boot it, sign in to Google Play once (the scanner module downloads through Play services).
3. **Settings ▸ Security & privacy ▸ Device unlock ▸ Screen lock ▸ PIN.**
4. **Device unlock ▸ Fingerprint Unlock ▸ add a fingerprint.** When it asks you to touch the
   sensor, open the emulator's **⋯ Extended controls ▸ Fingerprint ▸ Touch sensor** (or run
   `adb -e emu finger touch 1`) until enrollment finishes.
5. In Android Studio pick **Build Variant: `demo`** and press Run.
6. Copy the sample files onto the emulator: `.\tools\push-samples.ps1`

> **Recording tip:** UrbanSafe blocks screenshots (R-04), so Android Studio's own screen
> capture and `adb screenrecord` show black. Record the emulator *window* with OBS or the
> Windows Snipping Tool's video mode instead. Showing that black capture once is a good R-04 demo.

**Authenticating on the emulator:** whenever the fingerprint prompt appears, press
**Touch sensor** in Extended controls (or `adb -e emu finger touch 1`).
`adb -e emu finger touch 2` presents an *unenrolled* finger (a failed attempt).

## Demo script (≈ 8 minutes)

| # | Do this | Say / show | SRS |
|---|---|---|---|
| 1 | Launch. Enter an 11-character passphrase, tap **Create vault**. | "Passphrase must be at least 12 characters." | R-08 |
| 2 | Enter a 12+ character passphrase twice, tick **I understand**, **Create vault**. Touch sensor. | Progress spinner while PBKDF2 runs (600k iterations), then the fingerprint prompt: the Keystore key can only wrap the DEK inside a successful prompt. | R-05 – R-07, R-45 |
| 3 | Tap the lock icon. Tap **Unlock**, then cancel the prompt. Unlock again with `finger touch 2`. | "Authentication canceled. The vault is still locked." A wrong finger keeps the prompt open. | R-01, R-02 |
| 4 | Unlock. **+ ▸ Import PDF ▸ Downloads ▸ Sample Birth Certificate**. Name it, pick **Identity**, **Encrypt & save**. | Progress bar, then "The original file is still on your device." | R-09, R-35, R-39 |
| 5 | **+ ▸ Import image** for the insurance card (**Insurance**) and the medication list (**Health**). | Each appears with name and category. Filter chips by category. | R-10, R-16 |
| 6 | **+ ▸ Scan document.** In the emulator camera scene, capture a page (or use the scanner's gallery import). Save as **Legal**. | "The scanner's temporary copy was deleted." | R-11, R-13 |
| 7 | Run `.\tools\inspect-storage.ps1` | Lists the random-named `.bin` files and searches the extracted storage for "Example Doe", "XYZ123456789", "%PDF", "Penicillin": **all absent**. | R-05, R-12, R-13, R-18 |
| 8 | Open each document, then go back. Re-run `inspect-storage.ps1`. | PDFs render page by page; images are pinch-zoomable. Nothing remains in `cache/view`. | R-14, R-15 |
| 9 | Edit a document's name and category (pencil icon); delete one (trash icon), cancel once, then confirm. | Changes persist after restart. | R-17, R-40 |
| 10 | `.\tools\tamper.ps1`, then open the last document you added. | **Integrity check failed**: one changed byte and the GCM tag no longer verifies. | R-19 |
| 11 | **⋮ ▸ Emergency info.** Add an insurance ID, two contacts, a condition, an allergy (Penicillin) and a medication. Turn **Quick Access** off for one contact. | Five tabs; each entry has a Quick Access switch. | R-20, R-21, R-41 |
| 12 | Lock. On the lock screen tap **Emergency Quick Access**, touch sensor. | One tap + authentication. Only the selected items, large and high-contrast. | R-22, R-23 |
| 13 | Press Home, wait 65 s, return. Then press the emulator power button twice. | Locked both times. (55 s stays unlocked.) | R-03 |
| 14 | Turn on airplane mode, repeat an import and Quick Access. Run `.\tools\check-platform.ps1`. | Works offline. No INTERNET / ACCESS_NETWORK_STATE; `bmgr` refuses to back up the app. | R-27 – R-29 |
| 15 | **⋮ ▸ Backup, restore & security ▸ Export backup**, save to Downloads, enter the passphrase. | Progress bar. Show **Vault key storage**: "Software Keystore" on the emulator, TEE/StrongBox on a phone. | R-24, R-45 |
| 16 | `adb pull /sdcard/Download/urbansafe-backup-<date>.usbk .` then `.\tools\make-bad-backup.ps1 -Backup .\urbansafe-backup-<date>.usbk -Push`. Open the original in HxD. | Header: `USBK`, version `00 01`, iteration count `00 09 27 C0` (600,000), salt, algorithm id. Rest is ciphertext. | R-42 |
| 17 | **Restore ▸** pick `-version7.usbk`. Then `-tampered.usbk` with the right passphrase. Then the real backup with a wrong passphrase. | "Unsupported backup version 7"; "Wrong passphrase, or the backup file was modified…". Vault unchanged each time. | R-43, R-26 |
| 18 | Restore the real backup with the right passphrase. Tap **Keep current vault** once; then restore again and **Replace vault**. | Decline leaves everything as it was; confirm replaces it and asks for the fingerprint to set up the new key. | R-25, R-44 |
| 19 | *Second device:* on another emulator, install, tap **Restore from a backup instead**, pick the backup (`adb -s emulator-5556 push … /sdcard/Download/`). | Every document and emergency entry is there and opens. | R-25, R-46 |
| 20 | Settings ▸ Fingerprint Unlock ▸ **add a second fingerprint**. Reopen UrbanSafe, tap **Unlock**. | "Your unlock method changed": the Keystore key was invalidated. Enter the passphrase → touch sensor → unlocked with a brand-new key; documents still open. | R-31, R-32 |

If step 20 doesn't show the message on your emulator image, tap **Use recovery passphrase**
on the lock screen to demonstrate the same re-wrap path.

## Resetting between takes

- In the app: **Backup, restore & security ▸ Erase vault…**
- Or from the PC: `adb shell pm clear com.henrynelson.urbansafe`
