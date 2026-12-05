# True-bitperfect Android

A standalone, local-first Android music player for listeners who care about
the actual signal path. The app uses a strict direct-USB engine and does not
silently fall back to Android's standard audio mixer.

## Project

- Native Android, Kotlin 2.1, Jetpack Compose
- AndroidX Media3 ExoPlayer and MediaSession
- Direct USB audio through usbdac 0.2.6 and usbdac-media3 0.2.6
- Min SDK 29, compile SDK 36, target SDK 35 (required by the published
  usbdac and Media3 AAR metadata)
- No web assets, React, Node, or npm build steps

## Build

Open this folder directly in Android Studio, or run:

```sh
./gradlew assembleDebug
```

The Gradle wrapper is pinned to 8.11.1. CI uses Temurin JDK 21. The Android
Gradle Plugin 8.7.3 and Kotlin 2.2.10 versions are declared in the root
`build.gradle.kts`.

The two usbdac AARs are included under `app/libs/`, so a normal local build
does not need GitHub Packages credentials or a Rust/NDK toolchain. They are
GPL-3.0-only; their license and notice are under `third_party/usbdac/`.

`app/build.gradle.kts` validates both local AARs as ZIP/AAR files with an
`AndroidManifest.xml` and `classes.jar`. If either is missing or invalid, it
falls back to the official Maven artifacts:

- `dev.usbdac:usbdac:0.2.6`
- `dev.usbdac:usbdac-media3:0.2.6`

That fallback uses `https://maven.pkg.github.com/johnneerdael/usbdac` with
`GITHUB_ACTOR` and `GITHUB_TOKEN` (or the same variables in CI).

## Strict output policy

Strict direct permits exact integer PCM formats and lossless container
widening, such as 16-bit samples left-justified in a 24-bit USB word with zero
low bits. It stops on sample-rate conversion, bit-depth reduction, channel
conversion, float output, dither, DSP, software gain, or unavailable direct
USB.

## CI

The workflow in `.github/workflows/android-ci.yml` runs `assembleDebug` and
uploads the debug APK. For the workflow to be discovered by GitHub, this
folder must be the repository root (or its contents must be at the repository
root).

## Verification status

This project is a test-stage player, not a universal compatibility claim.
Each phone/DAC/firmware combination needs exact-format playback,
recovery, long-session stability, and transport-integrity evidence before it
is listed as supported.
