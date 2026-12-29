# Photo Compressor

A free, private photo and video compressor for Android. It shrinks photos and videos on your phone while keeping as much visual quality as possible. One file or thousands, entirely offline.

No account. No ads. No subscription. No upload. Photos and videos never leave your phone; the only network request is a check on GitHub for a newer version of the app.

Photo access is optional and read-only. It lets the built-in gallery select any number of photos at once. If you don't allow it, the app uses Android's photo picker, which lets you add up to 100 photos per pick.

[![Latest release](https://img.shields.io/github/v/release/imabhinavdev/photo-compressor?label=download)](https://github.com/imabhinavdev/photo-compressor/releases/latest)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/home.webp" alt="Home screen with buttons for one photo, multiple photos and videos" width="200">
  <img src="docs/screenshots/batch.webp" alt="Thirty photos selected, with the recommended settings listed" width="200">
  <img src="docs/screenshots/advanced.webp" alt="The same screen with Advanced settings open" width="200">
  <img src="docs/screenshots/result.webp" alt="Result: 1.9 MB photo compressed to 373.8 KB" width="200">
</p>

<p align="center">
  <img src="docs/screenshots/select.webp" alt="Selecting a whole album in the built-in gallery" width="200">
  <img src="docs/screenshots/video-setup.webp" alt="Two videos ready to compress" width="200">
  <img src="docs/screenshots/progress.webp" alt="Two videos being compressed, with live progress" width="200">
  <img src="docs/screenshots/video-result.webp" alt="Summary: 44.2 MB of videos compressed to 13.4 MB" width="200">
</p>

## Features

- **Single photo or unlimited batches.** Select 100, 1,000 or 5,000 photos at once in the built-in gallery: tap, long-press and drag across a range, or select a whole album. You can also point the app at a whole folder. The app imposes no count limit, daily cap or paid tier.
- **Smart Auto (default).** Each photo is analysed on its own. The app tries lossless optimisation first. When lossy compression helps, it compares candidates with a perceptual quality check (SSIM) and keeps the smallest one that still looks right. If it can't make a photo meaningfully smaller, it skips it and never makes a file bigger.
- **Videos.** Compress one or several videos to MP4: choose High quality, Balanced or Smallest, limit the resolution to 1080p, 720p or 480p, or remove the audio. Uses your phone's own video encoder. The date is kept; the stored location is removed.
- **Presets:** High quality, Balanced and Maximum compression.
- **Manual control:** quality, target file size (KB/MB), percentage reduction, resizing, output format and metadata.
- **Formats:** JPEG, PNG (transparency preserved), static WebP and HEIC/HEIF (where the device supports it). Formats are detected from file content, not the extension.
- **Safe with your originals.** By default results are saved as new copies in a *Compressed Photos* album. Replacing originals is opt-in, needs your explicit consent, and only happens once a verified output exists.
- **Runs in the background.** Long batches keep going when the app is minimised. A notification shows progress and has a Cancel button, and interrupted jobs can be resumed.
- **Honest results.** You see before/after sizes and an accurate savings figure. The app never calls lossy compression lossless.
- Light, dark and system themes.

## Download and install

1. Open the [latest release](https://github.com/imabhinavdev/photo-compressor/releases/latest).
2. On your phone, download the `.apk` file attached to the release (named after the version, such as `PhotoCompressor-v1.0.0.apk`).
3. Open it and allow installing from your browser or file manager when Android asks.

Requires **Android 10 (API 29) or newer**.

## Build from source

Requirements: JDK 17 or newer and the Android SDK (API 36). Android Studio is the easiest way to get both.

```bash
git clone https://github.com/imabhinavdev/photo-compressor.git
cd photo-compressor
./gradlew assembleDebug          # debug APK  -> app/build/outputs/apk/debug/
./gradlew assembleRelease        # release APK -> app/build/outputs/apk/release/
./gradlew testDebugUnitTest      # JVM unit tests
```

Release builds are minified with R8. They are currently signed with the local debug key, so you can install them directly for testing.

## Tech stack

Kotlin and Jetpack Compose (Material 3), WorkManager for background batches, DataStore for settings, AndroidX ExifInterface and HeifWriter for photos, and AndroidX Media3 Transformer for videos. Pure-JVM codec helpers (SSIM, quality search, PNG optimisation, colour quantisation) live in `engine/codec` and are unit-tested without a device.

```
app/src/main/java/app/photocompressor/
├── engine/codec/     # pure Kotlin: format sniffing, SSIM, quality search, PNG optimiser
├── engine/android/   # decoding, encoding, metadata, quality checks on Android
├── engine/video/     # video planning and compression with Media3
├── jobs/             # WorkManager batch worker, job store, notifications
├── storage/          # MediaStore / folder output, replace-original safety
├── settings/         # DataStore-backed preferences
└── ui/               # Compose screens: home, single, batch, video, job progress, settings
```

See [`PROJECT.md`](PROJECT.md) for the product requirements and [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for implementation decisions.

## Automatic releases

Every commit on `master` (or `main`) builds and publishes a release automatically, using git hooks stored in this repository.

| Step | Hook | What happens |
|---|---|---|
| 1 | `pre-commit` | Increases the version in `version.properties` (`VERSION_NAME` patch +1, `VERSION_CODE` +1), builds the release APK, and adds the new version to the commit. **If the build fails, the commit is aborted** and the version is left unchanged. |
| 2 | `post-commit` | Tags the commit with the new version (such as `v1.0.5`), pushes the branch and tag to `origin`, and creates a GitHub Release with the APK attached and auto-generated notes. |

**One-time setup** (per clone):

```bash
scripts/install-hooks.sh      # sets core.hooksPath to .githooks
gh auth login                 # GitHub CLI, needed to publish releases
```

**Everyday use:**

```bash
git commit -m "Improve PNG savings"                 # 1.0.4 -> 1.0.5, build, push, release
BUMP=minor git commit -m "Add WebP lossless mode"   # 1.0.5 -> 1.1.0
BUMP=major git commit -m "New compression engine"   # 1.1.0 -> 2.0.0
SKIP_RELEASE=1 git commit -m "Fix typo in README"   # normal commit: no bump, build or release
```

Notes:

- Commits on other branches, and commits during merges, rebases and cherry-picks, never create releases.
- The APK is built from your **working tree**. If you have unstaged changes, the hook warns you because they will end up in the APK. Commit everything you want, or stash the rest, before committing.
- If pushing or publishing fails (for example, you're offline), the commit is kept. Run `scripts/publish-release.sh` to retry. It is safe to run more than once.
- The version lives in [`version.properties`](version.properties), and `app/build.gradle.kts` reads it from there.

## Contributing

Bug reports, ideas and pull requests are welcome. Please read [CONTRIBUTING.md](CONTRIBUTING.md) first.

## License and credit

Photo Compressor is free and open source under the [Apache License 2.0](LICENSE). You may use, modify, distribute and even sell it, at no cost.

**Credit is required.** If you redistribute this code or anything built from it, you must keep the copyright and license notices and include the attribution in [NOTICE](NOTICE). For example:

> Based on [Photo Compressor](https://github.com/imabhinavdev/photo-compressor) by Abhinav Singh

Copyright © 2026 Abhinav Singh (abhinavas430@gmail.com).
