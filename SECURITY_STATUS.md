# AegisVault Security Status

This document summarizes what AegisVault protects, what it does **not** protect, and known limitations observed during the hostile security review.

> **Audit notice:** AegisVault has **not** been independently audited by an external security firm or cryptographer. Do not rely on it as your only defense against targeted or nation-state adversaries.

## What Is Protected

- **Offline-only operation:** No `INTERNET` or `ACCESS_NETWORK_STATE` permission is present in the merged release manifest (both are explicitly blocked with `tools:node="remove"`). No Firebase, Gemini, analytics, ads, or crash-reporting SDKs are included.
- **Standard cryptographic primitives isolated in `crypto/`:**
  - `SecureRandom` for random salts, vault IDs, VMKs, DEKs, object IDs, and recovery codes.
  - Argon2id v1.3 (`bcprov-jdk18on` lightweight API, never registered as a JCA provider) for passphrase key derivation with enforced bounds before memory allocation (`65536..262144 KiB`, `3..10` iterations, `1..4` lanes, 16-byte salt).
  - HKDF-HMAC-SHA256 (Google Tink) for domain-separated subkeys (`index`, `dek-wrap`, `backup-manifest`, `recovery`).
  - XChaCha20-Poly1305 (Google Tink) for envelopes, wrapped DEKs, encrypted index, backup manifest, and encrypted metadata.
  - AES-GCM-HKDF-Streaming (Google Tink) for file and note encryption with a fresh random DEK per imported file and per note save.
  - Complete length-prefixed associated data binding format version, purpose, vault ID, security mode, object ID (for DEK wraps and streams), and Argon2 parameters (for passphrase envelopes).
- **Verified-end decryption before display:** Streaming files are decrypted and verified to the exact end of stream and expected ciphertext length before images, PDFs, or text are decoded or rendered.
- **No plaintext vault files on disk:** Vault items, notes, and index are stored encrypted in app-private storage (`filesDir/vault/`). PDFs are rendered through an anonymous Linux `memfd_create` descriptor with no cache files. Images are decoded from memory without a disk-caching library. Text selection and copying are disabled in viewers and recovery-code screens.
- **Atomic writes & orphan cleanup:** `header` and `index` are written to a sibling temp file, fsynced, and renamed. `.partial` files and unreferenced object files are removed on unlock.
- **Strict format parsing:** Headers, envelopes, index entries, and `.aegisbackup` manifests enforce magic bytes, version checks, size caps, strict UTF-8 decoding, duplicate object ID rejection, trailing-byte rejection, pre-allocation remaining-byte guards, and overflow-safe stream length checks. Only `SecurityMode.STANDARD` and `SecurityMode.HARDWARE_BOUND` (Fortress) are accepted; `PASSPHRASE_ONLY` and unknown modes fail closed.
- **Fortress mode (`HARDWARE_BOUND`):** Optional mode requiring both the passphrase and a non-exportable hardware-backed Android Keystore `AES-256-GCM` key (StrongBox preferred, TEE fallback, verified via `KeyInfo`, no software fallback or debug override). Uses a nested two-layer passphrase envelope bound with `fortress-envelope` AD. Biometric unlock is disabled in Fortress mode. The recovery code remains an independent device-transfer path and must be stored safely.
- **Screen and backup hardening:** `allowBackup="false"` and `data_extraction_rules.xml` / `backup_rules.xml` exclude all app domains from cloud backup and device transfer. `FLAG_SECURE` is unconditionally applied in all release builds and on physical devices. The debug self-test screen is absent from release builds.
- **Portable recovery-only backups (`.aegisbackup`):** Backups exclude the passphrase envelope, open only with the recovery code, are re-read and completely verified after writing, and restore only into a fresh staging directory (never overwriting an existing vault) before setting a new passphrase.
- **Staged recovery code rotation & lock-race hardening:** New recovery codes remain staged in memory until the user confirms 3 random groups. Vault header mutations are serialized with `headerLock`. Viewer, note editor, dashboard, and backup ViewModels guard async updates with session validity and clear-epoch checks so locking cannot repopulate decrypted state or leave `PdfRenderer`/bitmap handles open.

## What Is NOT Protected

- **A compromised, rooted, or maliciously controlled unlocked device:** If an attacker has root/OS-level access, memory inspection, accessibility/overlay malware, or physical access while the vault is unlocked, they can capture decrypted data, keys, passphrases, or screen output.
- **Weak, short, or reused passphrases:** Offline attackers with a copy of `filesDir/vault/` can test guesses against the Argon2id-protected passphrase envelope. Only a long, unique, high-entropy passphrase (for example, 5+ unrelated random words) resists offline guessing.
- **Whole-vault rollback attacks:** Because AegisVault is strictly offline with no external witness, an attacker with write access to app storage can replace the entire `filesDir/vault/` directory with an older valid snapshot (reverting newer edits, deletions, or passphrase/recovery-code changes).
- **Old backups and old copies:** Changing the vault passphrase or rotating the recovery code does not invalidate older backups or prior copies of the vault encrypted with the old credentials.
- **Traces outside AegisVault:** Original imported files remain outside the vault and may exist in device folders, galleries, or cloud backups. Exported files are written unencrypted where the user chooses.
- **Android keyboard and OS behavior:** Soft keyboards may learn words typed into editable fields (such as notes or revealed passphrase/recovery inputs) depending on keyboard implementation and user settings.
- **Flash storage remnants:** Deleting an item removes it from the encrypted index and unlinks the ciphertext file, but flash wear-leveling or OS snapshots may retain deleted blocks on hardware.
- **JVM memory retention:** `ByteArray` and `CharArray` buffers are overwritten on a best-effort basis, but immutable `String` objects (passphrase/note UI state, recovery group labels, decoded text previews) and garbage-collector copies cannot be deterministically zeroed in the JVM.

## Build and Verification Caveats

- **Release minification (`isMinifyEnabled`):** `app/build.gradle.kts` currently sets `isMinifyEnabled = false`. ProGuard/R8 keep rules for Google Tink and Bouncy Castle lightweight APIs are configured in `app/proguard-rules.pro` for when R8 shrinking is enabled; test a shrunk release APK end-to-end before distributing one.
- **Debug self-test & unit tests:** In the latest verification run, 61/61 JVM unit and Robolectric tests passed (0 failures, 0 errors, 0 JUnit-skipped tests), `:app:compileReleaseKotlin` succeeded, and `compile_applet` succeeded. Inside `CryptoSelfTestUnitTest.allSelfTestChecksPass` there are 25 self-test checks: checks 1–23 passed on JVM, while check 24 (`BIOMETRIC_KEY_REQUIRES_AUTH`) and check 25 (`FORTRESS_HARDWARE_PROTECTION`) cannot exercise hardware Android Keystore on the JVM so they report explicit `SKIPPED` (never `PASS`) when hardware is unavailable; Fortress nested wrapping, missing key failure, relabel rejection, recovery key rotation, and downgrade re-encryption are verified via JVM tests with a test-only JCE provider in `FortressAndPartAFixesTest`. No emulator or physical-device runtime testing was run in this environment.
- **Independent review:** This app has **not** been independently audited.
