<p align="center">
  <img src="app/src/main/res/drawable-nodpi/aegis_logo.webp" width="140" alt="AegisVault shield logo">
</p>

<h1 align="center">AegisVault</h1>

<p align="center">
  An offline, encrypted vault for notes, photos, documents and videos on Android.
</p>

> [!WARNING]
> **AegisVault is a test version.** No independent security expert has audited it. Please don't use it for real or sensitive files yet.

AegisVault keeps private files encrypted on your phone. It has no account, no cloud and no ads, and it doesn't ask for internet access.

## Two vaults

You can create one or both. Each has its own passphrase, recovery code, files and backups, and only one is open at a time.

| | Blackbox | Fortress |
|---|---|---|
| **Good for** | Everyday private files | Your most sensitive files |
| **Unlocks with** | Passphrase, or fingerprint if you turn it on | Passphrase **and** a key held in the phone's security hardware |
| **If the vault files are copied** | A strong passphrase protects them | They can't be opened with the passphrase alone |
| **Can be hidden in the app** | No | Yes, behind a 4-digit code |

The recovery code opens either vault without its passphrase, so keep it on paper and away from the phone.

## Features

- **Notes** with autosave, and search inside note text
- **Images, PDFs, text files and videos** up to 50 MB each, opened inside the app
- **Camera scan** straight into the vault, as photos or one PDF
- **Folders, favourites, sorting** and encrypted image previews
- **Trash** that keeps deleted items for 30 days
- **Share to AegisVault** from other apps, and share single items out after confirming
- **Move items** between the two vaults
- **Encrypted backups** that open only with the recovery code, with a test restore
- **Auto-lock**, blocked screenshots and a growing delay after wrong passphrases

## How it protects your files

| Purpose | Method |
|---|---|
| Turning a passphrase into a key | Argon2id |
| Keys, file list and backup details | XChaCha20-Poly1305 |
| Files and notes | AES-GCM-HKDF streaming, with a new random key for each file and each note save |
| Separate keys for separate jobs | HKDF-HMAC-SHA256 |
| Fortress and fingerprint keys | AES-256-GCM in the Android Keystore, hardware-backed |

The encryption comes from [Google Tink](https://github.com/tink-crypto/tink-java) and [Bouncy Castle](https://www.bouncycastle.org/). Changes to encrypted files are detected, and damaged files are refused.

## What it can't protect against

- A hacked or rooted phone, or malware running while a vault is open
- A weak or reused passphrase, especially for Blackbox
- Someone replacing the whole vault with an older copy of it
- Copies outside the vault, such as the original photo in your gallery or a file you exported or shared
- Losing both your passphrase and your recovery code. Nobody can reset a vault.

Uninstalling the app or clearing its data deletes your vaults, so keep a backup somewhere else.

## More detail

- [SECURITY_STATUS.md](SECURITY_STATUS.md): what is protected, what isn't, and known limits
- [CRYPTO_FORMAT.md](CRYPTO_FORMAT.md): how encrypted data is stored
- [SECURITY_RULES.md](SECURITY_RULES.md): rules that every code change must follow

## Build it yourself

You need JDK 17 or newer and the Android SDK with platform 37. The app runs on Android 11 (API 30) or newer.

Run the tests:

```sh
sh gradlew :app:testDebugUnitTest
```

To build a debug APK, first create a debug key in the project folder. Git ignores it.

```sh
keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"
sh gradlew :app:assembleDebug
```

On Windows, run these commands in Git Bash. An APK you build yourself has a different signature, so it can't update an existing AegisVault install.

AegisVault is written in Kotlin with Jetpack Compose.

## Reporting a problem

For ordinary bugs, open an issue with your phone model, your Android version and what you tapped. Never post a passphrase, recovery code or backup file.
