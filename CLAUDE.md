# Onebox

A deliberately simple Android mail app: add accounts, one unified inbox, a hamburger menu of each account's folders, instant push over IMAP IDLE. Package `app.onebox`. Design follows Firsthand's glass style (`ui/Glass.kt`: Haze blur + AGSL rim light).

- **Keep `README.md` up to date** when features, permissions, settings or the release process change.
- Mail engine: `mail/Imap.kt` (blocking JavaMail wrappers), `mail/Mail.kt` (state: accounts, unified inbox, folders, actions). Push: `push/IdleConnection.kt` (one thread per account in IMAP IDLE, NOOP keep-alive every 9 min, reconnect with backoff), held by the foreground `push/PushService.kt`. A keep-alive wake only resyncs if the server reported news (count change or message events) or an hour has passed (`data/SyncRules.kt`, `IdleWake`); `Watchdog` (WorkManager, 15 min) restarts it or polls if Android refuses.
- Notifications only for unread INBOX mail with a UID above the account's `Baseline` (so first sync and reconnects don't re-notify).
- Accounts sign in with app passwords (no Google OAuth). Provider presets and the in-app guides are in `data/Providers.kt`. Passwords are AES-GCM encrypted with an Android Keystore key (`data/Store.kt`); `allowBackup` is off because the key can't be restored on another phone.
- The unified inbox is always the main screen (per-account inboxes are extra, in the drawer). It must always show which account a message belongs to when there is more than one account: in the grouped list (default) a coloured dot + the account's tag by the time; in cards, the colour stripe + `AccountTag`.
- The Android SDK can't be downloaded in the cloud container, so the app builds only in CI. `data/*.kt` (except `Store.kt`) and `mail/Imap.kt` are plain JVM code and can be compiled/tested off-device.
- Releases come from the *Build APK* workflow (`workflow_dispatch`, tick `release`). versionName = `0.1.<run number>`, versionCode = run number. Signing secrets: `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Never rotate the key: Android refuses updates signed with a different one.
- **Never add `REQUEST_INSTALL_PACKAGES` or any code that installs APKs.** Google Play Protect flags it (learned on Firsthand). Updates open the APK link in the browser. CI fails the build if it appears.
- Develop on `main`.
