# Onebox

A deliberately simple Android mail app: add accounts, one unified inbox, a hamburger menu of each account's folders, instant push over IMAP IDLE. Package `app.onebox`. The look is the owner's flat "Maison" house style, shared with Foyer and Larder: matte surfaces, hairlines, spaced capitals, Inter, one accent. No glass, blur or gradients.

- **Keep `README.md` up to date** when features, permissions, settings or the release process change.
- Every colour comes from `ui/Palette.kt` (via `MaterialTheme.colorScheme`), and shared parts from `ui/Kit.kt`. Use those, not Material's own buttons and chips, and take corners from `MaterialTheme.shapes`. The only other colours are the accounts' own and the push status dots.
- Accessibility: WCAG AA contrast (`PaletteTest`), touch targets of at least 44 dp, labels on icon-only buttons, and layouts that survive large text.
- `ScreensTest` draws each screen to `app/build/screens`. CI uploads them as *screens*, and on branches also prints them into the log (`tools/log_pictures.py`). Look at them after any visible change, in light and dark.
- Mail engine: `mail/Imap.kt` (blocking JavaMail wrappers), `mail/Mail.kt` (state: accounts, unified inbox, folders, actions). Push: `push/IdleConnection.kt` (one thread per account in IMAP IDLE, NOOP keep-alive every 9 min, reconnect with backoff), held by the foreground `push/PushService.kt`. A keep-alive wake only resyncs if the server reported news (count change or message events) or an hour has passed (`data/SyncRules.kt`, `IdleWake`); `Watchdog` (WorkManager, 15 min) restarts it or polls if Android refuses.
- Actions on mail (archive, delete, star, read...) go through `data/ActionQueue.kt`: shown at once, saved, and carried out by `Mail.carryOut` after the undo time or when the server can be reached (`ActionWorker`). Every list read from a server must pass through `queue.overlay`, or mail just archived comes back.
- Archiving goes to the account's Archive folder, on Gmail to a label of that name (`Folders.archive`), so the unified Archive can show it. Gmail's All mail holds everything: mail goes from there to the inbox with `MailOp.AlsoInbox`, which copies, never with a move.
- Never do network work inside a broadcast receiver, not even with `goAsync()`: it caused "isn't responding" on bad connections.
- Drafts live on the phone only (`data/Drafts.kt`), not in the servers' Drafts folders.
- Notifications only for unread INBOX mail with a UID above the account's `Baseline` (so first sync and reconnects don't re-notify).
- Accounts sign in with app passwords (no Google OAuth). Provider presets and the in-app guides are in `data/Providers.kt`. Passwords are AES-GCM encrypted with an Android Keystore key (`data/Store.kt`); `allowBackup` is off because the key can't be restored on another phone.
- The unified inbox is always the main screen (per-account inboxes are extra, in the drawer). It must always show which account a message belongs to when there is more than one account: in the grouped list (default) a coloured dot + the account's tag by the time; in cards, the colour stripe down the edge + `AccountTag`.
- The Android SDK needs `dl.google.com` allowed in the cloud environment; without it the app builds only in CI. `data/*.kt` (except `Store.kt`) and `mail/Imap.kt` are plain JVM code and can be compiled/tested off-device.
- Releases come from the *Build APK* workflow (`workflow_dispatch`, tick `release`). versionName = `0.1.<run number>`, versionCode = run number. Signing secrets: `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Never rotate the key: Android refuses updates signed with a different one.
- Before every release, rewrite `RELEASE_NOTES.md`: it becomes the release's text. A proper changelog of everything since the last release (not only the last commit), grouped as New / Improved / Fixed, in plain words for the person using the app, never just a link to the commits.
- **Never add `REQUEST_INSTALL_PACKAGES` or any code that installs APKs.** Google Play Protect flags it (learned on Firsthand). Updates open the APK link in the browser. CI fails the build if it appears.
- Develop on `main`.
