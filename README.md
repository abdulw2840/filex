<p align="center"><img src="docs/screenshots/github-banner.png" width="100%"></p>

<h1 align="center">filex</h1>
<p align="center"><b>Total control over every file.</b></p>

<p align="center">
  <a href="https://github.com/abdulw2840/filex/releases/latest"><b>⬇ Download the latest APK</b></a> ·
  <a href="https://t.me/AGitLord">Updates & support on Telegram</a>
</p>

## About

filex is a file manager for people who want their whole phone within reach. With root or Shizuku it opens every folder Android hides; without them it is still a fast, modern single- or dual-pane file manager.

Around that core it brings the tools you would normally install separately: an encrypted vault, a cloud drive built on your own Telegram account, a document reader, PDF and media studios, a multi-connection downloader, LocalSend sharing, a storage cleaner and an app manager that can switch off the trackers inside your apps. Everything runs on your phone; nothing is uploaded anywhere unless you send it.

Built with Kotlin, Jetpack Compose and Material 3 Expressive, with colours taken from your wallpaper.

## Screenshots

<p align="center">
  <img src="docs/screenshots/01.png" width="24%"> <img src="docs/screenshots/02.png" width="24%">
  <img src="docs/screenshots/03.png" width="24%"> <img src="docs/screenshots/04.png" width="24%">
</p>
<p align="center">
  <img src="docs/screenshots/05.png" width="24%"> <img src="docs/screenshots/06.png" width="24%">
  <img src="docs/screenshots/07.png" width="24%"> <img src="docs/screenshots/08.png" width="24%">
</p>
<p align="center">
  <img src="docs/screenshots/09.png" width="24%"> <img src="docs/screenshots/10.png" width="24%">
  <img src="docs/screenshots/11.png" width="24%"> <img src="docs/screenshots/12.png" width="24%">
</p>
<p align="center">
  <img src="docs/screenshots/13.png" width="24%"> <img src="docs/screenshots/14.png" width="24%">
  <img src="docs/screenshots/15.png" width="24%"> <img src="docs/screenshots/16.png" width="24%">
</p>
<p align="center">
  <img src="docs/screenshots/17.png" width="24%">
</p>

## Features

### 📂 File management
- Single or dual pane, switchable in one tap
- Copy, move, rename, delete with progress, pause and conflict handling
- Batch rename with templates: `{P}` name, `{S}` extension, `{T}` date, `{N}` / `{zN}` counters, `{AN}` `{AP}` `{AV}` `{AC}` APK details
- Recycle bin, bookmarks, search, sorting and thumbnails for photos and videos
- Shows up in Android's own file picker, so other apps can open files through filex

### 🔓 Root & Shizuku
- Access any restricted folder: `Android/data`, `Android/obb`, `/data`, `/system`, on internal storage, SD cards and USB
- Root and Shizuku are used only where a task needs them
- Permissions granted automatically when root or Shizuku is available
- Built-in terminal with tabs, a root shell and extra keys (Esc, Tab, Ctrl, Alt, arrows)

### 🗜 Archives
- Browse ZIP, RAR and 7z without extracting
- Open Android ROM `payload.bin`, even inside a ROM zip, and copy out partition images

### ☁ TeleDrive
- Your Telegram account becomes a private cloud drive
- Real folders you can move and rename
- Files up to 2 GB each (4 GB with Telegram Premium)
- Share from any app straight into TeleDrive, with retry for interrupted uploads

### 🔐 Vault
- AES-256-GCM encryption; file and folder names are encrypted too
- PIN strengthened with 210,000 rounds of PBKDF2-SHA256
- Optional Hardened mode that locks the vault to the phone's security chip
- Hidden from the menu: long-press "filex" in the side menu to open it

### 📄 Documents
- PDF viewer
- Word, Excel and PowerPoint (DOCX, XLSX, PPTX), OpenDocument and RTF
- EPUB reader that remembers your place
- Markdown, CSV tables, text editor

### 🎨 Studio
- **PDF tools:** merge, split, organise pages, sign, watermark, page numbers, compress, grayscale
- **Media tools:** resize and convert images, remove location or all photo metadata (keeps the date), compress and trim videos, extract audio, convert audio to MP3 or M4A
- Voice recorder
- QR studio with colours, shapes, logos, PNG and SVG export
- Everything you make is saved in `Internal storage/FileX`

### ⚡ Transfer
- FileX Downloader: up to 16 connections per file, pause and resume
- Built-in browser with an ad and tracker blocker that hands downloads to the downloader
- LocalSend built in, compatible with the official LocalSend app

### 🧹 Storage
- Storage analyzer with a visual breakdown by file type
- Cleaner for app caches, junk files, empty folders and leftovers of removed apps
- Finds duplicates and large files for review

### 🛡 Apps & privacy
- App manager: freeze, hide, export, uninstall, clear cache or data, change an app's Android ID
- Detects and blocks tracker SDKs inside apps, with one-tap restore
- Private DNS presets (Cloudflare, Quad9, AdGuard, Mullvad…) and saved Wi-Fi passwords

## Requirements

Android 8.0 or newer. Root or Shizuku are optional: they unlock restricted folders and advanced app controls.

## Build

Built in GitHub Actions (`testDebugUnitTest assembleRelease`); the signed APK is attached to every [release](https://github.com/abdulw2840/filex/releases).
