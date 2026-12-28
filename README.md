# Audiobook Streamer

Aplikasi native lintas-perangkat (**Android & Windows Desktop**) untuk streaming audiobook **bebas DRM** (`.m4b`, `.m4a`, `.mp4`, `.mp3`) langsung dari server **WebDAV** (Koofr, Nextcloud, NAS, dll.) tanpa mengunduh seluruh file ke penyimpanan lokal.

## Arsitektur Multi-Module JVM

```text
audiobook-streaming/
├── :core     — Pure Kotlin/JVM shared module (WebDAV client & PROPFIND parser, Lazy MP4 Engine,
│               progress sync engine, theme tokens, formatters, storage contracts)
├── :app      — Android native app (Jetpack Compose Material 3, Media3 ExoPlayer, Room DB,
│               Android Keystore AES-256-GCM, MediaSessionService, WorkManager)
└── :desktop  — Windows Desktop app (Compose Desktop, libmpv audio-only engine + loopback
                Lazy MP4 ADTS/Range proxy, SQLite, Windows DPAPI, System Tray, global media keys,
                installer .msi)
```

## Fitur Utama

- **Cloud-Only Lazy MP4 Streaming:** Memutar `.m4b`/`.m4a`/`.mp4` berukuran besar (1+ GB, non-faststart dengan `moov`/`stsz` belasan MB) dalam hitungan detik tanpa mengunduh seluruh `moov` — di Android via `LazyM4bMediaSource` dan di Windows via loopback `/lazy-aac/...` ADTS streamer.
- **Cache Disk Terbatas (`100–200 MB`, default `150 MB`):** LRU cache lokal dengan coalesced 3 MB HTTP/1.1 Range fetch, pembatalan transfer instan saat seek, dan exact-offset seek tanpa membuang prefix blok.
- **Ekstraksi Chapter & Cover Otomatis:** Membaca chapter (Nero `chpl` & QuickTime chapter track) dan cover art tertanam langsung dari metadata `.m4b` tanpa file sidecar.
- **Sinkronisasi Progres Lintas Perangkat (Android ↔ Windows):** Sinkronisasi otomatis melalui `<baseUrl>/.audiobook-streamer/progress-sync.json` berbasis `relativePath` (tahan perbedaan format URL), ETag `If-None-Match`, cooldown 30 detik, serta pemulihan otomatis `HTTP 423 Locked` Koofr.
- **Identitas Visual Seragam:** Tema editorial **Midnight Amber** (dark), **Warm Paper** (light), dan **System** dengan tipografi `Newsreader` + `Plus Jakarta Sans`, 3-layer buffered seeker, kontrol kecepatan `0.75x–3.0x`, dan pause-rewind yang dapat dikonfigurasi.
- **Integrasi Native Desktop (Windows):** System Tray (*minimize to tray* saat memutar), pintasan keyboard (`Space`, `←`/`→`, `Shift+←`/`→`, `↑`/`↓`, `M`, `Ctrl+F`, `Ctrl+,`), tombol media hardware global (Play/Pause, Next, Prev, Stop), dan installer `.msi` dengan dukungan in-place upgrade.
- **Keamanan Kredensial:** Password WebDAV dienkripsi dengan **Android Keystore (AES-256-GCM)** di Android dan **Windows DPAPI** di Windows, serta tidak pernah dicatat di log.

## Download Langsung dari GitHub Releases

Installer terbaru untuk **Android (`.apk`)** dan **Windows Desktop (`.msi`)** selalu tersedia di halaman GitHub Releases:

- **Releases terbaru:** https://github.com/akmalrr28/audiobook-streaming/releases/latest
- **Android:** Unduh `Audiobook-Streamer-v<versi>-android.apk` lalu buka langsung di HP Android untuk memasang aplikasi. Setelah terpasang, pembaruan versi berikutnya otomatis terdeteksi di dalam aplikasi (**Settings → App Updates**) lengkap dengan unduhan langsung & verifikasi SHA-256 tanpa perlu membuka browser.
- **Windows Desktop (x64):** Unduh `Audiobook-Streamer-v<versi>-windows-x64.msi` lalu jalankan untuk memasang aplikasi. Pembaruan versi berikutnya juga dapat diunduh & dipasang langsung dari dalam aplikasi (**Settings → App Updates**).

### Cara Menerbitkan Versi Baru (Otomatis via GitHub Actions)

Workflow [`.github/workflows/release.yml`](.github/workflows/release.yml) mendukung rilis gabungan maupun rilis terpisah per platform:

1. **Push tag versi:**
   ```powershell
   # Rilis Android + Windows Desktop sekaligus
   git tag v1.3.0; git push origin v1.3.0

   # Rilis khusus Android saja (PC Windows tidak akan mendapat notice update)
   git tag android-v1.2.2; git push origin android-v1.2.2

   # Rilis khusus Windows Desktop saja (HP Android tidak akan mendapat notice update)
   git tag desktop-v1.2.2; git push origin desktop-v1.2.2
   ```
2. **Manual dari browser (tanpa terminal):** Buka tab **Actions → Build & Publish Release → Run workflow**, pilih target (`both`, `android`, atau `desktop`) dan isi nomor versi, lalu klik **Run workflow**.

## Prasyarat Build

- **JDK:** 20 (atau 17+, diuji dengan JDK 20)
- **Android SDK:** `platforms;android-37.2`, `build-tools;37.0.0`, dan `platform-tools` (`adb`) — atur lewat `ANDROID_HOME` atau `local.properties` (tidak di-commit).
- **Windows Desktop Native Audio (`libmpv-2.dll`):** Tidak di-commit ke Git (berada di `/desktop/native/` yang di-gitignore). Unduh otomatis sekali lewat:
  ```powershell
  powershell -ExecutionPolicy Bypass -File tools\fetch_libmpv.ps1
  ```

## Perintah Build, Test & Deploy (Windows PowerShell)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-20"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"

# Jalankan seluruh unit test (:core, :desktop, :app)
.\gradlew.bat :core:test :desktop:test :app:testDebugUnitTest

# Build Android Debug APK
.\gradlew.bat :app:assembleDebug

# Jalankan Windows Desktop langsung dari source
.\gradlew.bat :desktop:run

# Kemas Windows Desktop .msi installer
.\gradlew.bat :desktop:packageMsi
```

Output build:
- **Android APK:** `app\build\outputs\apk\debug\app-debug.apk`
- **Windows MSI:** `desktop\build\compose\binaries\main\msi\Audiobook Streamer-<version>.msi`

### Pasang & Jalankan di HP Android via ADB

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n com.example.audiobookstreamer/.MainActivity
```

## Pengaturan WebDAV di Aplikasi

1. Buka **Settings → WebDAV Connection**.
2. Isi **WebDAV Base URL** (contoh Koofr: `https://app.koofr.net/dav/Koofr/`), **Username / Email**, dan **App Password** khusus WebDAV.
3. Klik **Test Connection**, lalu **Save Connection**.
4. Aktifkan **Cross-device Progress Sync** (default aktif) untuk menyinkronkan posisi terakhir dan kecepatan putar antar HP Android dan Windows Desktop.

## Lokasi Data Runtime Windows Desktop

Seluruh data aplikasi desktop disimpan di `%LOCALAPPDATA%\AudiobookStreamer\`:
- `audiobook_streamer.db` — database SQLite (progres, chapter, katalog, koleksi)
- `settings.json` — pengaturan (password terenkripsi DPAPI)
- `desktop.log` — log diagnostik (tanpa kredensial)
- `cache\audio\`, `mp4_headers\`, `book_covers\` — cache LRU & metadata lokal
