# Brief 003: vault
Status: accepted
Created: 2026-11-26

## Goal
The encrypted vault (VaultCrypto.kt, Vault.kt, VaultScreen.kt) implements contract section C and its crypto test passes

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py VaultCrypto.kt Vault.kt VaultScreen.kt --has 'Vault.kt::fun importFiles' --has 'VaultScreen.kt::fun VaultScreen(' && bash tools/ktrun.sh VaultCryptoTestKt app/src/main/java/com/karthik/unicorn/VaultCrypto.kt tools/tests/VaultCryptoTest.kt | grep -q 'VAULT CRYPTO OK'

## Notes
You own VaultCrypto.kt, Vault.kt, VaultScreen.kt (in app/src/main/java/com/karthik/unicorn/) and tools/tests/VaultCryptoTest.kt. Implement section "C. Vault" of docs/ARCHITECTURE.md with exactly those signatures. This guards the user's most private files: a bug here loses data, so the crypto core is pure JVM and must be tested for real.

VaultCrypto.kt (no android.* imports, only java.* / javax.crypto)
- Key derivation: PBKDF2WithHmacSHA256, 16-byte random salt, 150000 iterations, 256-bit key.
- A random 32-byte master key per vault, wrapped with AES-256-GCM under the PIN-derived key. Unwrapping with the wrong PIN must fail cleanly (AEADBadTagException -> return null).
- File encryption: streaming AES-256-GCM in chunks of 64 KB, each chunk with its own nonce (random 4-byte file prefix + 8-byte counter) and the chunk index plus a "last chunk" flag bound as associated data, so truncation, reordering and tampering are all detected. Header: magic, version, nonce prefix. Functions take InputStream/OutputStream plus a progress callback and an isActive check.
- Also encrypt/decrypt small byte arrays (for the index).
- tools/tests/VaultCryptoTest.kt: a `fun main()` in the default package (so the class is VaultCryptoTestKt) that exercises: wrap/unwrap round trip, wrong PIN rejected, empty file, a 1-byte file, exactly one chunk, and a multi-chunk file (about 300 KB of random bytes) round trip; a flipped byte is detected; a truncated file is detected. It must call kotlin.system.exitProcess(1) on any failure and print "VAULT CRYPTO OK" on success. Run it with: bash tools/ktrun.sh VaultCryptoTestKt app/src/main/java/com/karthik/unicorn/VaultCrypto.kt tools/tests/VaultCryptoTest.kt

Vault.kt
- Storage under File(ctx.filesDir, "vault"): two slots, "a" and "b" (never name them main/decoy on disk). Each slot has meta (salt + wrapped master key), an encrypted index (list of entries: id, original name, size, added time, original folder) and one encrypted blob per file named by a random id.
- Unlock with a PIN: try to unwrap slot a, then slot b; whichever succeeds becomes the open slot. So the second PIN opens a separate, believable vault (the decoy) and nothing on screen says which one is open. Keep the master key only in memory; lock() zeroes it and deletes File(ctx.cacheDir, "vault_tmp").
- Fingerprint unlock (API 28+, only for the slot it was enabled in): an Android Keystore AES-GCM key created with setUserAuthenticationRequired(true) and setInvalidatedByBiometricEnrollment(true) wraps the master key; authenticate with the framework android.hardware.biometrics.BiometricPrompt and a CryptoObject (androidx.biometric is not available). The activity is a ComponentActivity; get the executor from ctx.mainExecutor (API 28+). The PIN always remains as fallback. Hide the fingerprint option below API 28 or when no biometrics are enrolled; catch everything around Keystore calls.
- importFiles: encrypts each path (folders are walked and stored as individual files with their relative path in the name), writes the index after each file so a crash never orphans data, deletes originals only after their blob and the index are safely written.
- Opening a file decrypts it to cacheDir/vault_tmp/<original name> and hands that path to onOpenFile. Export decrypts back to the original folder when it still exists, else to <primary storage>/UnicornExplorer/FromVault (Environment.getExternalStorageDirectory()).
- Changing the PIN re-wraps the master key (no re-encryption of files). Limit PIN guessing: after 5 wrong tries, enforce a growing delay (persist the counter).

VaultScreen (onBack, onOpenFile)
- Not set up: explain in two sentences, then create a PIN (at least 4 digits, entered twice).
- Locked: PIN pad (large round number buttons, dots for entered digits) and a fingerprint button when enabled.
- Unlocked: list of stored files (name, size, date added) with open, export, delete (confirm) per item and multi-select for export/delete; an empty state telling the user to select files in the browser and choose "Move to vault"; a prominent "Lock" action in the top bar, and double-tapping the title locks instantly (the panic gesture). A settings sheet: change PIN, set or remove the decoy PIN (explain: a second PIN that opens a different, harmless vault), turn fingerprint unlock on/off.
- While the screen is showing, set WindowManager.LayoutParams.FLAG_SECURE on the activity window (find the Activity from LocalContext) and clear it on dispose, so the vault cannot be screenshotted.
- Long operations show ProgressDialog and run off the main thread.

## When finished
Run `python3 .claude/omega/check.py 003 --by worker` and report its last line plus the files you changed.
