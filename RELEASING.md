# How filex is built and released

## Rules
- **Never build on the phone.** Every build runs in GitHub Actions (`.github/workflows`).
- **Version = CI run number.** `versionCode = GITHUB_RUN_NUMBER`, `versionName = 0.1.<run number>`. Run 165 → `0.1.165`, `filex-v0.1.165.apk`. Don't edit version numbers by hand.
- **Never commit secrets.** The signing key lives only in repo secrets (`KEYSTORE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). `keystore.properties` and `*.jks` are gitignored. Always sign with the same key, or the APK can't update over earlier ones.
- **No AI / co-author lines in commit messages.** Author: `abdulw2840 <abdulw2840@users.noreply.github.com>`.
- A release is published only when the owner says so.

## Build
1. Commit and push to `main`: the build starts by itself (`./gradlew testDebugUnitTest assembleRelease`).
2. Wait for the run: `gh run watch <id> -R abdulw2840/filex` (or poll `gh run view <id> --json status,conclusion`).
3. The run fails if any unit test or compile step fails: read `gh run view <id> --log-failed` (grep for ` e: ` and `FAILED`).
4. Download: `gh run download <id> -R abdulw2840/filex -D <dir>` → `<dir>/filex-apk/app-release.apk`.
5. Check it: `aapt2 dump badging app-release.apk | head -1` (versionName), `apksigner verify --print-certs app-release.apk` (certificate SHA-256 must start `66c4e3f33e75fce1…`).
6. Copy to `/storage/emulated/0/Download/filex-v0.1.<run>.apk` for the owner.

## Release (public, only when asked)
1. Copy the APK to a file named exactly `filex-v0.1.<run>.apk`.
2. Write the changelog in plain language (see below) to a notes file.
3. `gh release create v0.1.<run> filex-v0.1.<run>.apk -R abdulw2840/filex --title "filex 0.1.<run>" --notes-file notes.md --latest`
4. Check: `gh release list`, and the link `https://github.com/abdulw2840/filex/releases/latest/download/filex-v0.1.<run>.apk` returns 200. If the network drops, the release may be left as a draft with no asset: upload the file and run `gh release edit <tag> --draft=false --latest`.
5. Orion Store and the README badge use the "latest" release: nothing else to update.

## Changelog style
Title `**filex 0.1.<run>**` + "Install over your current version; your data and settings are kept." Then short sections (Fixed, Security, New), each bullet one plain sentence about what the user sees. Mention a known issue or warn on an older release if it has a serious bug (edit the old release notes, don't delete it).

## Pushing a large history
GitHub can time out (HTTP 408) on big pushes: push in chunks via a temporary branch, then move `main`.

## Before publishing
All tests must pass in CI (archive round-trips, copy/move safety, QR SVG…). Ask the owner to use the build on their phone first when core file operations changed.
