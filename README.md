<p align="center">
  <a href="https://github.com/abdulw2840/filex/releases/latest"><img src="docs/readme/hero.svg" width="100%" alt="filex: total control over every file"></a>
</p>

<p align="center">
  <b>The first root file manager with Telegram cloud built in.</b><br>
  Free, open source, no ads, no trackers.
</p>

<p align="center">
  <a href="https://github.com/abdulw2840/filex/releases/latest"><img src="docs/readme/download.svg" width="300" alt="Download the latest filex APK"></a>
  <a href="https://t.me/filexFM"><img src="docs/readme/telegram.svg" width="300" alt="News and support on Telegram: @filexFM"></a><br>
  <a href="https://rookieenough.github.io/Orion-Data/app/?id=filex"><img src="https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png" height="66" alt="Get filex on Orion Store"></a>
</p>

<p align="center">
  <a href="https://github.com/abdulw2840/filex/releases/latest"><img src="https://img.shields.io/github/v/release/abdulw2840/filex?style=flat-square&label=version&labelColor=101B49&color=2C83FF" alt="Latest version"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-35D07F?style=flat-square&labelColor=101B49" alt="Android 8.0 or newer">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-7A4DFF?style=flat-square&labelColor=101B49" alt="GPL-3.0 license"></a>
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

## What's inside

<p align="center">Tap a tile to jump to it.</p>

<p align="center">
  <a href="#files"><img src="docs/readme/files.svg" width="49%" alt="Files: two panes, one move"></a>
  <a href="#root"><img src="docs/readme/root.svg" width="49%" alt="Root: no folder off-limits"></a>
  <a href="#vault"><img src="docs/readme/vault.svg" width="49%" alt="Vault: locked, encrypted, invisible"></a>
  <a href="#teledrive"><img src="docs/readme/teledrive.svg" width="49%" alt="TeleDrive: your Telegram, as a drive"></a>
  <a href="#live-pdf"><img src="docs/readme/pdf.svg" width="49%" alt="Live PDF: write, sign and redact"></a>
  <a href="#studio"><img src="docs/readme/studio.svg" width="49%" alt="Studio: photos, video, audio, QR"></a>
  <a href="#transfer"><img src="docs/readme/transfer.svg" width="49%" alt="Transfer: LocalSend, FTP, downloads"></a>
  <a href="#clean--private"><img src="docs/readme/clean.svg" width="49%" alt="Clean and private: space back, trackers out"></a>
</p>

<p align="center">
  <img src="docs/tour.webp" width="300" alt="filex in motion: quick actions, two panes, movable tools, dark and light"><br>
  <b>filex in motion:</b> quick actions, two panes, tools you arrange, dark and light.
</p>

### Files

Single or dual pane, switched in one tap. With two panes, whatever you copy, move, extract or compress lands in the other one.

<details>
<summary><b>File management</b></summary>

- Copy, move, rename and delete with progress, pause and conflict handling
- Batch rename: replace, add, number or change letters with every new name shown first, or use templates: `{P}` name, `{S}` extension, `{T}` date, `{N}` / `{zN}` counters, `{AN}` `{AP}` `{AV}` `{AC}` APK details
- Recycle bin, bookmarks, sorting and thumbnails for photos and videos
- Search every folder at once, with optional fuzzy search that forgives typos
- Press and hold a file to select it: a small dock has your quick actions (you choose which), and the menu has the rest, sorted: share, LocalSend, TeleDrive, vault, compress, properties, checksum and more tools
- Shows up in Android's own file picker, so other apps can open files through filex

</details>

<details>
<summary><b>Archives</b></summary>

- Create ZIP, 7z and TAR (gz, bz2, xz, lzma, lz4) from one compact pop-up; settings stay folded away until you need them
- 7z through a native 7-Zip engine: levels 0–9, solid mode, threads, password with hidden file names, split parts (`.7z.001`)
- ZIP with AES-256, AES-128 or classic ZIP passwords, and split volumes
- Browse ZIP, RAR, 7z (including split `.7z.001`) and TAR without extracting
- Open Android ROM `payload.bin`, even inside a ROM zip, and copy out partition images
- Written to a temporary file first and swapped in at the end: cancelling never leaves a broken archive, and originals are only deleted after success

</details>

<details>
<summary><b>Everyday</b></summary>

- Light, dark and pure black themes, and a glass theme with see-through cards over your own background picture
- Your color: a preset, your own, or the ones of your wallpaper
- Two top bars and six button bars to choose from, Material 3 Expressive animations you can turn off, and a themed icon
- Tools in the side menu as tiles you move and resize like quick settings, as one even board, or as folding groups
- Updates arrive in the app: once a day it reads the newest version number from GitHub, and downloads and installs a new version only when you tap Update. The daily check can be turned off
- Settings backup to a single file, without vault, saved servers, logins or passwords
- Bug report with device info and the last crash, made on the phone and shared only by you

</details>

### Root

Root and Shizuku open the folders Android hides, and step in only when a task needs them. Without either, filex is still a full file manager.

<details>
<summary><b>What they unlock</b></summary>

- `Android/data`, `Android/obb`, `/data`, `/system`, on internal storage, SD cards and USB
- Permissions granted automatically when root or Shizuku is available
- Built-in terminal with tabs, a root shell and extra keys (Esc, Tab, Ctrl, Alt, arrows)
- App manager actions without prompts, and updates of filex itself that install on their own

</details>

### Vault

Private files leave the gallery and every other app. Long-press "filex" in the side menu to open a hidden vault.

<details>
<summary><b>How it's locked</b></summary>

- AES-256-GCM encryption; file and folder names are encrypted too
- PIN strengthened with 210,000 rounds of PBKDF2-SHA256
- Optional Hardened mode that locks the vault to the phone's security chip
- Locks itself when you leave filex, and wipes what was decrypted for viewing
- An optional recovery question, so a forgotten PIN isn't the end

</details>

### TeleDrive

Your own Telegram account becomes a private cloud drive, with real folders, right next to your local files. No new account, no monthly plan.

<details>
<summary><b>What it does</b></summary>

- Real folders you can move and rename
- Files up to 2 GB each (4 GB with Telegram Premium)
- Keeps files in Saved Messages or in a private channel of your own
- Share from any app straight into TeleDrive, with retry for interrupted uploads

</details>

### Live PDF

One PDF, everything on one screen: read it, work on its pages, or see them all at once. What you see is what gets saved, and the original is never touched.

<details>
<summary><b>Everything you can do to a page</b></summary>

- Hold a page and carry it to the edge: the row moves on, let go where it belongs
- Rotate or remove a page right on the page; add another PDF, pictures or empty pages anywhere
- Write, sign (drawn, typed or cut out of a photo), draw, highlight along the text, pictures, shapes, crop, page numbers, header and footer
- Put page numbers exactly where you want them with a joystick, on all pages or just one
- Watermark every page, or only the ones you choose
- Enhance dim photos and scans: brighten them, clean up the paper, or make them black and white
- Redact areas or words: they're removed from the file for good, not just covered
- Fill in a form by tapping its fields
- Undo every step; unsaved work survives closing the app, and only PDFs from the vault leave nothing behind
- Save as it is, smaller, in black and white, with a password, or as pictures

</details>

### Studio

Documents, photos, video, audio and QR codes, all processed on your phone. Everything you make is saved in `Internal storage/FileX`.

<details>
<summary><b>Documents</b></summary>

- PDF viewer: search, select and copy text, tap links; shows filled-in forms and highlights from other apps
- Word, Excel and PowerPoint (DOCX, XLSX, PPTX), OpenDocument and RTF
- EPUB reader that remembers your place, with text size and light, sepia or dark pages
- Markdown, CSV tables, text editor
- PDF tools: annotate, fill forms, sign, redact, merge, split, organise and insert pages, watermark, page numbers, headers and footers, bookmarks, compare, compress, protect and unlock, PDF to images or text and back

</details>

<details>
<summary><b>Photos, video, audio and QR</b></summary>

- **Images:** resize, convert, fit a file size, crop and rotate, watermark, stitch, remove location or all photo metadata (keeps the date)
- **Video:** trim, crop, compress, filters, watermark, join clips, extract audio
- **Audio:** convert to MP3 or M4A, join, split, fades, volume and normalize, ringtone maker
- **Players:** videos with double tap to jump, speed, sound track and subtitles; music with a queue and a sleep timer
- Voice recorder
- QR studio: scan a code or read one from a picture, use it, edit it and save it again, or design your own with colours, shapes and a logo (PNG and SVG)

</details>

### Transfer

To the phone next to you, to your PC, to your own server, or down from the web.

<details>
<summary><b>LocalSend and downloads</b></summary>

- LocalSend built in, compatible with the official LocalSend app
- Requests reach you on any screen, or as a notification with Accept and Decline
- A device you've exchanged files with has to prove it's the same one next time
- Optional PIN, and it tells you when a device doesn't encrypt
- FileX Downloader: up to 16 connections per file, pause and resume
- Built-in browser with an ad and tracker blocker that hands downloads to the downloader

</details>

<details>
<summary><b>FTP and SFTP</b></summary>

- Open a PC, NAS, web host or another phone over SFTP, FTP or FTPS, like any other folder: copy, move, rename, delete and edit, in either pane
- Log in with a password or a private key; logins are encrypted on the phone and never part of a settings backup
- The identity of an SFTP or FTPS server is checked on every connection; if it changes, filex shows the old and the new one side by side
- An upload that breaks off never replaces a file: the old one stays until the new one is complete
- Share this phone over SFTP or FTP: choose the folder, read-only or full access, and stop it from the notification
- Sharing locks out password guessing, keeps the vault and recycle bin out of reach, and stops before your storage is full
- Add a shared phone by scanning its QR code: address, login and key are filled in, and nothing connects until you say so

</details>

### Clean & private

See what fills your phone, clear what you don't need, and decide what your apps may do.

<details>
<summary><b>Storage</b></summary>

- Storage analyzer with a visual breakdown by file type
- Cleaner for app caches, junk files, empty folders and leftovers of removed apps
- Finds duplicates and large files for review, and always keeps one copy

</details>

<details>
<summary><b>Apps and trackers</b></summary>

- App manager: freeze, hide, export, uninstall, clear cache or data, change an app's Android ID
- Install APK, APKS, APKM and XAPK files, or merge a split app into one APK
- Finds tracker SDKs inside apps and blocks the safe ones or all of them, with one-tap restore
- Private DNS presets (Cloudflare, Quad9, AdGuard, Mullvad…) and saved Wi-Fi passwords

</details>

## Screenshots

<table>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/01-wallpaper.png" width="100%" alt="One pane with a background picture behind the files"><br><sub>Your picture behind your files</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/02-dual-wallpaper.png" width="100%" alt="Two panes side by side over a background picture"><br><sub>Two panes, one move</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/04-single-dark.png" width="100%" alt="One pane in the dark glass theme"><br><sub>Glass theme</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/03-dual-dark.png" width="100%" alt="Two panes in the dark glass theme"><br><sub>Glass theme, dual pane</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/09-light.png" width="100%" alt="One pane in the light theme"><br><sub>Light theme</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/dual-light.webp" width="100%" alt="Two panes in the light theme"><br><sub>Light theme, dual pane</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/05-teledrive.png" width="100%" alt="TeleDrive, choosing where to keep files"><br><sub>TeleDrive: your Telegram as a drive</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/pdf-tools.webp" width="100%" alt="The list of PDF tools"><br><sub>PDF tools, fully offline</sub></td>
</tr>
</table>

<details>
<summary><b>More screenshots</b></summary>

<table>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/menu.webp" width="100%" alt="The side menu"><br><sub>Side menu: storage, cloud and every tool</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/arrange-tools.webp" width="100%" alt="Arranging the tools in the side menu"><br><sub>Move and resize your tools</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/dock.webp" width="100%" alt="Settings of the quick actions dock"><br><sub>Quick actions dock: you pick the buttons</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/root.webp" width="100%" alt="An app data folder next to internal storage"><br><sub>Root: app data next to your files</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/downloader.webp" width="100%" alt="The downloader at work"><br><sub>Downloader: up to 16 connections per file</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/storage-analyzer.webp" width="100%" alt="The storage analyzer"><br><sub>Storage analyzer: see what takes up space</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/vault.webp" width="100%" alt="The vault"><br><sub>Vault: locked with AES-256</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/live-pdf.webp" width="100%" alt="The tools of the live PDF editor"><br><sub>Live PDF: everything for a page, in one place</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/compress.webp" width="100%" alt="The compress window"><br><sub>Compress: every option explained</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/terminal.webp" width="100%" alt="The terminal with two tabs"><br><sub>Terminal with tabs</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/14-share-phone.png" width="100%" alt="LocalSend, ready to receive"><br><sub>LocalSend: receive from phones nearby</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/ftp-servers.webp" width="100%" alt="The page for FTP and SFTP servers"><br><sub>FTP &amp; SFTP: your servers, like folders</sub></td>
</tr>
<tr>
<td align="center" width="50%"><img src="docs/screenshots/look.webp" width="100%" alt="Settings for colors, theme and glass"><br><sub>Colors, themes and glass</sub></td>
<td align="center" width="50%"><img src="docs/screenshots/bars.webp" width="100%" alt="Settings for the bars and the dock"><br><sub>Choose your top bar, button bar and dock</sub></td>
</tr>
</table>

</details>

## Get it

**[Download the APK](https://github.com/abdulw2840/filex/releases/latest)** on Android 8.0 or newer, and open it, or get it from the **[Orion Store](https://rookieenough.github.io/Orion-Data/app/?id=filex)**. Root and Shizuku are optional. From then on filex can update itself.

Every release is signed with the same key. To check a download yourself:

```sh
apksigner verify --print-certs filex-v*.apk
# SHA-256: 66c4e3f33e75fce14bb1ea9e2ae861570d8b67c6e7e0ff13877ce80523713b6c
```

<details>
<summary><b>Build it yourself</b></summary>

filex is written in Kotlin with Jetpack Compose. Releases are built in [GitHub Actions](.github/workflows/build.yml) with:

```sh
./gradlew testDebugUnitTest assembleRelease
```

</details>

## Take part

- **Bugs:** use the [bug report form](https://github.com/abdulw2840/filex/issues/new?template=bug_report.yml), or in the app go to Settings → About → Report a problem
- **Ideas:** [suggest a feature](https://github.com/abdulw2840/filex/issues/new?template=feature_request.yml)
- **Translations:** see [TRANSLATING.md](TRANSLATING.md)
- **Security problems:** report them privately, see [SECURITY.md](SECURITY.md)
- **Questions:** [t.me/filexFM](https://t.me/filexFM)

## Credits

- **[MeowDump (Mona)](https://github.com/MeowDump)**: the Android ID (SSAID) changer in the App manager is based on her module
- **[MP Manager](https://github.com/AbdurazaaqMohammed/MP-Manager)** by AbdurazaaqMohammed: the reference for reading restricted folders through root and for the Wi-Fi & DNS tools
- **[AB Download Manager](https://github.com/amir1376/ab-download-manager)** by amir1376: the reference for the FileX Downloader's multi-connection engine
- **[LocalSend](https://github.com/localsend/localsend)**: the open protocol behind filex's LocalSend sharing
- **[Exodus Privacy](https://exodus-privacy.eu.org)**: the idea of finding trackers by their code signatures
- **[7-Zip](https://www.7-zip.org)** through the [7-Zip-JBinding](https://github.com/WirelessAlien/sevenzipjbinding) Android build by WirelessAlien (LGPL): the engine behind 7z creation

<details>
<summary><b>Open-source libraries</b></summary>

[TDLib](https://github.com/tdlib/td), [libsu](https://github.com/topjohnwu/libsu), [Shizuku](https://github.com/RikkaApps/Shizuku), [Tink](https://github.com/tink-crypto/tink-java), [zip4j](https://github.com/srikanth-lingala/zip4j), [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/), [junrar](https://github.com/junrar/junrar), [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android), [Termux terminal view](https://github.com/termux/termux-app), [Media3](https://github.com/androidx/media), [Apache MINA SSHD](https://mina.apache.org/sshd-project/), [Apache FtpServer](https://mina.apache.org/ftpserver-project/), [Apache Commons Net](https://commons.apache.org/proper/commons-net/), [ZXing](https://github.com/zxing/zxing), [CameraX](https://developer.android.com/media/camera/camerax), [Coil](https://github.com/coil-kt/coil), [MaterialKolor](https://github.com/jordond/MaterialKolor)

</details>

## License

filex is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License v3.0** as published by the Free Software Foundation. Any modified version you distribute must also be released under GPL-3.0, with its full source code. See [LICENSE](LICENSE).

Copyright © 2026 abdulw2840
