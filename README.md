<p align="center"><img src="docs/screenshots/github-banner.png" width="100%"></p>

<h1 align="center">filex</h1>
<p align="center"><b>Total control over every file.</b><br>
The first root file manager with Telegram cloud built in.</p>

<p align="center">
  <a href="https://rookieenough.github.io/Orion-Data/app/?id=filex"><img src="https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png" alt="Get it on Orion Store" height="64"></a>
</p>

<p align="center">
  <a href="https://github.com/abdulw2840/filex/releases/latest"><b>⬇ Download the latest APK</b></a> ·
  <a href="https://t.me/filexFM">Updates & support on Telegram</a>
</p>

<p align="center">
  <img src="docs/fuzzy-search.gif" width="300" alt="Fuzzy search in filex"><br>
  <b>Fuzzy search:</b> finds any file, in every folder, even with typos.
</p>

## About

I made filex because I wanted a file manager that does the things I need, and skips the things I don't use, like the APK tools MT Manager comes with.

I didn't want to install several apps for several tasks: installing APK, APKM and XAPK files, or turning a split APK into a single APK (which MT Manager keeps behind a paywall). I didn't want a separate library of apps for my everyday tasks either.

- **Hiding apps and files:** I used to use Amarok, so I built the vault to do what Amarok does, with real AES-256-GCM encryption.
- **LocalSend and storage cleaner:** two more apps gone from my list.
- **TeleDrive:** cloud storage inside a file manager actually makes sense.
- **Voice recorder:** it doesn't really fit a file manager, but I had a personal reason for it (you can deny the mic permission).
- **Document viewer:** I used to rely on two apps for this, PaperKnife and PaperWren. Now it's built in, right where I manage my files.
- **Fuzzy search:** finds files wherever they are, even with typos. Most helpful for copying files from WhatsApp to another folder like Downloads or Documents.

filex is something to have in place of MT Manager, which is closed source and uses Alibaba services. In a nutshell, it's made for me and for every other tech enthusiast who loves the Android community and open-source apps.

## What filex does

filex is a file manager for people who want their whole phone within reach. With root or Shizuku it opens every folder Android hides; without them it is still a fast, modern single- or dual-pane file manager.

It is the first root file manager with **Telegram cloud built in**: TeleDrive turns your own Telegram account into an unlimited private drive, with real folders, right next to your local files. No new account, no monthly plan.

Around that core it brings the tools you would normally install separately: an encrypted vault, a cloud drive built on your own Telegram account, a document reader, PDF and media studios, FTP and SFTP servers, a multi-connection downloader, LocalSend sharing, a storage cleaner and an app manager that can switch off the trackers inside your apps. Everything runs on your phone; nothing is uploaded anywhere unless you send it.

Built with Kotlin, Jetpack Compose and Material 3 Expressive, with colours taken from your wallpaper.

## Screenshots

<table>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/01-wallpaper.png" width="100%"><br><sub>Your wallpaper behind your files</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/02-dual-wallpaper.png" width="100%"><br><sub>Dual pane, two folders side by side</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/04-single-dark.png" width="100%"><br><sub>Single pane, dark theme</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/03-dual-dark.png" width="100%"><br><sub>Dual pane, dark theme</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/09-light.png" width="100%"><br><sub>Light theme</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/10-menu.png" width="100%"><br><sub>Side menu: storage, TeleDrive and every tool</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/05-teledrive.png" width="100%"><br><sub>TeleDrive: your Telegram account as cloud storage</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/08-pdf-tools.png" width="100%"><br><sub>PDF tools, fully offline</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/13-ftp-servers.png" width="100%"><br><sub>FTP &amp; SFTP: your servers, like folders</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/14-share-phone.png" width="100%"><br><sub>Share this phone with a computer or another phone</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/06-storage-analyzer.png" width="100%"><br><sub>Storage analyzer: see what takes up space</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/07-clean-up.png" width="100%"><br><sub>Clean up caches, junk, empty folders and duplicates</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/11-settings.png" width="100%"><br><sub>Settings: theme, panes and fuzzy search</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/12-settings-more.png" width="100%"><br><sub>Recycle bin, vault lock and backup</sub></td>
</tr>
</table>

## Features

### 📂 File management
- Single or dual pane, switchable in one tap
- Copy, move, rename, delete with progress, pause and conflict handling
- Batch rename with templates: `{P}` name, `{S}` extension, `{T}` date, `{N}` / `{zN}` counters, `{AN}` `{AP}` `{AV}` `{AC}` APK details
- Recycle bin, bookmarks, sorting and thumbnails for photos and videos
- Search every folder at once, with optional fuzzy search that forgives typos
- Long-press an item for a floating quick-action bar: share, LocalSend, compress, properties, copy path, vault, tools
- With two panes, copy, move, extract and compress go to the other pane by default
- Shows up in Android's own file picker, so other apps can open files through filex

### 🔓 Root & Shizuku
- Access any restricted folder: `Android/data`, `Android/obb`, `/data`, `/system`, on internal storage, SD cards and USB
- Root and Shizuku are used only where a task needs them
- Permissions granted automatically when root or Shizuku is available
- Built-in terminal with tabs, a root shell and extra keys (Esc, Tab, Ctrl, Alt, arrows)

### 🗜 Archives
- Create ZIP, 7z and TAR (gz, bz2, xz, lzma, lz4) from one compact pop-up; settings stay folded away until you need them
- 7z through a native 7-Zip engine: levels 0–9, solid mode, threads, password with hidden file names, split parts (`.7z.001`)
- ZIP with AES-256, AES-128 or classic ZIP passwords, and split volumes
- Written to a temporary file first and swapped in at the end: cancelling never leaves a broken archive, and originals are only deleted after success
- Browse ZIP, RAR, 7z (including split `.7z.001`) and TAR without extracting
- Open Android ROM `payload.bin`, even inside a ROM zip, and copy out partition images

### ☁ TeleDrive: Telegram cloud, built in
- The first root file manager with Telegram cloud built in
- Your Telegram account becomes a private cloud drive
- Real folders you can move and rename
- Files up to 2 GB each (4 GB with Telegram Premium)
- Share from any app straight into TeleDrive, with retry for interrupted uploads

### 🖧 FTP & SFTP
- Open a PC, NAS, web host or another phone over SFTP, FTP or FTPS, like any other folder: copy, move, rename, delete and edit, in either pane
- Log in with a password or a private key; logins are encrypted on the phone and never part of a settings backup
- The identity of an SFTP or FTPS server is checked on every connection; if it changes, filex shows the old and the new one side by side
- An upload that breaks off never replaces a file: the old one stays until the new one is complete
- Share this phone over SFTP or FTP: choose the folder, read-only or full access, and stop it from the notification
- Sharing locks out password guessing, keeps the vault and recycle bin out of reach, and stops before your storage is full
- Add a shared phone by scanning its QR code: address, login and key are filled in, and nothing connects until you say so

### 🔐 Vault
- AES-256-GCM encryption; file and folder names are encrypted too
- PIN strengthened with 210,000 rounds of PBKDF2-SHA256
- Optional Hardened mode that locks the vault to the phone's security chip
- Hidden from the menu: long-press "filex" in the side menu to open it

### ✍️ Live PDF editing
- One PDF, everything on one screen: read it, work on its pages, or see all pages at once
- Pages move like on a home screen: hold one, carry it to the edge, the row moves on, let go where it belongs
- Rotate or remove a page right on the page; add another PDF, pictures or empty pages anywhere
- Write, sign (drawn, typed or cut out of a photo), draw, highlight along the text, pictures, shapes, crop, page numbers, header and footer
- Put page numbers exactly where you want them with a joystick, on all pages or just one
- Watermark every page, or only the ones you choose
- Enhance dim photos and scans: brighten them, clean up the paper, or make them black and white
- Redact areas or words: they're removed from the file for good, not just covered
- Fill in a form by tapping its fields
- What you see is what gets saved, and every step can be undone
- Unsaved work survives closing the app; only work on PDFs from the vault leaves nothing behind
- Save as it is, smaller, in black and white, with a password, or as pictures. The original is never touched

### 📄 Documents
- PDF viewer: search, select and copy text, tap links; shows filled-in forms and highlights from other apps
- Word, Excel and PowerPoint (DOCX, XLSX, PPTX), OpenDocument and RTF
- EPUB reader that remembers your place
- Markdown, CSV tables, text editor

### 🎨 Studio
- **PDF tools:** annotate, fill forms, sign, redact, merge, split, organise and insert pages, watermark, page numbers, headers and footers, bookmarks, compare, compress, protect and unlock, PDF to images or text and back
- **Images:** resize, convert, fit a file size, crop and rotate, watermark, stitch, remove location or all photo metadata (keeps the date)
- **Video:** trim, crop, compress, filters, watermark, join clips, extract audio
- **Audio:** convert to MP3 or M4A, join, split, fades, volume and normalize, ringtone maker
- Voice recorder
- QR studio: scan a code or read one from a picture, use it, edit it and save it again, or design your own with colours, shapes and a logo (PNG and SVG)
- Everything you make is saved in `Internal storage/FileX`

### ⚡ Transfer
- FileX Downloader: up to 16 connections per file, pause and resume
- Built-in browser with an ad and tracker blocker that hands downloads to the downloader
- LocalSend built in, compatible with the official LocalSend app
  - Requests reach you on any screen, or as a notification with Accept and Decline
  - A device you've exchanged files with has to prove it's the same one next time
  - Optional PIN, and it tells you when a device doesn't encrypt

### 🧹 Storage
- Storage analyzer with a visual breakdown by file type
- Cleaner for app caches, junk files, empty folders and leftovers of removed apps
- Finds duplicates and large files for review

### 🛡 Apps & privacy
- App manager: freeze, hide, export, uninstall, clear cache or data, change an app's Android ID
- Install APK, APKS, APKM and XAPK files, or merge a split app into one APK
- Detects and blocks tracker SDKs inside apps, with one-tap restore
- Private DNS presets (Cloudflare, Quad9, AdGuard, Mullvad…) and saved Wi-Fi passwords

### ⚙️ Everyday
- Light, dark and pure black themes, your own wallpaper, and Material 3 Expressive animations you can turn off
- Update reminders: once a day filex reads the newest version number from GitHub, nothing else (can be turned off)
- Settings backup to a single file, without vault, saved servers, logins or passwords
- Built-in bug report with device info and the last crash, made on the phone and shared only by you

## Credits

- **[MeowDump (Mona)](https://github.com/MeowDump)**: the Android ID (SSAID) changer in the App manager is based on her module
- **[MP Manager](https://github.com/AbdurazaaqMohammed/MP-Manager)** by AbdurazaaqMohammed: the reference for reading restricted folders through root and for the Wi-Fi & DNS tools
- **[AB Download Manager](https://github.com/amir1376/ab-download-manager)** by amir1376: the reference for the FileX Downloader's multi-connection engine
- **[LocalSend](https://github.com/localsend/localsend)**: the open protocol behind filex's LocalSend sharing
- **[Exodus Privacy](https://exodus-privacy.eu.org)**: the idea of finding trackers by their code signatures
- **[7-Zip](https://www.7-zip.org)** through the [7-Zip-JBinding](https://github.com/WirelessAlien/sevenzipjbinding) Android build by WirelessAlien (LGPL): the engine behind 7z creation
- Built on open-source libraries: [TDLib](https://github.com/tdlib/td), [libsu](https://github.com/topjohnwu/libsu), [Shizuku](https://github.com/RikkaApps/Shizuku), [Tink](https://github.com/tink-crypto/tink-java), [zip4j](https://github.com/srikanth-lingala/zip4j), [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/), [junrar](https://github.com/junrar/junrar), [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android), [Termux terminal view](https://github.com/termux/termux-app), [Media3](https://github.com/androidx/media), [Apache MINA SSHD](https://mina.apache.org/sshd-project/), [Apache FtpServer](https://mina.apache.org/ftpserver-project/), [Apache Commons Net](https://commons.apache.org/proper/commons-net/), [ZXing](https://github.com/zxing/zxing), [CameraX](https://developer.android.com/media/camera/camerax), [Coil](https://github.com/coil-kt/coil), [MaterialKolor](https://github.com/jordond/MaterialKolor)

## Requirements

Android 8.0 or newer. Root or Shizuku are optional: they unlock restricted folders and advanced app controls.

## Build

Built in GitHub Actions (`testDebugUnitTest assembleRelease`); the signed APK is attached to every [release](https://github.com/abdulw2840/filex/releases).

## Contributing

- **Bugs:** use the [bug report form](https://github.com/abdulw2840/filex/issues/new?template=bug_report.yml), or in the app go to Settings → About → Report a problem
- **Ideas:** [suggest a feature](https://github.com/abdulw2840/filex/issues/new?template=feature_request.yml)
- **Translations:** see [TRANSLATING.md](TRANSLATING.md)
- **Security problems:** report them privately, see [SECURITY.md](SECURITY.md)
- **Questions:** [t.me/filexFM](https://t.me/filexFM)

## License

filex is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License v3.0** as published by the Free Software Foundation. Any modified version you distribute must also be released under GPL-3.0, with its full source code. See [LICENSE](LICENSE).

Copyright © 2026 abdulw2840
