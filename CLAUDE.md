# filex rule book

Rules for anyone (human or AI) working on filex. They come from real misses; follow them every time.

## 1. Reference apps: match them exactly
- When the owner names an app as the model ("like MT Manager", "like AB Download Manager", "like IronFox"),
  match it **exactly, down to how it works inside**, not just how it looks. Study its source when it's public.
- Check the licence before copying code: Apache-2.0 / MIT → port with credit in a comment and the commit;
  GPL → do not copy, re-implement from the behaviour.
- Never port a reference app's security mistakes (e.g. unsanitised `intent://` handling).

## 2. filex is a ROOT file manager (MT Manager is the bar)
- With root on, **every** folder must open, including the ones Android hides from apps:
  `/storage`, `/storage/emulated`, `/storage/self`, `Android/data` and `Android/obb` on internal storage
  **and on SD cards / USB drives**, `/data`, `/system`, `/mnt`, and all their subfolders.
- Where Android hides a folder, read it at its real location through root
  (`/data/media/<user>/…` for internal storage, `/mnt/media_rw/<id>/…` for SD/USB), but show the normal path.
- Any "access denied" from the normal way must be retried through root before an error is shown.
- Files root writes into another app's folder get that folder's owner, group and SELinux label.
- Without root, **Shizuku** is the fallback for the same folders (it's weaker: no `/data/data`, no system folders).
  Root always takes priority when both are available.
- **Root and Shizuku are used where they're needed, like MT Manager, not everywhere.** Normal files, tools and
  viewers use the plain, fast way. Root or Shizuku step in only for what Android blocks: hidden folders,
  `Android/data` / `Android/obb`, system folders, protected actions. A file only root/Shizuku can read is
  previewed through them (thumbnails via `ui/common/FsImage.kt`, big videos read in pieces); tools and viewers
  that need a real file work on a short-lived copy in cache, like MT Manager.
- **Capability order, everywhere:** use the plain way where it works; otherwise root; otherwise Shizuku; and only
  without both ask the user (system permission screen / prompt, or open Android's own screen for the action).
  Never ask for a permission root/Shizuku can grant (`core/apps/AutoGrant.kt`), and never leave a dead greyed-out
  button when a normal-user fallback exists. Use `RootShell.privileged()` (root or Shizuku), not `available()`
  (root only), unless the feature truly needs root (`/data/data`, `/data/system`: Android ID, saved Wi-Fi passwords).
- Think a feature through for storage kinds (internal, SD card, USB) and for archives, but don't force root into things that work without it.
- The side menu shows **ROOT** or **SHIZUKU** as plain text under "filex" (no coloured chip) when one is in use.
- Root shell commands that use `exit`, `cd` or `umask` must run in a sub-shell `( … )`: filex shares one root shell.

## 3. Never lose user data
- Write to a temporary file first, swap it in only when complete (`FileSystem.replace`); never delete the
  original before the new one is safely written. Partial outputs of failed or cancelled jobs are removed.
- Folder walks and deletes never follow symbolic links (`util/FileTrees.kt`).
- filex's own private files are never handed to other apps (`util/Intents.isPrivate` / `pointsToPrivate`).
- Don't treat `Android/media` as junk: apps keep the user's photos there on purpose.
- Sizes: never store a placeholder ("unlimited", -1) as a real size; `Format.size` copes with unknown/huge values.

## 4. Design language
- Plain, simple wording in the UI. No cut-off text anywhere.
- Shared components in `ui/common`: `FxCard`, `FxLabel`, `FxSwitchRow`, `OptionGrid` / `OptionButton`,
  `BalancedGrid`, `GridAction`, `IconOption`, `ToolTile`. Don't invent one-off card or button styles.
- Even button grids, no ragged gaps: 2 per row; 3 buttons = two on top, one wide below.
  In 3-per-row grids no tick (labels must fit on one line).
- Cards: 24 dp corners, `surfaceContainerLow`; screens: 16 dp sides, 12 dp gaps.
- Long work always shows progress or a loading indicator; Cancel must really stop it.

## 5. Every action shows an honest result
- Every button gives visible feedback where the user is looking: on the row or inside the dialog or panel that started it. A snackbar behind a bottom sheet is invisible: don't use one there.
- Say what really happened, with numbers where it helps: "Freed 54.20 MB", "It wasn't running", "Deleted 3 of 5".
- Never report success without checking. No `; true` that hides a failed command. Measure before and after, or verify the result (folder empty, file gone).
- Count only what really happened (freed totals, "done" counts).
- When nothing can open a link or screen, say so (`Intents.start`); never fail silently.
- Labels must match reality: if a feature needs real root, say "Needs root", not "root or Shizuku".

## 6. Process
- Build through GitHub Actions (`testDebugUnitTest assembleRelease`); the APK artifact is `filex-apk`.
- Never commit keystores, passwords or `keystore.properties`.
- Report honestly what was tested and what wasn't.
