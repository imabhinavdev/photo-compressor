# Photo Compressor for desktop

A Compose Multiplatform app that compresses photos and videos on your own computer. It is a separate Gradle build,
so nothing here affects the Android app or its releases. The compression rules are compiled from the Android sources
(see `syncShared` in `build.gradle.kts`).

- Photos: Skia, which comes with Compose. HEIC goes through `sips` on a Mac. On Windows FFmpeg reads it and the result is a JPEG.
- Videos: a small LGPL build of FFmpeg that uses the encoder built into the system (VideoToolbox on a Mac, Media Foundation on Windows).

## Build on a Mac

```sh
cd desktop
./scripts/build-ffmpeg.sh   # once
./gradlew run                   # start the app
./gradlew test                  # tests, plus pictures of each screen in build/screens
./gradlew packageDmg            # installer in build/compose/binaries/main/dmg
```

The FFmpeg script and the installer cover the kind of Mac they are built on (Apple silicon or Intel).

## Windows and Intel Macs

`.github/workflows/desktop.yml` tests and builds every installer on GitHub and keeps them as downloads of that run.
It never publishes anything.

## Releasing

Publish desktop versions under tags such as `desktop-v1.0.0`, and **never mark them as the latest release**: the
Android app looks for its own updates there. Linux isn't supported yet.
