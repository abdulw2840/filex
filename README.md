# filex

Dual-pane Android file manager (MT Manager–style layout, with a single-pane toggle).
Kotlin + Jetpack Compose + Material 3 Expressive. Built phase by phase.

## Architecture

```
core/fs     FileSystem interface (small primitives) + LocalFileSystem, types, storage roots
core/ops    OperationManager (copy/move/delete engine), OperationService (keeps process alive)
data        SettingsRepository (DataStore)
ui/browser  PaneController (one pane's state) · BrowserViewModel · composables
AppGraph    hand-written DI: every backend is wired here
```

New storage backends (root via libsu, Shizuku, archives, TeleDrive) implement `FileSystem`;
the operation engine and UI work with them unchanged.

## Roadmap

- [x] Phase 1 — core file manager: dual/single pane, copy/move/delete with conflicts & progress,
      rename, new file/folder, properties, share/open, filter, sort, bookmarks, thumbnails
- [ ] Phase 2 — root browsing (libsu), archives (zip/7z/rar via commons-compress / zip4j / junrar)
- [ ] Phase 3 — text editor, built-in image/audio/video (media3) viewers
- [ ] Phase 4 — app manager (freeze, clear data, uninstall system apps, extract APK), APK/APKS/APKM installer
- [ ] Phase 5 — PDF tools, QR generator, storage cleaner
- [ ] Phase 6 — LocalSend, TeleDrive

## Build

CI (GitHub Actions) builds a signed release APK on every push to `main` — see the *Actions* tab.
