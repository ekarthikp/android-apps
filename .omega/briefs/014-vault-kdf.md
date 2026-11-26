# Brief 014: vault-kdf
Status: accepted
Created: 2026-11-26

## Goal
Vault PIN derivation uses 600,000 iterations for new and migrated slots, old vaults still open, and the crypto test passes

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- .omega/reviews/003.md
- app/src/main/java/com/karthik/unicorn/VaultCrypto.kt
- app/src/main/java/com/karthik/unicorn/Vault.kt
- app/src/main/java/com/karthik/unicorn/VaultScreen.kt
- tools/tests/VaultCryptoTest.kt

## Done when
- run: python3 tools/check.py VaultCrypto.kt Vault.kt VaultScreen.kt --has 'Vault.kt::fun importFiles' && bash tools/ktrun.sh VaultCryptoTestKt app/src/main/java/com/karthik/unicorn/VaultCrypto.kt tools/tests/VaultCryptoTest.kt | grep -q 'VAULT CRYPTO OK' && grep -q '600' app/src/main/java/com/karthik/unicorn/VaultCrypto.kt

## Notes
Version 1.1. You own VaultCrypto.kt, Vault.kt, VaultScreen.kt and tools/tests/VaultCryptoTest.kt. Goal: stronger protection of the vault PIN, with zero risk to vaults that already exist on the user's phone. Read .omega/reviews/003.md and the three files first.

1. Key derivation: PBKDF2-HMAC-SHA256 currently uses 150,000 iterations; OWASP's current minimum is 600,000. New vaults and changed PINs use 600,000. The iteration count must be stored per slot in its meta (a version/params field); a slot whose meta has no such field is treated as the old 150,000 format.
2. Migration: after a successful unlock of a slot still on the old parameters, re-wrap its master key with a key derived at 600,000 iterations and replace the slot's meta atomically (write a temp file, fsync, rename; keep the old meta as a backup file until the new one has been read back and verified by unwrapping). Files are not re-encrypted (only the wrap changes). If anything fails the old meta stays in place and the vault opens exactly as before. Do this off the main thread and never block the unlock on it.
3. Indistinguishability of the two slots must not get worse: whatever is observable on disk about slot "a" after migration (meta size, field layout) must also be true of slot "b" whether or not a second PIN exists. Think this through and write the reasoning as a short comment at the migration code. If the filler slot has to be rewritten to keep them alike, do it in the same step.
4. PIN entry: unlocking takes noticeably longer at 600,000 iterations (two slots may be tried). Run derivation off the main thread with a small spinner on the PIN pad, and make sure the existing wrong-attempt back-off still works.
5. Do NOT bind the vault to an Android Keystore hardware key in this round (it would add a way to lose the vault). Instead add one honest line in the vault settings sheet: "Use a PIN of 6 or more digits. A short PIN is the weakest part of any vault."
6. Extend tools/tests/VaultCryptoTest.kt: old-format meta (150k) still unwraps; migration produces a meta that unwraps with the same PIN and yields the same master key; wrong PIN still rejected on both formats; a truncated or corrupted new meta is rejected and the backup still works. Keep "VAULT CRYPTO OK" as the success line.

Keep the public contract of section C in docs/ARCHITECTURE.md and every other public member that other files call.

## When finished
Run `python3 .claude/omega/check.py 014 --by worker` and report its last line plus the files you changed.
