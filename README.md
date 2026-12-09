# Onebox

A deliberately simple Android mail app. Add your accounts, and all their mail lands in **one unified inbox**. A hamburger menu holds each account's folders. New mail arrives **instantly** through IMAP IDLE push, not every 15 minutes.

## Features

- **One unified inbox** for every account, newest first. With more than one account, each message has a small bar in its account's colour and a small tag (the nickname you gave the account, e.g. *Work*, or the address), so you can always tell which account it came to. Opened messages and notifications say so too.
- **Hamburger menu** (frosted glass): the unified Inbox, a unified **Spam & junk** (every account's Spam or Junk folder, with a *Not spam* button), then one line per account with a live/connecting dot. Tap an account to open it: its own Inbox, then Sent, Drafts, Starred, All mail / Archive, Spam, Trash and your own labels or folders. Which accounts are open is remembered. Spam & junk is synced quietly in the background (after new mail and every 10 minutes) and never notifies; it shows an unread count.
- **Instant push** over IMAP IDLE: a connection to each server stays open and the server tells Onebox the moment mail arrives. A notification follows within seconds.
- **Gmail-style notifications**, as high-priority alerts (sound, vibration, pop-up), also while Onebox is open: sender picture, subject and preview (expand for more), with **Mark as read**, **Archive** and an inline **Reply** that sends straight from the notification. Several mails bundle into a "3 new messages" summary listing each one; the lock screen shows only "New email" until you unlock.
- Configurable swipes (Settings → Swipe actions): each direction can mark read/unread, archive, delete or do nothing. A swipe only acts once the row is dragged past 40% of its width (you feel a tick and the icon grows); quick flicks do nothing, and letting go early springs it back.
- Read (remote images blocked until you tap *Show images* (which then becomes *Always from sender*; Settings → Images lists those senders and has a master *Always show images* switch with a tracking warning); in dark mode emails are darkened too, with *Original colours* to see one as sent), reply, reply all, forward, compose, archive, delete, star, mark unread. Pull to refresh.
- Works with Gmail, iCloud, Yahoo, Fastmail, AOL and any IMAP/SMTP server.
- Glass design in the style of Firsthand: Material You colours over a soft colour backdrop, frosted headers and buttons, glass panes for messages and settings, iOS-style switches. Light, dark and pure black themes.
- **Offline cache**: the lists (inbox, other folders, Spam & junk) are saved and show instantly on opening, then refresh quietly. The text of the newest messages is stored on the phone too: the newest 10 per account first, then up to the size chosen in Settings → Offline mail (10 / 25 / 50 / 100 / 200, default 50) in the background, so opening a message is instant and works offline. Messages open from the cache and are marked read on the server in the background. Attachments are never downloaded. Stored in the app's private cache folder; *Clear* empties it.
- Message list style (Settings → Message list): *Grouped* (the default, like Apple Mail: a heading per day — Today, Yesterday, weekday — and each day's mail on one glass sheet with hairline dividers, a blue dot for unread, and the account as a small coloured dot and name) or *Cards* (a glass card per message with an account bar and tag). Sizes: *Comfortable* (two-line preview), *Default*, *Compact* (no preview, small pictures) and *Minimal* (one line per message), with a live preview.

## Signing in: app passwords

Onebox does not offer "Sign in with Google". That needs a verified Google Cloud project, so Onebox signs in with an **app password** instead: a separate password just for Onebox, which you can revoke at any time. The *Add account* screen shows step-by-step instructions for your provider on Android, plus a button that opens its app-password page. For Gmail:

1. On your phone open **Settings → Google → Manage your Google Account → Security** and turn on **2-Step Verification**.
2. Open <https://myaccount.google.com/apppasswords> (or search "App passwords" in Manage your Google Account).
3. Name it *Onebox* and tap **Create**.
4. Copy the 16-letter password and paste it into Onebox. Spaces don't matter.

Notes: work or school Google accounts may have app passwords disabled by their admin. Microsoft has switched off password sign-in for most Outlook.com / Hotmail accounts, so those may not work.

Passwords are encrypted with a key held in the Android Keystore and never leave the phone. App backup is off for the same reason.

## How push works

For each account Onebox opens the INBOX and sends IMAP `IDLE`. The server answers the moment mail arrives; Onebox reads the new headers, posts a notification, and idles again. Every 9 minutes it sends a `NOOP` to keep the connection alive through mobile networks. A dropped connection or a network change (Wi-Fi ↔ mobile) reconnects straight away, and failures retry with backoff. Servers without IDLE are checked every 2 minutes.

Android only lets an app keep connections open from a **foreground service**, which must show an ongoing notification. Onebox keeps it as quiet as possible: a silent, minimised channel called *Push service* with no status-bar icon, not marked ongoing (so on Android 14+ you can swipe it away) and never re-posted. Settings → Instant mail → *Hide the "Instant mail" notification* opens that channel's settings; turn it off and the notification disappears while the service keeps running. For reliable push, set **Settings → Apps → Onebox → Battery → Unrestricted** (Onebox's Settings screen links there). If push is turned off, or Android won't let the service run, Onebox checks for mail about every 15 minutes instead.

## Permissions

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Talk to your mail servers; reconnect when the network changes |
| `POST_NOTIFICATIONS` | New-mail notifications |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keep the IMAP IDLE push connection open |
| `RECEIVE_BOOT_COMPLETED` | Start push again after a reboot or an update |

No install permission: updates open the APK in your browser and Android's own installer does the rest.

## Install and update

Download the APK from the [latest release](https://github.com/manor7777/onebox/releases/latest) and open it. Later, **Settings → Check for updates** finds new versions.

## Building and releasing

- Every push runs the *Build APK* workflow: unit tests, then a release APK signed with the release key, uploaded as an artifact. Without the signing secrets it only checks that the code compiles and publishes nothing: there are never debug-signed APKs, so every APK installs over the last one.
- To publish a release: **Actions → Build APK → Run workflow**, tick **release**. Version = `0.1.<run number>`.
- Signing uses the repository secrets `KEYSTORE_B64` (base64 of the `.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. Keep a backup of the keystore: Android only accepts updates signed with the same key.
- Locally: `./gradlew assembleDebug` (needs the Android SDK).

## Licence

GPL-3.0, like Firsthand. Uses JavaMail for Android (EPL-2.0 / GPL-2.0 with Classpath Exception) and Haze (Apache-2.0).
