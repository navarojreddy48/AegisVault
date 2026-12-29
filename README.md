<p align="center">
  <img src="app/src/main/res/drawable-nodpi/aegis_logo.webp" width="140" alt="AegisVault shield logo">
</p>

<h1 align="center">AegisVault</h1>

<p align="center">
  An offline, encrypted vault for notes, photos, documents and videos on Android.
</p>

<p align="center">
  <a href="https://github.com/navarojreddy48/AegisVault/releases/latest/download/AegisVault.apk"><b>Download the APK</b></a>
  · Android 11 or newer · 66 MB
</p>

## About

AegisVault is a private place on your phone for the things you don't want anyone else to open: ID documents, financial papers, personal photos, videos and notes. Everything you add is encrypted before it's saved, and it's unlocked only when you open the vault.

The app works fully offline. It has no account, no cloud, no ads and no tracking, and it doesn't ask for internet access. Your files stay on your phone unless you export, share or back them up yourself.

You can keep everyday files in **Blackbox**, which opens with a passphrase or your fingerprint. For your most sensitive files there's **Fortress**, which also needs a key held inside your phone's security hardware. Copying the Fortress files to another device isn't enough to open them, even with the passphrase.

If you lose your phone, an encrypted backup and your recovery code bring your files back on a new one. Nobody else can reset or open your vault, including the developer.

## Install

1. On your phone, download [AegisVault.apk](https://github.com/navarojreddy48/AegisVault/releases/latest/download/AegisVault.apk) and open it.
2. If Android asks, allow installs from your browser. You can turn this off again afterwards.
3. Create a vault and write its recovery code on paper.

Updates aren't automatic. Get new versions from the [releases page](https://github.com/navarojreddy48/AegisVault/releases) and install them over the old one to keep your vaults. Each release lists the file's SHA-256, so you can check your download.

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
- **Images (including HEIC), PDFs, text files and videos** up to 50 MB each, opened inside the app
- **Saved logins** with a password generator, 6-digit login codes that work offline and can be added by scanning a QR code, and copied text that clears after 30 seconds
- **Camera scan** straight into the vault, as photos or one PDF, with crop and rotate
- **Photo grid**, and swiping from one photo to the next
- **Folders, favourites, pinned items, sorting** and encrypted image previews
- **Trash** that keeps deleted items until you delete them for good
- **Vault health check** that opens every file to make sure it can still be read
- **Share to AegisVault** from other apps, and share single items out after confirming
- **Photos without unlocking**: if you turn it on, take photos straight into Blackbox while it's locked. Nobody can see them until you unlock.
- **Show only one item** when you hand someone your phone. Leaving it locks the vault.
- **Print**, or **share as a PDF with a password**
- **Hide details** on a photo with solid boxes and add text across it, then share only that copy
- **Remove originals** from the phone after import, once the vault copy is checked
- **Move items** between the two vaults
- **Encrypted backups** that open only with the recovery code, with a test restore and a reminder inside the app
- **Split recovery code**: three parts for three people, and any two of them make the code
- **Passphrase suggestions** of five random words
- **Auto-lock** with a short warning, blocked screenshots and a growing delay after wrong passphrases

## How it protects your files

| Purpose | Method |
|---|---|
| Turning a passphrase into a key | Argon2id |
| Keys, file list and backup details | XChaCha20-Poly1305 |
| Files and notes | AES-GCM-HKDF streaming, with a new random key for each file and each note save |
| Separate keys for separate jobs | HKDF-HMAC-SHA256 |
| Photos taken while locked | HPKE with X25519 and AES-256-GCM |
| Fortress and fingerprint keys | AES-256-GCM in the Android Keystore, hardware-backed |

The encryption comes from [Google Tink](https://github.com/tink-crypto/tink-java) and [Bouncy Castle](https://www.bouncycastle.org/). Changes to encrypted files are detected, and damaged files are refused. QR codes are read on the phone with [ZXing](https://github.com/zxing/zxing).

## What it can't protect against

- A hacked or rooted phone, or malware running while a vault is open
- A weak or reused passphrase, especially for Blackbox
- Someone replacing the whole vault with an older copy of it
- Copies outside the vault, such as the original photo in your gallery or a file you exported, printed or shared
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
