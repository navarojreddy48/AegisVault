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
- `"dek-wrap"`
- `"file-stream"`
- `"index"`
- `"backup-manifest"`
- `"small-data"`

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

## 10. Vault Header (`filesDir/vault/header`)

Written atomically (temp file -> `fsync` -> rename). Contains **no** plaintext secrets, passphrases, or keys:

- Magic: `"AVHD"` (`4B`)
- `formatVersion`: `uint32_be` (`1`)
- `vaultIdLen` (`4B`, must equal `16`) + `vaultId` (`16B`)
- `securityMode`: `1B` (`0x01` = Standard)
- `argon2Version` (`4B`), `memoryKiB` (`4B`), `iterations` (`4B`), `parallelism` (`4B`), `saltLen` (`4B`, must equal `16`), `salt` (`16B`)
- `passphraseEnvelopeLen` (`4B`) + `PassphraseEnvelope.encode()`
- `recoveryEnvelopeLen` (`4B`) + `RecoveryEnvelope.encode()`

Strict parsing enforces `MAX_HEADER_FILE_BYTES = 8192`, rejects unknown versions/modes, rejects out-of-range Argon2 parameters before allocation, rejects trailing bytes, and verifies outer header fields match both inner envelopes.

## 11. Encrypted Vault Index (`filesDir/vault/index`)

Serialized with magic `"AVIX"` (`4B`), `formatVersion` (`4B`), monotonic `revision` (`8B BE`), `itemCount` (`4B BE`, max `100000`), and per-item records (`objectId` 16B, `wrappedDek`, `name` UTF-8, `type` 1B, `mimeType` UTF-8, `plaintextSize`, `createdAt`, `updatedAt`, `ciphertextLength`).

Encrypted as one file with `XChaCha20Poly1305` using `indexKey` and length-prefixed AD (`purpose = "index"`, `vaultId`, `securityMode`). Written atomically (temp file -> `fsync` -> rename). Ciphertext object files live under `filesDir/vault/objects/<hex-object-id>`.

