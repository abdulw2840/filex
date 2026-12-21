# Compress feature: redesign plan (owner request 2026-12-21)

Reference app named by the owner: **ZipXtract** (github.com/WirelessAlien/ZipXtract), licence **GPL-3.0**.
Rule book §1: GPL → **re-implement from scratch, never copy its code or strings.** Take only the idea of the feature set.

## What ZipXtract offers when creating archives (from its README; ideas only)
- Formats: ZIP, 7z, TAR (with several compression types)
- Password protection for ZIP and 7z
- Split ZIP for sharing big files
- Default output folder = the source's folder, changeable in settings
- Select with long-press / tap icons; "Open with" / "Share" extracts to a default folder

## What filex has today
- `ui/browser/Dialogs.kt` CompressDialog (one long dialog), `BrowserViewModel.compressWith(...)`
- Engines: `OperationManager.compress` (ZIP via zip4j, optional AES), `ArchiveWriter.tar` (tar, .gz/.xz/.bz2/.lz4), `SevenZipWriter` (7z, LZMA2/COPY, **no encryption**), `ArchiveWriter.splitZip` / `splitFile`
- Levels: `ZipLevel` (Fastest … Smallest, Store)
- Tests: `ArchiveRoundTripTest`, `ArchiveAuditTest`, `OpsAuditTest` (must keep passing)

## Goals
1. One clear screen (bottom sheet or full-screen page, App-manager style: hero card + icon tiles), not one long dialog.
2. One engine entry point: `ArchiveJob(sources, dest, format, level, password, encryptNames, splitBytes, options)` → a single `suspend fun create(job, ctx)` that picks zip4j / commons-compress / 7z.
3. Everything verifiable: each option has a round-trip test.

## Proposed screen (top to bottom)
1. **Hero card:** "Compress 12 items · 340 MB" (count and size computed in the background) + estimated result size (rough, by file types; honest "about").
2. **Format tiles** (ActionTiles): ZIP · 7z · TAR.GZ · TAR.XZ · TAR.BZ2 · TAR.LZ4 · TAR. Each with a one-line hint (e.g. "Opens everywhere", "Smallest", "Fast").
3. **Name** field (validated, `.ext` shown as suffix, never empty; unique-name suggestion).
4. **Compression level:** slider/segmented with live hint (Store · Fast · Balanced · Maximum · Smallest) from `ZipLevel`.
5. **Protection** card (only for formats that support it): password + repeat, show/hide, strength hint; ZIP = AES-256; 7z: needs an encrypting 7z writer (commons-compress cannot write encrypted 7z: decide: sevenzipjbinding or hide the option and say so). "Encrypt file names" for 7z only.
6. **Split** card: off / 100 MB / 650 MB / 1 GB / 2 GB / custom (≥ 1 MB); ZIP split via zip4j; other formats: "split afterwards" via `splitFile` (clearly named "Cut into parts").
7. **Options** (switches): each item as its own archive · skip hidden files · don't recompress already-compressed files (`ZipLevel.isPrecompressed`) · delete originals afterwards (recycle bin when possible, only after a clean finish: already enforced by `TaskWatch` in BrowserViewModel).
8. **Save to:** folder row (default = source folder, or `FileX/` per Outputs) + "Change".
9. Big **Compress** button with the final file name; progress shows in the normal task dialog/notification.

## Rules for the implementation
- Honest results, no cut-off text, 24 dp cards, shared `ui/common` components (`HeroCard`, `ActionTiles`, `FxCard`).
- Data safety: temp file then swap (already in writers); never overwrite an existing archive; never compress a folder into itself (`OperationManager.compress` guard).
- No names of other apps in user-facing text.
- Free-space and FAT32 4 GB checks before starting (show a clear message).
- Keep old function names working until the new screen replaces `CompressDialog`; then delete dead code.

## Test plan (CI runs them)
- Round trip for every format × level (exists) + password (ZIP) + split + "each item separately" + skip hidden + precompressed stored.
- Name validation, existing-name refusal, destination inside source refused.
- UI logic (what is enabled when) as pure functions with unit tests.

## Open decision for the owner
7z with a password: either add an encrypting 7z library (adds ~MBs, GPL/LGPL licence check needed) or offer 7z without encryption and ZIP-AES for protected archives. Default recommendation: ZIP-AES only for now, state it in the screen.
