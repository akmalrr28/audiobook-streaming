# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

- **Primary user:** The author, listening to personal DRM-free `.m4b` audiobooks on an Android phone with limited internal storage and inconsistent mobile data (such as commuting on KRL trains).
- **Secondary users:** Friends and GitHub users installing the distributed Android APK to stream their own DRM-free `.m4b` audiobooks from standard WebDAV servers (such as Koofr, Nextcloud, or compatible providers).

## Product Purpose

Stream DRM-free `.m4b` audiobooks directly over WebDAV without downloading entire multi-hundred-megabyte files onto the phone. Success means fast initial playback and seeking via HTTP Range requests, resilient playback across brief cellular drops, automatic chapter navigation directly from `.m4b` files (or sidecar JSON), reliable local progress resume across sessions, and strictly bounded disk cache usage.

## Positioning

A lightweight, privacy-respecting Android WebDAV audiobook player built specifically for low-storage phones and spotty mobile connections: streams `.m4b` files on demand with a capped LRU disk cache (`100–200 MB`), long forward buffering, automatic reconnection, and on-device embedded chapter parsing—without requiring a dedicated media server like Audiobookshelf or Plex, and without storing full audiobooks locally.

## Operating Context

- **Source storage:** Personal WebDAV folders (Koofr, Nextcloud, or other standard WebDAV servers supporting `PROPFIND` depth `1` and HTTP `Range` `206` requests), authenticated via Basic Auth / App Passwords.
- **Media format:** DRM-free `.m4b` audiobooks (often several hundred megabytes each), with chapters embedded inside the `.m4b` container (Nero `chpl` or QuickTime chapter tracks) and optional `<basename>.chapters.json` sidecar files in the same folder.
- **Listening environments:** Daily mobile listening and commuting over unstable cellular networks, background playback with the screen off, and control via Android media notifications, lock screen, and Bluetooth headsets.
- **Distribution:** Direct Android APK sharing to friends and via GitHub (no Play Store billing or multi-user cloud backend).

## Capabilities and Constraints

- **Confirmed v1 capabilities in codebase:**
  - WebDAV folder browser (`PROPFIND` depth `1`, filtered to folders and `.m4b` files).
  - On-demand `.m4b` streaming via Media3 `ExoPlayer` + `OkHttpDataSource` (HTTP/1.1 shared connection pool, HTTP Range `206`), capped internal LRU `SimpleCache` (`100–200 MB`, default `150 MB`), manual cache clearing, and live transfer/buffer status.
  - Long forward buffer (`3–4` minutes, capped at `8 MB` RAM) with exponential-backoff reconnection for transient network drops.
  - Automatic on-device embedded `.m4b` chapter extraction (Nero `chpl` and QuickTime chapter tracks) with `.chapters.json` sidecar priority when present, chapter list picker, previous/next chapter controls, and chapter-scoped seeker timeline.
  - Local playback progress and per-book playback speed (`0.75x–3.0x` in `0.05x` steps, pitch-preserving) persisted in Room with automatic 5-second rewind on resume.
  - Background `MediaSessionService` (`mediaPlayback` foreground service) with notification, lock-screen, Bluetooth headset controls, audio focus handling, and auto-pause on headphone disconnect.
  - AES-256-GCM encryption via Android Keystore for stored WebDAV passwords; credentials and `Authorization` headers must never be hardcoded or logged.
  - Optional PC companion script (`tools/prepare_book.py`) for generating `.chapters.json`, `+faststart` remuxing, or optional audio compression.
- **Technical constraints:**
  - Android native (`minSdk 26`, `targetSdk 36`, Kotlin, Jetpack Compose, Media3).
  - DRM-free `.m4b` only; no DRM playback, no Play Store billing, no multi-user sync server.
  - Must remain respectful of low storage and modest device hardware (verified on physical `realme 5i` / `RMX2030`, Android 10 / API 29).
- **Explicitly undecided / open product items:**
  - **Final app name:** Undecided (`Audiobook Streamer` in `app/src/main/res/values/strings.xml` is a working placeholder).
  - **OS test coverage:** Android 13+ runtime notification permission (`POST_NOTIFICATIONS`) and Android 14+ `mediaPlayback` foreground service behavior are declared in code/manifest but not yet tested on physical Android 13/14+ hardware.

## Brand Commitments

- **App name:** Not yet finalized (placeholder: `Audiobook Streamer`).
- **UI language:** Full English only—no Indonesian copy in user-facing UI.
- **Voice & terminology:** Natural, approachable, and non-stiff English using standard everyday audiobook and media terms wherever established terms exist (e.g., *Library*, *Player*, *Settings*, *Chapters*, *Playback speed*, *Cache*, *Buffer*, *Resume*).

## Evidence on Hand

- Working Android codebase in `app/` (`com.example.audiobookstreamer`) with 36 passing JVM unit tests across 15 test suites and verified debug APK runs on physical `realme 5i` (Android 10 / API 29) streaming real `.m4b` books from Koofr WebDAV.
- Project specification in `audiobook_app_pipeline_id.md`, build/usage documentation in `README.md`, and optional PC prep utility in `tools/prepare_book.py`.
- **Absences not to fabricate:** No finalized brand logo, custom app icon suite, marketing copy, user testimonials, Play Store listing assets, or external user benchmarks exist yet.

## Product Principles

1. **Stream light, store little:** Keep disk usage strictly bounded and rely on HTTP Range streaming so large audiobooks play reliably on storage-constrained phones.
2. **Stay resilient on shaky networks:** Buffer ahead generously within safe memory limits and recover gracefully from brief cellular dropouts without interrupting the listener's place.
3. **Zero-prep by default, standard WebDAV first:** Work out of the box with ordinary DRM-free `.m4b` files on standard WebDAV servers (Koofr, Nextcloud, etc.) without requiring a companion server or PC preprocessing.
4. **Clear, natural English with familiar media terms:** Keep every label, status, and control in casual, unambiguous English using standard audiobook conventions.
5. **Respect privacy and local control:** Keep credentials encrypted locally on-device, never log secrets, and keep progress and cache management transparent and under the user's control.
