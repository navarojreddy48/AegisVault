# AegisVault Cryptographic Binary Format (v1)

This document specifies the exact byte layout, key hierarchy, parameter bounds, and associated data encoding implemented in `com.aegisvault.app.crypto`.

All multi-byte integers are **big-endian** (`BE`).

## 1. Libraries and Constraints

- **CSPRNG**: `java.security.SecureRandom`
- **Passphrase KDF**: Bouncy Castle lightweight API (`org.bouncycastle.crypto.generators.Argon2BytesGenerator`), Argon2id v1.3 (`0x13`). Bouncy Castle is **not** registered as a JCA security provider.
- **Subkey KDF**: Google Tink `com.google.crypto.tink.subtle.Hkdf.computeHkdf` with `"HMACSHA256"`.
- **Small data & key wrapping**: Google Tink `com.google.crypto.tink.subtle.XChaCha20Poly1305`.
- **File streaming encryption**: Google Tink `com.google.crypto.tink.subtle.AesGcmHkdfStreaming` with `"HmacSha256"`.

## 2. Constants

| Constant | Value |
| --- | --- |
| Format version | `1` (`0x00000001`) |
| AD domain prefix | `"AegisVault"` (UTF-8, 10 bytes) |
| Vault ID size | `16` bytes |
| VMK size | `32` bytes |
| DEK size | `32` bytes |
| HKDF subkey size | `32` bytes |
| Argon2id version | `0x13` (19 / v1.3) |
| Argon2id default memory | `65536` KiB (64 MiB) |
| Argon2id default iterations | `3` |
| Argon2id default lanes (parallelism) | `4` |
| Argon2id salt size | `16` bytes (exact) |
| Argon2id output size | `32` bytes |
| Stream key size | `32` bytes |
| Stream ciphertext segment size | `1048576` bytes (1 MiB) |
| Stream first segment offset | `0` bytes |
| Stream header length | `40` bytes (`1` len + `32` salt + `7` nonce prefix) |
| Stream GCM tag length | `16` bytes |

### Allowed Argon2id Parameter Bounds

Checked **before** allocating Argon2id memory:

| Parameter | Minimum | Maximum |
| --- | --- | --- |
| `memoryKiB` | `65536` | `262144` |
| `iterations` | `3` | `10` |
| `parallelism` (lanes) | `1` | `4` |
| `salt.size` | `16` | `16` (exact) |

Any value outside these bounds fails closed with an error before `Argon2BytesGenerator.init` is called.

## 3. Passphrase Normalization

1. Normalize input `CharArray` to **Unicode NFKC** (`java.text.Normalizer.Form.NFKC`).
2. Encode the normalized sequence as **UTF-8** bytes.
3. Pass UTF-8 bytes directly to `Argon2BytesGenerator`.
4. Overwrite transient character and byte buffers with zeros in `finally` blocks.

*Note on JVM memory handling*: Zeroing arrays is **best effort on the JVM**. Immutable intermediate strings created by `java.text.Normalizer.normalize`, garbage-collector compaction copies, JIT register spills, or OS paging cannot be deterministically wiped in pure JVM bytecode.

## 4. Key Hierarchy

- **VMK** (Vault Master Key): `32` random bytes generated once per vault.
- Derived subkeys from `VMK` via `HKDF-SHA-256` (empty salt, 32-byte output):
  - `indexKey`: info = `"aegisvault/v1/index"` (UTF-8)
  - `dekWrapKey`: info = `"aegisvault/v1/dek-wrap"` (UTF-8)
  - `backupManifestKey`: info = `"aegisvault/v1/backup-manifest"` (UTF-8)
- **DEK** (Data Encryption Key): `32` fresh random bytes generated for every object and every object edit. Never reused. Wrapped using `XChaCha20Poly1305` under `dekWrapKey`.

## 5. Length-Prefixed Associated Data (AAD)

Associated data is **never** built by plain string concatenation. Every field is encoded as:

```
field = uint32_be(fieldBytes.size) || fieldBytes
```

Exact field sequence:

| # | Field | Encoding |
| --- | --- | --- |
| 1 | Domain | `"AegisVault"` (UTF-8, 10 bytes) |
| 2 | Format version | `uint32_be(formatVersion)` (4 bytes) |
| 3 | Purpose | UTF-8 label (see table below) |
| 4 | Vault ID | raw bytes |
| 5 | Security mode | UTF-8 label (`"standard"`, `"passphrase_only"`, `"hardware_bound"`) |
| 6 | Object ID | raw bytes (`0` bytes if none) |
| 7 | Argon2 presence flag | `1` byte (`0x00` absent, `0x01` present) |

When field 7 is `0x01` (mandatory for `vmk-envelope`), five additional length-prefixed fields follow:

| # | Field | Encoding |
| --- | --- | --- |
| 8 | Argon2 version | `uint32_be(0x13)` (4 bytes) |
| 9 | Argon2 memoryKiB | `uint32_be(memoryKiB)` (4 bytes) |
| 10 | Argon2 iterations | `uint32_be(iterations)` (4 bytes) |
| 11 | Argon2 parallelism | `uint32_be(parallelism)` (4 bytes) |
| 12 | Argon2 salt | raw 16 bytes |

### Purpose Labels

- `"vmk-envelope"`
- `"recovery-envelope"`
- `"dek-wrap"`
- `"file-stream"`
- `"index"`
- `"thumbnail"`
- `"backup-manifest"`
- `"small-data"`
- `"biometric-envelope"`
- `"fortress-envelope"`
- `"usage"`
- `"snap-key"` (since 1.4)

## 6. Passphrase Envelope Format

Binary serialization produced by `PassphraseEnvelope.encode()`:

| Offset / Size | Field | Description |
| --- | --- | --- |
| `4` bytes | Magic | ASCII `"AEGV"` (`0x41 0x45 0x47 0x56`) |
| `4` bytes | Format version | `uint32_be` (`1`) |
| `4` bytes | `vaultIdLen` | `uint32_be` length of `vaultId` (`> 0`, `<= 64`) |
| `vaultIdLen` bytes | `vaultId` | Raw vault identifier bytes |
| `1` byte | `securityMode` | `0x01` (`standard`), `0x02` (`passphrase_only`), `0x03` (`hardware_bound`) |
| `4` bytes | `argon2Version` | `uint32_be` (`0x13`) |
| `4` bytes | `memoryKiB` | `uint32_be` (`65536..262144`) |
| `4` bytes | `iterations` | `uint32_be` (`3..10`) |
| `4` bytes | `parallelism` | `uint32_be` (`1..4`) |
| `4` bytes | `saltLen` | `uint32_be` (must equal `16`) |
| `16` bytes | `salt` | Random Argon2id salt |
| `4` bytes | `ciphertextLen` | `uint32_be` length of XChaCha20-Poly1305 ciphertext |
| `ciphertextLen` bytes | `ciphertext` | Tink `XChaCha20Poly1305` output (`24B nonce || 32B VMK || 16B tag`) |

Decoding rejects unknown magic, unsupported format version, unknown security mode, out-of-range Argon2 parameters, malformed lengths, and any trailing unread bytes.

### Fortress Nested Passphrase Envelope (`securityMode = 0x03`, `hardware_bound`)

When a vault uses **Fortress mode** (`SecurityMode.HARDWARE_BOUND`), `VaultHeader.passphraseEnvelope.ciphertext` stores a **two-layer nested envelope** with no change to the outer `VaultHeader` or `PassphraseEnvelope` binary layout:

1. **Inner layer**: standard encoded `PassphraseEnvelope` (`AEGV`, `securityMode = 0x03`) sealing the 32-byte VMK with the Argon2id-derived passphrase key using `purpose = "vmk-envelope"` AD (`HARDWARE_BOUND` + Argon2id parameters).
2. **Outer layer**: `iv (12 bytes) || aesGcmCiphertext || gcmTag (16 bytes)` encrypting the encoded inner layer with a dedicated, non-exportable, hardware-backed Android Keystore `AES-256-GCM` key (`alias = "aegisvault.fortress.v1." + hex(vaultId)`, StrongBox preferred, falling back to TEE, **no** `setUserAuthenticationRequired`, **no** software fallback or debug override). The Keystore generates the 12-byte GCM nonce (`setRandomizedEncryptionRequired(true)`).
   - Outer AD uses the canonical length-prefixed encoding (Section 5) with `purpose = "fortress-envelope"`, `formatVersion`, `vaultId`, `securityMode = "hardware_bound"`, empty `objectId`, and `hasArgon2 = 0x01` bound to the exact Argon2id parameters.
3. Inner `formatVersion`, `vaultId`, `securityMode`, and Argon2id parameters must exactly match the outer `PassphraseEnvelope` and `VaultHeader`; otherwise unlock fails closed.
4. Normal unlock requires **both** the passphrase and the hardware key. Biometric unlock is disabled in Fortress mode. Existing vault keys are never deleted on temporary Keystore or level-check failures (only newly created unreferenced keys may be deleted after failing verification). Every new Fortress key must pass both a verified hardware level check and a random encrypt/decrypt round-trip check; if StrongBox fails either check, that newly created key is deleted and TEE is tried once before refusing. The recovery envelope opens independently of the device hardware key; recovery reset reuses the existing hardware key with fresh Argon2 parameters and a fresh nonce when it is verified and passes a round-trip check, creates a new key only if the old key is missing or confirmed unusable, and leaves the old key, header, and passphrase intact on temporary errors. If a Fortress hardware key cannot be created during recovery reset, the user may continue for that session only without modifying the header or leaving Fortress mode (a backup is recommended and the recovery code is needed on the next unlock).

## 7. Small Data and Wrapped DEK Format

Both use Tink `XChaCha20Poly1305`, which generates a fresh 24-byte random nonce per call:

```
ciphertext = nonce (24 bytes) || encryptedPayload (N bytes) || poly1305Tag (16 bytes)
```

## 8. File Stream Ciphertext Format

Uses Tink `AesGcmHkdfStreaming` (`"HmacSha256"`, key size `32`, ciphertext segment size `1048576`, first segment offset `0`):

```
header = headerLength (1 byte = 40) || salt (32 bytes) || noncePrefix (7 bytes)
segment_i = aesGcmCiphertext_i || gcmTag_i (16 bytes)
```

- Segment 0 carries up to `1048576 - 40 - 16 = 1048520` plaintext bytes.
- Subsequent segments carry up to `1048576 - 16 = 1048560` plaintext bytes.
- Final segment has Tink's `lastSegment` nonce byte set to `0x01`.
- Expected total ciphertext length for plaintext length `P`:
  - If `P <= 1048520`: `40 + P + 16`
  - Else let `R = P - 1048520`, `K = R / 1048560`, `M = R % 1048560`:
    - If `M == 0`: `1048576 + K * 1048576`
    - Else: `1048576 + K * 1048576 + M + 16`

### Verified-End Decryption

Decryption reads the stream completely through verified EOF **and** checks that the total ciphertext bytes consumed match the exact expected length for the decrypted plaintext (and that the underlying stream is at EOF with no trailing bytes). Plaintext is returned only inside `CryptoResult.Success` after verification completes; on any failure, the internal buffer is wiped (best effort) and `CryptoResult.Failure` is returned with no partial plaintext.

## 9. Recovery Code and Recovery Envelope

- **Secret**: `20` random bytes (`160` bits) from `java.security.SecureRandom`.
- **Encoding**: Crockford Base32 (`0123456789ABCDEFGHJKMNPQRSTVWXYZ`):
  - `32` data characters encoding the `160` secret bits.
  - `4` checksum characters encoding the first `20` bits of `SHA-256(secret)`.
  - Displayed as `9` groups of `4` characters (`36` characters total).
- **Input normalization**: strip whitespace/hyphens, uppercase ASCII, map `I`/`L` -> `1` and `O` -> `0`, reject all other characters.
- **Recovery key derivation**: `HKDF-SHA-256(ikm = recoverySecret, salt = vaultId, info = "aegisvault/v1/recovery", outputLength = 32)`.
- **Recovery envelope (`AEGR`)**: `magic (4B "AEGR") || formatVersion (4B BE) || vaultIdLen (4B BE) || vaultId || securityMode (1B) || ciphertextLen (4B BE) || XChaCha20Poly1305(VMK, AD)`.
  - AD uses purpose `"recovery-envelope"`, `formatVersion`, `vaultId`, `securityMode`, empty `objectId`, and `hasArgon2 = 0x00`.

## 10. Vault Header (`filesDir/vault/header` and `filesDir/vault2/header`)

The app stores up to two completely independent vaults in two fixed directories under app-private storage: `filesDir/vault` and `filesDir/vault2`. Existing vaults are never moved, renamed, or rewritten. Vault type (`STANDARD` or `HARDWARE_BOUND`) is always determined from `securityMode` in the vault header, never from the directory name. At most one `STANDARD` vault and one `HARDWARE_BOUND` vault may be installed simultaneously. A folder with a damaged header or unexpected non-empty contents is kept untouched and is never treated as free. The binary format of every file inside a vault folder is unchanged.

Written atomically (temp file -> `fsync` -> rename). Contains **no** plaintext secrets, passphrases, or keys:

- Magic: `"AVHD"` (`4B`)
- `formatVersion`: `uint32_be` (`1`)
- `vaultIdLen` (`4B`, must equal `16`) + `vaultId` (`16B`)
- `securityMode`: `1B` (`0x01` = Standard, `0x03` = Fortress / `hardware_bound`). `0x02` (`passphrase_only`) is rejected at decode time.
- `argon2Version` (`4B`), `memoryKiB` (`4B`), `iterations` (`4B`), `parallelism` (`4B`), `saltLen` (`4B`, must equal `16`), `salt` (`16B`)
- `passphraseEnvelopeLen` (`4B`) + `PassphraseEnvelope.encode()`
- `recoveryEnvelopeLen` (`4B`) + `RecoveryEnvelope.encode()`

Strict parsing enforces `MAX_HEADER_FILE_BYTES = 8192`, rejects unknown versions/modes (including `passphrase_only`), rejects out-of-range Argon2 parameters before allocation, rejects trailing bytes, and verifies outer header fields match both inner envelopes.

## 11. Encrypted Vault Index (`<vaultDir>/index`)

Serialized with magic `"AVIX"` (`4B`), `formatVersion` (`4B`), monotonic `revision` (`8B BE`), `itemCount` (`4B BE`, max `100000`), and per-item records (`objectId` 16B, `wrappedDek`, `name` UTF-8, `type` 1B: `0x01` document, `0x02` image, `0x03` note, `0x04` video, `mimeType` UTF-8, `plaintextSize`, `createdAt`, `updatedAt`, `ciphertextLength`). Unknown `type` values fail closed. **Compatibility note:** older app versions cannot open a vault or backup that contains a video (`0x04`).

**Version 2** is written only when a vault uses folders, favourites, or Trash; otherwise version 1 is written. Both are readable. Version 2 adds a folder list after `itemCount` (`folderCount` `4B BE`, then each name as `4B` length + strict UTF-8; at most 60 characters, no duplicates) and, at the end of every item record, `folder` (`4B` length + UTF-8, empty for none, otherwise a name in the folder list), `favourite` (`1B`: `0x00` or `0x01`), and `trashedAt` (`int64_be`, `0` when not in Trash). App version 1.0 cannot open a version 2 index or backup.

**Version 3** is written only while at least one item is pinned. It is version 2 with the `favourite` byte read as flags: bit 0 favourite, bit 1 pinned; any other bit is rejected. In version 2 only `0x00` and `0x01` are accepted. App versions before 1.2 cannot open a version 3 index or backup; unpinning everything returns the vault to version 2 or 1.

Encrypted as one file with `XChaCha20Poly1305` using `indexKey` and length-prefixed AD (`purpose = "index"`, `vaultId`, `securityMode`). Written atomically (temp file -> `fsync` -> rename). Ciphertext object files live under `<vaultDir>/objects/<hex-object-id>` (where `<vaultDir>` is `filesDir/vault` or `filesDir/vault2`).

## 12. Portable Encrypted Backup Format (`.aegisbackup`)

A `.aegisbackup` file is a self-contained, single-stream portable archive that **never** includes the passphrase envelope. A backup can only be opened, verified, or restored using the **recovery code**.

### Top-Level File Layout

| Offset / Size | Field | Description |
| --- | --- | --- |
| `4` bytes | Magic | ASCII `"AVBK"` (`0x41 0x56 0x42 0x4B`) |
| `4` bytes | Format version | `uint32_be` (`1`) |
| `4` bytes | `vaultIdLen` | `uint32_be` length of `vaultId` (must equal `16`) |
| `16` bytes | `vaultId` | Raw vault identifier bytes |
| `1` byte | `securityMode` | `0x01` (`standard`), `0x03` (`hardware_bound`). `0x02` (`passphrase_only`) is rejected. |
| `4` bytes | `recoveryEnvelopeLen` | `uint32_be` length (`1..2048`) |
| `recoveryEnvelopeLen` bytes | `recoveryEnvelope` | `RecoveryEnvelope.encode()` (`AEGR`). Outer version, vault ID, and security mode must match inner envelope. |
| `4` bytes | `manifestCiphertextLen` | `uint32_be` length (`1..33554432`) |
| `manifestCiphertextLen` bytes | `manifestCiphertext` | `XChaCha20Poly1305` ciphertext encrypted under `backupManifestKey` with length-prefixed AD (`purpose = "backup-manifest"`, `formatVersion`, `vaultId`, `securityMode`, empty `objectId`, `hasArgon2 = 0x00`). |
| Variable | `objectCiphertexts` | Raw ciphertext bytes for each manifest entry, concatenated in exact manifest order without re-encryption or decryption. Each entry length equals `ciphertextLengthBytes` from the authenticated manifest. |

No bytes may follow the final object ciphertext. Any trailing data causes parsing and verification to fail closed.

### Encrypted Manifest Plaintext (`AVBM`)

| Offset / Size | Field | Description |
| --- | --- | --- |
| `4` bytes | Magic | ASCII `"AVBM"` (`0x41 0x56 0x42 0x4D`) |
| `4` bytes | Format version | `uint32_be` (`1`) |
| `8` bytes | `createdAtEpochMs` | `int64_be` UTC epoch milliseconds when the backup was created |
| `8` bytes | `indexRevision` | `int64_be` monotonic vault index counter at backup time (`>= 0`) |
| `4` bytes | `itemCount` | `uint32_be` (`0..100000`) |

Manifest format versions `2` and `3` add the same folder list and per-item fields as index versions 2 and 3 (Section 11), under the same "only when used" rule.

Followed by `itemCount` consecutive item records:

| Size | Field | Description |
| --- | --- | --- |
| `4` bytes + `16` bytes | `objectId` | Length-prefixed raw 16-byte object ID (duplicates rejected) |
| `4` bytes + `1..256` bytes | `wrappedDek` | Length-prefixed wrapped DEK (`XChaCha20Poly1305`) |
| `4` bytes + `0..1024` bytes | `name` | Length-prefixed strict UTF-8 display name (never used as a filesystem path) |
| `1` byte | `type` | `0x01` document, `0x02` image, `0x03` note, `0x04` video (unknown values rejected; older app versions cannot open a backup containing a video) |
| `4` bytes + `0..256` bytes | `mimeType` | Length-prefixed strict UTF-8 MIME type |
| `8` bytes | `plaintextSizeBytes` | `int64_be` (`>= 0`) |
| `8` bytes | `createdAtEpochMs` | `int64_be` |
| `8` bytes | `updatedAtEpochMs` | `int64_be` |
| `8` bytes | `ciphertextLengthBytes` | `int64_be` (`0..67108864`), must match `expectedStreamCiphertextLength(plaintextSizeBytes)` |
| `4` bytes + `32` bytes | `ciphertextSha256` | Length-prefixed SHA-256 digest of the raw object ciphertext bytes |

### Strict Verification & Restore Rules

1. **Hostile-input limits**: header `<= 8192` bytes, recovery envelope `<= 2048` bytes, encrypted manifest `<= 33554432` bytes (32 MiB), per-object ciphertext `<= 67108864` bytes (64 MiB), `itemCount <= 100000`.
2. **Path safety**: object files are named exclusively by lowercase hex of the raw 16-byte `objectId`; `name` and `mimeType` are never used as paths.
3. **Uniqueness & completeness**: duplicate `objectId`s, malformed UTF-8, length mismatches, SHA-256 mismatches, failed streaming decryption, and trailing EOF bytes all fail closed.
4. **Post-write backup verification**: after writing a backup via `ACTION_CREATE_DOCUMENT`, the app reopens the URI, validates the header, decrypts the manifest with `backupManifestKey`, checks every object's exact length and SHA-256 hash, and checks EOF before reporting success.
5. **Staged restore**: restore decrypts every object to its verified end and checks every SHA-256 hash inside a sibling staging folder (`vault.staging-<hex>`), writes the new header (new passphrase envelope + recovery envelope) and encrypted index atomically, and renames the staging folder into `filesDir/vault` only as the final step. Existing vaults are never overwritten. On any failure, the staging folder (and any newly created Fortress key) is deleted.
   - Restoring a **Fortress** backup generates a new hardware-backed Keystore key on the target device (verified with both a hardware level check and a random round-trip check) and seals a new nested passphrase envelope. If hardware backing is unavailable or encounters a temporary error, restore fails closed unless the user explicitly confirms downgrading to Standard mode; the dialog also offers retrying. Once the user confirms Standard mode, hardware key steps are skipped so the dialog does not reopen, every object is decrypted in memory, re-encrypted with a fresh random DEK under `STANDARD` (`DEK_WRAP` and `FILE_STREAM` AD), and `recoveryEnvelope`, `passphraseEnvelope`, and `index` are sealed under `STANDARD` without ever writing plaintext to disk.
6. **Freshness disclaimer**: `createdAtEpochMs` records when the backup was created; the app cannot know whether a newer backup exists elsewhere.

### Second copies and rescue (since 1.2.1)

`<vaultDir>/header.copy` and `<vaultDir>/index.copy` hold the same bytes as `header` and `index`. They use the same encryption and add no new key or format. Older app versions ignore them.

- **Writing:** `index` is replaced first, then `index.copy`. For `header`, the copy is deleted first, then `header` is replaced, then the copy is written, so an old passphrase or recovery code never stays usable through it. If a copy cannot be written, it is removed.
- **Header rescue:** an unreadable header is replaced from the copy. If both parse but one part (passphrase or recovery) differs, the part that has just opened the vault is written to both files. A differing recovery part that is not yet proven stops backups until a new recovery code is made.
- **Index rescue:** if `index` fails authentication, `index.copy` is used and written back. An empty file `keep_unlisted` is created first. While it exists, files that are not in the index are never cleaned up, because the copy could be one change behind.
- **Newer versions:** an index, header, or backup with a higher format version is reported as newer. It is never replaced from an index copy.

### Damaged items (since 1.2.1)

Every item is decrypted in memory before a backup is written. Damaged items are named and left out only if the user agrees. A restore can likewise skip damaged items after the user agrees; item lengths come from the authenticated manifest. Trailing bytes are still refused. The backup format is unchanged.

## 13. Last Successful Test-Restore Timestamp (`filesDir/vault/backup_test`)

Stores an 8-byte big-endian UTC epoch millisecond timestamp of the most recent successful **Test restore**, encrypted with `XChaCha20Poly1305` under `backupManifestKey` using length-prefixed AD (`purpose = "small-data"`, `formatVersion`, `vaultId`, `securityMode`, empty `objectId`, `hasArgon2 = 0x00`). Written atomically without using `SharedPreferences`.

## 14. Optional Biometric Envelope (`filesDir/vault/biometric`)

Present only when the user enables optional fingerprint unlock in **Standard** mode. **Never** stored in `vault/header` and **never** included in `.aegisbackup` archives.

Encrypts only the 32-byte **VMK** using a dedicated, non-exportable, hardware-backed Android Keystore `AES-256-GCM` key (`alias = "aegisvault.biometric.v1." + hex(vaultId)`) configured with:

- `setUserAuthenticationRequired(true)`
- `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)`
- `setInvalidatedByBiometricEnrollment(true)`
- `setRandomizedEncryptionRequired(true)` (Keystore generates the 12-byte GCM nonce)
- StrongBox preferred, falling back to TEE; non-hardware-backed keys are deleted and rejected via `KeyInfo`.

Associated data uses the canonical length-prefixed encoding (Section 5) with `purpose = "biometric-envelope"`, `formatVersion = 1`, `vaultId`, `securityMode = "standard"`, empty `objectId`, and `hasArgon2 = 0x00`.

### Binary Layout (`AEGB`)

| Offset / Size | Field | Description |
| --- | --- | --- |
| `4` bytes | Magic | ASCII `"AEGB"` (`0x41 0x45 0x47 0x42`) |
| `4` bytes | Format version | `uint32_be` (`1`) |
| `4` bytes | `vaultIdLen` | `uint32_be` (must equal `16`) |
| `16` bytes | `vaultId` | Raw vault identifier bytes (must match `vault/header`) |
| `1` byte | `securityMode` | `0x01` (`standard` only) |
| `4` bytes | `ivLen` | `uint32_be` (must equal `12`) |
| `12` bytes | `iv` | Android Keystore-generated GCM nonce |
| `4` bytes | `ciphertextLen` | `uint32_be` (must equal `48`: `32B VMK + 16B GCM tag`) |
| `48` bytes | `ciphertext` | AES-256-GCM ciphertext and 128-bit authentication tag |

Written atomically (temp file -> `fsync` -> rename). Strict parsing enforces `MAX_BIOMETRIC_ENVELOPE_FILE_BYTES = 2048`, exact lengths, and rejects any trailing bytes. Both the Keystore key and `vault/biometric` are deleted on disable, key invalidation, passphrase change, recovery passphrase reset, and vault restore.

## 15. Optional Encrypted Usage Timestamps (`<vaultDir>/usage`)

Convenience-only encrypted file storing the last-used UTC epoch millisecond timestamp per item so category screens can sort by **Recently used** without storing metadata in `SharedPreferences`.

- **Encryption**: `XChaCha20Poly1305` under `indexKey` using canonical length-prefixed AD (Section 5) with `purpose = "usage"`, `formatVersion = 1`, `vaultId`, `securityMode`, empty `objectId`, and `hasArgon2 = 0x00`.
- **Backup & lifecycle**: Excluded from `.aegisbackup` archives. Written atomically (`temp -> fsync -> rename`) on a single background daemon thread through `usageLock`. Deleted when a vault or unfinished setup folder is removed. Entries for deleted or superseded object IDs are pruned (note edits move the last-used timestamp to the new object ID, keeping `maxOf(previous, now)`).
- **Fail-soft convenience**: If missing, damaged, truncated, exceeding `MAX_USAGE_FILE_BYTES = 4194304` (4 MiB), or from another vault/purpose, reading returns an empty map without blocking unlock or marking the vault damaged.

### Binary Layout (`AVUS`)

| Offset / Size | Field | Description |
| --- | --- | --- |
| `4` bytes | Magic | ASCII `"AVUS"` (`0x41 0x56 0x55 0x53`) |
| `4` bytes | Format version | `uint32_be` (`1`) |
| `4` bytes | `entryCount` | `uint32_be` (`0..100000`) |

Followed by `entryCount` consecutive records (no names or plaintext titles):

| Size | Field | Description |
| --- | --- | --- |
| `4` bytes | `objectIdLen` | `uint32_be` (must equal `16`) |
| `16` bytes | `objectId` | Raw 16-byte object identifier (duplicates rejected) |
| `8` bytes | `lastUsedEpochMs` | `int64_be` UTC epoch milliseconds (`>= 0`) |

Strict parsing rejects unknown magic, unsupported format version, malformed or duplicate object IDs, negative timestamps, and any trailing unread bytes.

## 16. Encrypted Image Previews (`<vaultDir>/thumbs/<hex-object-id>`)

JPEG previews of at most 256 px, encrypted with `XChaCha20Poly1305` under `indexKey` with length-prefixed AD (`purpose = "thumbnail"`, `vaultId`, `securityMode`, `objectId`). Best effort: a missing or damaged preview is ignored and made again from the verified item. Excluded from `.aegisbackup`; deleted with the item, and orphans are removed on unlock.

## 17. Fortress Visibility File (`filesDir/fortress_visibility`)

Exists only while Fortress is hidden. **It is not part of the encryption.** Layout: magic `"AVHP"` (`4B`), version `0x01`, 16-byte random salt, 32-byte Argon2id v1.3 hash (64 MiB, 3 iterations, 1 lane) of the 4-digit code. Anyone who copies this file can try all 10,000 codes quickly, which reveals the code but opens nothing. Its presence, and the second vault folder, show that a hidden Fortress exists. A missing or damaged file means "not hidden".

## 18. Last Backup Record (`<vaultDir>/backup_record`, since 1.3)

Convenience-only file behind the backup reminder on Home. Written after a complete backup was verified, never after one that left items out. Encrypted like Section 13 (`backupManifestKey`, `purpose = "small-data"`); the magic keeps the two files apart. Excluded from `.aegisbackup`. If it is missing, damaged, or from another vault, the app says that no backup is recorded.

Layout: magic `"AVBR"` (`4B`), backup time in epoch milliseconds (`8B BE`), `count` (`4B BE`), then `count` marks of `8B`. A mark is the first 8 bytes of `SHA-256(objectId || updatedAt (8B BE) || name UTF-8 || 0x00 || folder UTF-8)`. Trailing bytes are refused, and the file is limited to 1 MiB.

## 19. Saved Logins (since 1.4)

A login is an ordinary encrypted note (Section 8) whose MIME type is `application/vnd.aegisvault.login`. The index format is unchanged, so older versions show it as a note. Its UTF-8 text has seven parts split by line breaks: `AegisVault login`, `Username: `, `Password: `, `Website: `, `Login code key: `, `Notes:`, then the notes to the end. The code key is a Base32 secret, or an `otpauth://totp/` link when the settings are not SHA-1, 6 digits and 30 seconds. Codes follow RFC 6238. Text in any other form is shown as plain text and never rewritten.

## 20. Photos Taken While Locked (`<vaultDir>/snap_key` and `<vaultDir>/snaps/`, since 1.4)

Blackbox only, and only after it is turned on inside the unlocked vault. Neither is in `.aegisbackup`.

- `snap_key`: `"AEGS"`, version `0x01`, X25519 public key (`32B`), then the private key encrypted with `XChaCha20Poly1305` under `indexKey` (`purpose = "snap-key"`, empty `objectId`). When opened, the public key must match the private key.
- `snaps/<32 hex characters>`: `"AEGS"`, version `0x01`, HPKE encapsulated key (`32B`), then the ciphertext. HPKE (RFC 9180) base mode with DHKEM(X25519, HKDF-SHA256), HKDF-SHA256 and AES-256-GCM, `info = "AegisVault snap v1"`, and the file name as associated data. The plaintext is the time taken in epoch milliseconds (`8B BE`) followed by the JPEG.
- After an unlock, each photo is saved as an ordinary item, read back and compared, and only then is its inbox file deleted. Anything that fails stays. At most 50 photos wait.
- HPKE base mode does not prove who added a photo. Someone who can write to app storage could add pictures, but cannot read any.

## 21. Split Recovery Code (since 1.4)

Shamir secret sharing, 2 of 3, over GF(256) with the polynomial `0x11B`, applied to the 20-byte recovery secret (Section 9). Nothing is stored. A part is 30 bytes: number `1..3` (`1B`), random set ID (`5B`), share (`20B`), and the first 4 bytes of `SHA-256("AegisVault recovery part v1" || the first 26 bytes)`, written as 48 Crockford Base32 characters. Joining two parts of one set gives the ordinary 36-character code.

## 22. Password-Protected PDF Copies (since 1.4)

Shared copies only, separate from the vault: PDF 2.0 standard security handler, revision 6, AES-256-CBC (ISO 32000-2). The password is 8 to 127 printable ASCII characters, and the owner password is random and thrown away. PDF encryption hides the content but does not prove that a file is unchanged.
