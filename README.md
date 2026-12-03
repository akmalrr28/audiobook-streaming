# Audiobook Streamer

Aplikasi Android pribadi untuk streaming audiobook `.m4b` **bebas DRM** dari penyimpanan cloud WebDAV (Koofr), dirancang untuk HP dengan sisa penyimpanan terbatas dan koneksi seluler yang tidak stabil.

## Fitur Utama (v1)

- **Penjelajah Pustaka WebDAV:** Menjelajahi folder via `PROPFIND` (`Depth: 1`), hanya menampilkan folder dan file `.m4b`.
- **Streaming Hemat Penyimpanan:** Memakai Media3 `ExoPlayer` + `OkHttpDataSource` (HTTP/1.1 + HTTP Range `206` untuk seek cepat tanpa mengunduh seluruh file) serta `SimpleCache` LRU internal (`100–200 MB`, default `150 MB`).
- **Tahan Putus Koneksi Singkat:** Buffer ke depan panjang (`3–4 menit`, dibatasi aman `8 MB` RAM) dan coba ulang otomatis dengan exponential backoff.
- **Navigasi Chapter (Sidecar JSON):** Membaca `<namadasar>.chapters.json` dari folder yang sama, menampilkan judul bab aktif, tombol bab sebelumnya/berikutnya, dan daftar chapter.
- **Simpan & Lanjutkan Progres:** Tersimpan permanen di database lokal Room per buku (auto-save tiap ~5 detik serta saat pause, seek, dan keluar), otomatis mundur 5 detik saat dilanjutkan.
- **Kecepatan Pemutaran:** Rentang `0,75x`–`3,0x` (langkah `0,05x` dan preset), nada suara terjaga, tersimpan per buku.
- **Pemutaran Latar Belakang:** Menggunakan `MediaSessionService` (`mediaPlayback` foreground service) dengan kontrol notifikasi, layar kunci, tombol headset Bluetooth, pause otomatis saat headphone dicabut, dan penanganan audio focus.
- **Keamanan Kredensial:** Password WebDAV dienkripsi AES-256-GCM menggunakan Android Keystore sebelum disimpan di DataStore, dan tidak pernah dicatat di log.

## Prasyarat Build & Run

- **JDK:** 17 atau lebih tinggi (diuji dengan JDK 20)
- **Android SDK:** `platforms;android-37.2`, `build-tools;37.0.0`, dan `platform-tools` (`adb`)
- **OS Perangkat Minimum:** Android 8.0 (API 26)
- Konfigurasi SDK lewat environment variable `ANDROID_HOME` atau file `local.properties` (tidak di-commit ke Git):
  ```properties
  sdk.dir=C\:\\Users\\<USER>\\AppData\\Local\\Android\\Sdk
  ```

## Cara Build & Uji

Di Windows PowerShell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-20"
.\gradlew.bat testDebugUnitTest assembleDebug
```

APK debug berada di `app\build\outputs\apk\debug\app-debug.apk`.

Untuk memasang dan menjalankan di HP Android (dengan *USB Debugging* aktif):

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n com.example.audiobookstreamer/.MainActivity
```

## Petunjuk Pengaturan di Aplikasi

1. Buka tab **Pengaturan**.
2. Isi **URL WebDAV** (default Koofr: `https://app.koofr.net/dav/Koofr/`).
3. Isi **Username / Email** akun Koofr.
4. Buat **App Password** khusus WebDAV di web Koofr (*Profile → Preferences → Password → App passwords → Generate*) dan tempelkan ke kolom **App Password**.
5. Ketuk **Simpan Pengaturan**.
6. Di bagian **Cache Penyimpanan Terbatas**, sesuaikan batas LRU (`100–200 MB`, default `150 MB`) atau gunakan **Hapus cache** kapan saja.

## Langkah Persiapan Buku di PC (Opsional / Sidecar Chapter)

Membutuhkan `python` (3.10+) serta `ffmpeg` dan `ffprobe` terpasang di PC.

1. **Membuat file sidecar chapter saja** (tanpa mengubah file `.m4b`):
   ```powershell
   python tools/prepare_book.py "path\ke\Judul Buku.m4b"
   ```
   Menghasilkan `Judul Buku.chapters.json` di folder yang sama.

2. **Opsional — remux `+faststart` tanpa re-encode** (memindahkan indeks `moov` ke awal file agar start/seek lewat jaringan lebih cepat):
   ```powershell
   python tools/prepare_book.py "path\ke\Judul Buku.m4b" --faststart --output-dir out
   ```

3. **Opsional — perkecil ukuran + `+faststart`** (AAC mono `32k`, membuang stream non-audio/gambar besar, sangat hemat kuota seluler):
   ```powershell
   python tools/prepare_book.py "path\ke\Judul Buku.m4b" --compress --bitrate 32k --output-dir out
   ```

4. Unggah file `.m4b` dan file `<namadasar>.chapters.json` (jika ingin daftar chapter) ke **folder Koofr yang sama**.

## Keterbatasan yang Diketahui (v1)

- **Chapter sidecar JSON:** v1 tidak mem-parsing metadata chapter yang tertanam langsung di dalam `.m4b` pada perangkat; buku tanpa `.chapters.json` tetap dapat diputar penuh tanpa daftar chapter.
- **Khusus bebas DRM:** Hanya mendukung file `.m4b` bebas DRM (tidak mendukung file ber-DRM, Play Store billing, atau multi-pengguna).
- **Perubahan batas ukuran cache:** Perubahan batas LRU (`100–200 MB`) diterapkan ketika pemutar idle atau saat memuat buku berikutnya agar tidak memutus pemutaran aktif.
- **Cakupan uji perangkat nyata:** Build & runtime telah diuji di perangkat nyata **realme 5i** (Android 10 / API 29); perilaku izin runtime notifikasi Android 13+ (`POST_NOTIFICATIONS`) dan tipe foreground service Android 14+ (`mediaPlayback`) terverifikasi pada deklarasi manifest/kode `targetSdk 36` namun belum diuji langsung di perangkat fisik Android 13/14+.
