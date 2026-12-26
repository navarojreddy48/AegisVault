# AegisVault Security Rules

Re-read this file before every code, dependency, resource, or configuration change.

1. No `INTERNET` permission, Firebase, Gemini, analytics, ads, or crash-reporting SDK.
2. Never invent cryptography. Use only Google Tink, Bouncy Castle, and Android Keystore, and only inside the package `com.aegisvault.app.crypto`.
3. Never write plaintext content, file names, passphrases, or keys to disk, logs, `SharedPreferences`, saved instance state, cache, or temp files.
4. Never log exceptions that might contain user data. Show generic error messages.
5. Fail closed. If authentication, parsing, or a required factor fails, stop. Never fall back to a weaker mode.
6. No mock data, stubs, TODOs, or simulated security. If something cannot be done, say so and stop.
7. Never claim in the UI that the device is safe or that the app is unhackable.
8. Never weaken or delete a check to make a build or test pass.
9. Dual-vault storage uses two fixed folders (`filesDir/vault` and `filesDir/vault2`) holding at most one `STANDARD` vault ("Blackbox") and one `HARDWARE_BOUND` vault ("Fortress"). Never move, rename, or overwrite an existing vault folder, never store vault lists/names/last-used vault in `SharedPreferences`, and always derive vault type from `SecurityMode` in the vault header.
10. Keep at most one active `VaultSession` at a time. The only exception is moving items between vaults: `moveItemsToVault` may hold a second session, opened with the target vault's own passphrase, that is never shown on screen and is locked as soon as the move ends. Switching vaults must fully lock the open vault first. Every repository operation taking a session must fail before reading or writing if the session's vault ID or security mode differs from that repository's header, and background/picker results must cancel if the originating session ended.
11. Keep separate wrong-passphrase delay trackers per vault; switching vaults or screens must never reset a delay.
12. Before any Android Keystore operation during restore, compare the backup's vault ID with every installed vault and refuse if one matches regardless of type or folder. Never convert a Fortress backup to Standard when a Standard vault already exists.
13. Fortress may be hidden from the vault list only when its owner turns that on inside Fortress. The 4-digit code only makes Fortress visible; it must never open a vault, act as a key, or replace the passphrase or hardware key. A wrong code must look like any wrong passphrase and count toward the delay. Fortress is hidden again on every ordinary lock, in the background, and after process death. Never claim that hiding protects against someone who examines the phone's storage. If the visibility file is missing or damaged, show Fortress. The vault chooser must state that its list is visible to anyone who opens the app. Never check whether the second vault's passphrase matches the first vault's passphrase.
14. Sharing hands over one fully verified item from memory for at most 5 minutes through a non-exported, read-only `ContentProvider` (`ShareGrantStore` / `SharedItemProvider`). This is the only case in which plaintext may stay in memory after the vault locks; keys may never stay in memory after lock. No plaintext may be written to disk, cache, temp files, or `FileProvider`, and grants must be wiped on expiry, screen off, unlock, replacement, launch failure, or when the user taps "Stop sharing".
15. `CAMERA` is used only while the scan screen is open. Pictures come from CameraX's in-memory callback, are never written to storage or the gallery, and are wiped when saved, discarded, or locked.
16. Content sent by other apps is untrusted. Accept only `content://` addresses that do not belong to this app, limit their number and size, and save only after the user unlocks a vault and confirms.
17. Image previews are stored only encrypted, are never included in backups, and are removed with their item. Items in Trash stay encrypted and are deleted for good after 30 days.
18. Every window that can show vault content or accept a passphrase must be hidden from autofill and content capture services and protected from overlays (`WindowSecurityPolicy`, and `protectDialogWindow` for dialogs). `HIDE_OVERLAY_WINDOWS` is used only for this.
