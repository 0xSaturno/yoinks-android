# Yoinks for Android

**yoink any video, image, or gif on Android. paste. yoink. done.**

A native Kotlin + Jetpack Compose Android port faithful to the minimalist terminal UI of [pablostanley/yoinks](https://github.com/pablostanley/yoinks) — 100% on-device with no ads, no popups, and no remote servers.

## Features

* **Faithful Yoinks TUI:** Animated pixel/block-art `YOINKS` logo (flicker-in intro + diagonal shimmer sweep), monospace typography, framed `╭─ Paste a link ───` input with fused `yoink` button, `╭─ Download ───╮` picker, braille spinner, block progress bar, and live `auto` / `light` / `dark` theme cycling (`^t`).
* **On-Device Video & Audio Engine:** Powered by [`youtubedl-android`](https://github.com/junkfood02/youtubedl-android) (`yt-dlp` + bundled Python + `FFmpeg`) supporting YouTube, X/Twitter, Instagram, Threads, TikTok, Reddit, Vimeo, Twitch, and 1,800+ sites. Supports deduplicated MP4 resolutions, `♪ audio only · mp3`, `▣ thumbnail · jpg`, and in-app `yt-dlp` updates.
* **Image & Carousel Downloads (Anonymous):**
  * **Instagram:** Single photos, full multi-slide carousels (`▣ all images (N)` + individual slides), `/share/...` short links, and Reels — works anonymously out of the box, with an optional local-only Instagram WebView session for private posts.
  * **X / Twitter, Reddit, Threads, & Direct Links:** Multi-photo tweets, Reddit galleries, Threads posts, direct image links, and OpenGraph fallback.
* **Smart X / Twitter GIF Conversion + LossyGIF:** Automatically detects Twitter/X GIF posts, converts them on-device via bundled `FFmpeg` (`palettegen` / `paletteuse`, `-loop 0`), and compresses them with natively compiled [`kornelski/giflossy`](https://github.com/kornelski/giflossy) (`-O3 --lossy=20`) into real looping `.gif` files.
* **Android-Native Integration:**
  * **Share Sheet (`ACTION_SEND`):** Share links directly from Instagram, X, YouTube, TikTok, Reddit, or Chrome into Yoinks.
  * **Clipboard auto-detect** & persistent local link history.
  * **MediaStore output:** Images & GIFs save directly to `Pictures/Yoinks/` (immediately visible in Gallery); videos & MP3s save to `Downloads/Yoinks/`.

## Building from Source

### Prerequisites
* JDK 17
* Android SDK Platform 36 (`compileSdk = 36`, `minSdk = 26`)
* Android NDK `28.2.13676358` & CMake `3.31.6` (for building `libgiflossy.so`)

### Build & Test
```bash
./gradlew testDebugUnitTest assembleDebug
```

The built APK is written to:
```text
app/build/outputs/apk/debug/app-debug.apk
```

## Credits & Licenses

* Inspired by [pablostanley/yoinks](https://github.com/pablostanley/yoinks) (MIT License)
* On-device `yt-dlp` + `FFmpeg` powered by [junkfood02/youtubedl-android](https://github.com/junkfood02/youtubedl-android)
* Lossy GIF compression powered by [kornelski/giflossy](https://github.com/kornelski/giflossy) (GPLv2 — see `app/src/main/cpp/giflossy/COPYING`)
