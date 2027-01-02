<div align="center">

<img src="docs/banner.svg" alt="Onebox: one inbox for all your mail">

<br>

A deliberately small Android mail app: add your accounts, and everything lands in a single unified inbox, the moment it arrives.

[![Latest release](https://img.shields.io/github/v/release/manor7777/onebox?style=for-the-badge&color=3E6D8A&label=release)](https://github.com/manor7777/onebox/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/manor7777/onebox/build.yml?style=for-the-badge&label=build)](https://github.com/manor7777/onebox/actions/workflows/build.yml)
[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#install)
[![Licence](https://img.shields.io/badge/licence-GPL--3.0-3E6D8A?style=for-the-badge)](LICENSE)

[**Download**](https://github.com/manor7777/onebox/releases/latest) · [Features](#features) · [Sign in](#signing-in-app-passwords) · [How push works](#how-push-works) · [Build](#building-and-releasing)

<br>

<img src="docs/inbox-light.jpg" width="300" alt="The unified inbox, grouped by day, in the light theme">
&nbsp;&nbsp;
<img src="docs/inbox-dark.jpg" width="300" alt="The unified inbox in the dark theme">

<sub>Drawn by the app itself with sample mail. Light and dark themes, plus pure black.</sub>

</div>

---

## Why Onebox

- **One inbox, every account.** No switching between mailboxes. Each message shows which account it came to.
- **Instant, not every 15 minutes.** A live IMAP IDLE connection per account, so mail arrives in seconds.
- **No Google sign-in needed.** Works with app passwords, so there is no verified cloud project and no account to give permission to.
- **Fast to open.** Lists and the newest messages are cached on the phone, so what you see is there straight away, even offline.
- **Beautiful and calm.** The flat, matte house style of Foyer and Larder, with light, dark and pure black themes.

## Features

<table>
<tr>
<td width="50%" valign="top">

### 📥 Unified inbox
Every account's INBOX merged, newest first, grouped under *Today*, *Yesterday* and weekdays like Apple Mail. With more than one account, each message carries a coloured dot and the account's name (the nickname you chose, e.g. *Work*). Each account's own inbox is one tap away in the menu. The **unread filter** at the bottom left (like iOS Mail's) shows only unread mail in any list and reads *Unread · 4* while on; mail you open stays put until you turn it off, and mail you swipe to read leaves at once (with Undo).

</td>
<td width="50%" valign="top">

### ⚡ Instant push
A connection to each mail server stays open (IMAP `IDLE`), so the server tells Onebox the moment mail arrives. It reconnects by itself after network changes and keeps going through reboots.

</td>
</tr>
<tr>
<td valign="top">

### 🔔 Gmail-style notifications
High-priority alerts with sound, vibration and a pop-up, also while the app is open. Sender picture, subject and preview, with **Mark as read**, **Archive** and an inline **Reply** that sends straight from the notification (as background work, so it still goes out if you leave it a moment). A login code gets a **Copy** button instead of Reply (and one in the message list for a day, and in the message). Several mails bundle into one summary. The lock screen only shows "New email".

</td>
<td valign="top">

### 🍔 Menu with folders
A flat side menu: the unified **Inbox**, a unified **Archive** (see *Gmail* below for how that works there), a unified **Spam** (every account's Spam or Junk folder, with *Not spam*), then one line per account. Tap an account to open its Inbox, Sent, Drafts, Starred, All mail / Archive, Trash and your own labels. The menu remembers what you opened. **Drafts** joins the top of the menu whenever there is unsent mail.

</td>
</tr>
<tr>
<td valign="top">

### 👆 Swipes that mean it
Choose what each direction does: mark read/unread, archive, delete or nothing. A swipe only acts past 40% of the row, with a haptic tick and a growing icon. Quick flicks do nothing, and letting go early springs back. Archiving and deleting can be **undone** for five seconds, and **Move to inbox** on a message brings it back later.

</td>
<td valign="top">

### 🗂️ Offline cache
Lists show instantly, then refresh quietly. The newest 10 messages per account are stored first, then up to 10 / 25 / 50 / 100 / 200 (your choice) in the background. Text read for list previews (also in other folders and Spam) is kept too, so opening a message is instant and works offline. A message that fails to download is left for an hour before it is tried again. Attachments are listed (name and size) but only downloaded when you open or save one.

</td>
</tr>
<tr>
<td valign="top">

### 🔎 Search
In the unified inbox and in every folder. Matches on the phone show as you type; **Search** also asks the mail servers, so old mail is found without being stored. *Archive* looks through archived mail, *All mail* through archived and sent mail too.

</td>
<td valign="top">

### 📶 Made for bad connections
Archive, delete, star and read or unread show at once and are saved on the phone until the server has been told, even if you close the app, also from a notification. What you write is saved as you go: close it, lose the connection or turn the phone, and it is in **Drafts** (on this phone only).

</td>
</tr>
<tr>
<td valign="top">

### 📭 Unsubscribe
Newsletters that say how to leave them get an **Unsubscribe** button. After you confirm, Onebox asks the sender's server or sends the unsubscribe email for you; where neither is offered it opens the list's web page. Never shown in spam.

</td>
<td valign="top">

### 🤫 Less noise
Tap a sender in a message to make them **quiet** (their mail arrives without a notification), to do so only for **some subjects** (*Maintenance in progress*, but not *You logged in*), or to **archive everything** they have in your inbox, with Undo. Mail from an address that never wrote before is marked *New sender*, which helps to spot fakes.

</td>
</tr>
<tr>
<td valign="top" colspan="2">

### ✍️ Address suggestions
Type two letters in *To* or *Cc* to pick from people in your mail, those you wrote to first. Worked out on the phone, without the contacts permission.

</td>
</tr>
<tr>
<td valign="top">

### 🌗 Mail that follows your theme
Mail made for a desktop is fitted to the phone at a readable size. Emails are darkened in dark mode, with *Original colours* to see one as sent. Remote images are blocked until you tap **Show images**, which then offers **Always from sender** (review or remove those under *Settings → Images → Allowed senders*). A master switch loads everything, with a tracking warning. Invisible tracking images are taken out and counted (*3 trackers blocked*), also when you show the images.

</td>
<td valign="top">

### 🎨 House style
Matte surfaces, hairlines and spaced capitals, faintly tinted by one accent. Pick from 13 accents or follow your wallpaper, square or soft corners, and light, dark or black. Mail shows *Grouped* or as *Cards* in four row sizes (*Comfortable*, *Default*, *Compact*, *Minimal*) with a live preview. Pull the page down to refresh, as in Foyer: it uncovers the wordmark and then says how many are new.

</td>
</tr>
</table>

Also: attachments (attach files when composing, open or save them from any message, also in Sent), rich-text mail (bold, italic, underline, strikethrough, lists and links in a toolbar; sent as HTML with a plain-text copy), mail wider than the screen is scaled to fit (pinch to zoom), reply, reply all, forward, compose (with `mailto:` links), star, mark unread, delete, pull to refresh, per-account nicknames and colours, in-app update check.

## Works with

| Provider | Sign-in | Notes |
|---|---|---|
| **Gmail** | App password | Gmail has no archive folder, so archiving takes mail out of the inbox and gives it the label *Archive* (made the first time). It is in *All Mail* as ever. Mail archived in the Gmail app has no label and is only in *All Mail*. Gmail files sent mail itself |
| **iCloud Mail** | App password | |
| **Yahoo** | App password | |
| **Fastmail** | App password | |
| **AOL** | App password | |
| **Any IMAP / SMTP server** | Password | Server settings are guessed from the address, or enter your own |
| Outlook.com / Hotmail | Password | Microsoft has switched off password sign-in for most accounts, so these may not work. Outlook.com and Microsoft 365 file sent mail themselves |

Onebox needs a server that offers IMAP. Servers without `IDLE` still work and are checked every 2 minutes. After sending, Onebox saves a copy in your *Sent* folder, except on servers that do that themselves (Gmail, Outlook.com / Microsoft 365), so nothing shows up twice.

## Signing in: app passwords

Onebox does not offer "Sign in with Google". That needs a verified Google Cloud project, so Onebox uses an **app password** instead: a separate password just for Onebox, which you can revoke at any time. The *Add account* screen walks you through it for your provider, with a button that opens its app-password page.

<details>
<summary><b>Gmail, step by step</b></summary>

1. On your phone open **Settings → Google → Manage your Google Account → Security** and turn on **2-Step Verification**.
2. Open <https://myaccount.google.com/apppasswords> (or search "App passwords" in Manage your Google Account).
3. Name it *Onebox* and tap **Create**.
4. Copy the 16-letter password and paste it into Onebox. Spaces don't matter.

Work or school Google accounts may have app passwords disabled by their admin.

</details>

Passwords are encrypted with a key held in the Android Keystore and never leave the phone. App backup is off for the same reason.

## How push works

```mermaid
flowchart LR
    A[Mail server] -- "IMAP IDLE: new mail!" --> B(Onebox push service)
    B -- "reads the new headers" --> C[Unified inbox]
    B -- "posts" --> D[Notification: Mark read · Archive · Reply]
    B -. "NOOP every 9 min" .-> A
```

For each account Onebox opens the INBOX and sends IMAP `IDLE`. The server answers the moment mail arrives; Onebox reads the new headers, posts a notification, and idles again. Every 9 minutes it sends a `NOOP` to keep the connection alive through mobile networks; that wake-up only re-reads the inbox if the server reported something (new, removed or re-flagged mail), plus a full check once an hour, so a quiet inbox costs almost no battery. A dropped connection or a network change (Wi-Fi ↔ mobile) reconnects straight away, and failures retry with backoff.

Android only lets an app keep connections open from a **foreground service**, which must show a notification. Onebox keeps it as quiet as possible: a silent, minimised channel called *Push service* with no status-bar icon, not marked ongoing (so on Android 14+ you can swipe it away) and never re-posted. **Settings → Instant mail → Hide the "Instant mail" notification** opens that channel's settings; turn it off and the notification disappears while the service keeps running.

For reliable push, set **Settings → Apps → Onebox → Battery → Unrestricted** (Onebox's Settings screen links there). If push is turned off, or Android won't let the service run, Onebox checks for mail about every 15 minutes instead.

## Privacy and permissions

- No analytics, no tracking, no accounts with us. Onebox only talks to your own mail servers (and GitHub, if you tap *Check for updates*).
- Remote content is blocked by default: JavaScript is always off, and a content policy stops emails fetching styles, fonts, frames or images from the web until you tap **Show images**. Links only open when you tap them, and only web and mail links.
- Cached mail lives in the app's private storage (readable only by Onebox, but not separately encrypted; your passwords are, with a Keystore key). Nothing is saved to your gallery or backups.
- Replies go to the sender's `Reply-To` address when there is one, and keep the conversation threaded. **Reply all** leaves out your own address.

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Talk to your mail servers; reconnect when the network changes |
| `POST_NOTIFICATIONS` | New-mail notifications |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keep the IMAP IDLE push connection open |
| `RECEIVE_BOOT_COMPLETED` | Start push again after a reboot or an update |

No install permission: updates open the APK in your browser and Android's own installer does the rest.

## Install

1. Download the APK from the [**latest release**](https://github.com/manor7777/onebox/releases/latest) and open it.
2. Add an account (you'll need an [app password](#signing-in-app-passwords)).
3. Later, **Settings → Check for updates** finds new versions. Every release is signed with the same key, so updates install over the old one and keep your accounts.

Requires Android 12 or newer.

## Building and releasing

- Every push runs the *Build APK* workflow. On `main` and on manual runs: unit tests, then a release APK signed with the release key, uploaded as an artifact. Other branches only run the tests and a compile check, and never see the signing secrets. Every run also keeps pictures of each screen (the *screens* artifact), drawn with made-up mail. Without the signing secrets it only checks that the code compiles and publishes nothing: there are never debug-signed APKs, so every APK installs over the last one.
- A *Smoke test* workflow launches the app on an emulator in light and dark mode and fails on a crash.
- To publish a release: **Actions → Build APK → Run workflow**, tick **release**. Version = `0.1.<run number>`.
- Signing uses the repository secrets `KEYSTORE_B64` (base64 of the `.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. Keep a backup of the keystore: Android only accepts updates signed with the same key.
- Locally: `./gradlew assembleDebug` (needs the Android SDK).

## Built with

Kotlin · Jetpack Compose · Material 3 · [JavaMail for Android](https://github.com/eclipse-ee4j/javamail) · WorkManager · kotlinx.serialization

## Licence

GPL-3.0, like Firsthand. Uses JavaMail for Android (EPL-2.0 / GPL-2.0 with Classpath Exception) and the [Inter](https://github.com/rsms/inter) typeface (SIL Open Font License 1.1).
