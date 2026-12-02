# Aplikasi Android Audiobook Streaming: Pipeline Pembangunan

Aplikasi Android untuk penggunaan pribadi yang melakukan streaming satu file `.m4b` audiobook bebas DRM dari penyimpanan cloud WebDAV (Koofr lebih dulu), dengan navigasi chapter, penyimpanan progres, dan pengaturan kecepatan pemutaran. Dirancang untuk HP dengan sisa penyimpanan yang hampir habis dan koneksi seluler yang tidak stabil (misalnya saat naik KRL).

## Instruksi untuk AI agent

- Kerjakan **satu fase per satu**, sesuai urutan. Selesaikan dan verifikasi satu fase sebelum lanjut ke fase berikutnya.
- Lakukan commit setelah setiap fase dengan pesan yang jelas.
- **Jangan** menambah fitur yang tidak tercantum di sini. Tanyakan dulu sebelum menyimpang dari stack atau arsitektur.
- Jangan pernah menulis kredensial langsung di kode. Jangan mencatat (log) password atau header autentikasi lengkap.
- Periksa dokumentasi resmi terbaru untuk versi library dan API, jangan mengandalkan ingatan (Media3, Room, Compose, dan aturan foreground service Android sering berubah).
- Jika ada bagian spesifikasi ini yang ternyata salah atau tidak mungkin dilakukan, berhenti dan jelaskan masalah serta pilihannya, jangan diam-diam mencari jalan pintas.
- Setelah setiap fase, laporkan: apa yang dibangun, cara mengujinya, dan keterbatasan yang diketahui.

## Tujuan dan batasan

| Hal | Persyaratan |
|---|---|
| Sumber | Satu file `.m4b` besar per buku di WebDAV (Koofr: `https://app.koofr.net/dav/Koofr/`) |
| Penyimpanan | Aplikasi harus memakai penyimpanan HP sangat sedikit: **cache disk dibatasi 100–200 MB**, tidak mengunduh seluruh file |
| Jaringan | Harus tahan terhadap putus koneksi singkat: buffer ke depan yang besar, coba ulang otomatis |
| Fitur | Simpan/lanjutkan progres, daftar chapter + lompat chapter, kecepatan pemutaran |
| Di luar cakupan | Rilis Play Store, akun/server backend, file ber-DRM, Google Drive API, iOS, sleep timer, bookmark, multi-pengguna |
| OS minimum | Android 8.0 (API 26) atau lebih tinggi, kecuali ada dependensi yang membutuhkan lebih tinggi |

## Tech stack (tetap, kecuali agent bisa menjelaskan alasan perubahan)

- Kotlin, Jetpack Compose (Material 3), single-activity
- Media3 (ExoPlayer + `MediaSessionService`) untuk pemutaran; `OkHttpDataSource` dengan Basic auth untuk WebDAV
- Media3 `SimpleCache` + `CacheDataSource` dengan evictor LRU untuk cache yang dibatasi ukurannya
- Room untuk data buku dan progres; DataStore untuk pengaturan
- Kredensial disimpan terenkripsi menggunakan penyimpanan berbasis Android Keystore
- Gradle dengan version catalog; tanpa dependensi yang tidak perlu

## Strategi chapter (penting)

Chapter tertanam di dalam satu file `.m4b`. Untuk v1, **jangan mem-parsing metadata m4b di HP.** Gunakan file pendamping (sidecar) yang dibuat sekali di PC:

- File buku: `Judul Buku.m4b`
- Sidecar: `Judul Buku.chapters.json` (folder yang sama, nama dasar yang sama)

Skema sidecar:

```json
{
  "title": "Judul Buku",
  "duration_ms": 36000000,
  "chapters": [
    { "index": 0, "title": "Opening Credits", "start_ms": 0, "end_ms": 45000 },
    { "index": 1, "title": "Chapter 1", "start_ms": 45000, "end_ms": 1850000 }
  ]
}
```

Melompat ke chapter = `player.seekTo(start_ms)` pada media item yang sama.
Peningkatan di masa depan (di luar cakupan v1): membaca chapter yang tertanam secara langsung.

## Langkah persiapan di PC (sekali per buku, dilakukan oleh pengguna)

Membutuhkan ffmpeg/ffprobe yang terpasang di PC. Agent sebaiknya menulis script bantu (`tools/prepare_book.py` atau `.sh`) yang mengotomatiskan langkah-langkah ini dan menghasilkan JSON sidecar.

1. Periksa chapter:
   ```
   ffprobe -v quiet -print_format json -show_chapters -show_format "input.m4b"
   ```
2. Opsional, perkecil + fast-start (mempertahankan chapter, mengubah ke mono, bitrate lebih rendah untuk suara bicara; pengguna sebaiknya menguji kualitas suara dan menyesuaikan bitrate):
   ```
   ffmpeg -i "input.m4b" -map 0:a -map_chapters 0 -map_metadata 0 -c:a aac -b:a 32k -ac 1 -movflags +faststart "output.m4b"
   ```
   `+faststart` memindahkan indeks ke awal file sehingga streaming dan seek lewat jaringan berjalan baik.
3. Hasilkan `output.chapters.json` dari keluaran ffprobe (ubah `start_time`/`end_time` dari detik ke milidetik).
4. Unggah kedua file ke folder Koofr yang sama.

## Fase pipeline

### Fase 0: Penyiapan proyek
- Buat proyek Android, nama package `com.example.audiobookstreamer` (pengguna boleh mengganti), Compose + Material 3.
- Tambahkan dependensi, siapkan `.gitignore`, dan README berisi petunjuk build/run.
- **Selesai jika:** aplikasi berhasil di-build dan terbuka sebagai layar kosong di perangkat nyata atau emulator.

### Fase 1: Streaming satu file
- Layar pengaturan: URL WebDAV, username, password (disimpan terenkripsi).
- Path ke satu file `.m4b` yang ditulis langsung di kode atau diketik manual boleh dipakai pada fase ini.
- Play/pause, seek bar, waktu saat ini / durasi.
- Gunakan `OkHttpDataSource` dengan Basic auth. Pastikan **HTTP range request** berfungsi (seek ke tengah file tidak boleh mengunduh dari awal).
- **Selesai jika:** pengguna bisa melakukan streaming satu m4b asli dari Koofr, pause, dan seek ke tengah dengan cepat.

### Fase 2: Penjelajah pustaka (WebDAV)
- Tampilkan daftar folder/file memakai WebDAV `PROPFIND` (Depth: 1). Tampilkan file `.m4b` dan sembunyikan yang lain.
- Mengetuk sebuah buku membuka pemutar.
- Tangani error: kredensial salah (401), tidak ada jaringan, folder kosong.
- **Selesai jika:** pengguna bisa menjelajahi folder audiobook di Koofr dan membuka sebuah buku.

### Fase 3: Chapter dari sidecar JSON
- Saat membuka buku, ambil `<namadasar>.chapters.json` dari folder yang sama. Jika tidak ada, tampilkan buku tanpa daftar chapter (jangan crash).
- Layar/sheet daftar chapter; mengetuk chapter akan seek ke `start_ms`.
- Sorot chapter yang sedang diputar berdasarkan posisi pemutaran; tampilkan judul chapter di pemutar.
- Tombol chapter sebelumnya/berikutnya.
- **Selesai jika:** lompat antar chapter akurat (dalam kisaran ~1 detik dari waktu mulai yang tersimpan).

### Fase 4: Simpan dan lanjutkan progres
- Entitas Room per buku: id buku (URL), position_ms, last_played_at, playback_speed.
- Simpan setiap ~5 detik saat memutar, dan saat pause, stop, serta service dihancurkan.
- Saat membuka buku, lanjutkan dari posisi tersimpan dikurangi sedikit rewind (default 5 detik, tidak boleh di bawah 0).
- Layar pustaka menampilkan buku yang terakhir diputar dan indikator progres kecil.
- **Selesai jika:** menutup paksa (force-close) aplikasi saat memutar lalu membukanya lagi melanjutkan dalam ~10 detik dari posisi terakhir.

### Fase 5: Kecepatan pemutaran
- Pilihan kecepatan 0,75x sampai 3,0x (langkah 0,05 atau preset seperti 1.0, 1.25, 1.5, 1.75, 2.0), nada suara tetap terjaga.
- Kecepatan disimpan per buku dan dipulihkan saat dibuka.
- **Selesai jika:** perubahan kecepatan langsung berlaku dan bertahan setelah aplikasi dimulai ulang.

### Fase 6: Pemutaran di latar belakang dan kontrol sistem
- Pindahkan pemutar ke `MediaSessionService` dengan notifikasi media (play/pause, seek, chapter sebelumnya/berikutnya jika memungkinkan).
- Kontrol di layar kunci, tombol headset Bluetooth, pause saat headphone dicabut, penanganan audio focus (pause saat ada panggilan).
- Tangani izin notifikasi Android 13+ dan tipe foreground service `mediaPlayback` di Android 14+.
- **Selesai jika:** pemutaran berlanjut saat layar mati, dan kontrol berfungsi dari notifikasi dan headset Bluetooth.

### Fase 7: Cache terbatas dan ketahanan jaringan
- `SimpleCache` dengan `LeastRecentlyUsedCacheEvictor`, ukuran maksimum bisa diatur di pengaturan (default 150 MB). Cache harus berada di penyimpanan cache aplikasi, bukan penyimpanan bersama.
- Atur `DefaultLoadControl` untuk buffer ke depan yang panjang (target beberapa menit ke depan, tetap dalam batas memori yang aman; uji di perangkat RAM rendah).
- Coba ulang otomatis saat error jaringan dengan backoff; tampilkan status "menyambung kembali" yang jelas, jangan crash.
- Tambahkan tombol "Hapus cache" dan tampilkan ukuran cache saat ini.
- **Selesai jika:** dengan mode pesawat dinyalakan ~30–60 detik di tengah pemutaran, audio tetap berjalan dari buffer dan pulih otomatis sesudahnya.

### Fase 8: Penyempurnaan dan pengerasan
- Kasus tepi: file sangat besar, file tanpa chapter, 401/403/404, jaringan lambat, rotasi layar, proses dimatikan sistem.
- UI minimal dan rapi. Dukungan tema gelap.
- Perbarui README dengan petunjuk pengaturan, langkah persiapan di PC, dan keterbatasan yang diketahui.
- **Selesai jika:** daftar penerimaan di bawah lulus semua.

## Struktur yang disarankan

```
app/src/main/java/.../
  data/       (klien webdav, database room, pengaturan/kredensial, model chapter json)
  player/     (MediaSessionService, cache + load control, pembuat player)
  ui/         (layar pengaturan, pustaka, pemutar, daftar chapter)
tools/
  prepare_book.py   (script bantu ffprobe/ffmpeg yang menghasilkan sidecar JSON)
```

## Daftar penerimaan

- [ ] Streaming m4b dari Koofr tanpa mengunduh seluruh file
- [ ] Seek ke tengah buku 10+ jam berfungsi dalam beberapa detik
- [ ] Daftar chapter tampil dan lompat chapter benar
- [ ] Progres bertahan setelah force-close dan restart perangkat
- [ ] Kecepatan pemutaran tersimpan per buku
- [ ] Tetap berjalan di latar belakang dan merespons kontrol notifikasi dan Bluetooth
- [ ] Cache disk tidak pernah melebihi batas yang diatur
- [ ] Bertahan saat koneksi putus 30–60 detik tanpa berhenti (berkat buffer) dan pulih otomatis
- [ ] Kredensial tidak disimpan sebagai teks biasa dan tidak dicatat di log
- [ ] Berfungsi dengan file tanpa sidecar JSON (tanpa daftar chapter, tanpa crash)

## Catatan dan risiko yang harus diverifikasi agent sejak awal

1. Pastikan WebDAV Koofr mendukung range request dan Basic auth seperti yang diharapkan (uji di Fase 1).
2. Pastikan bagaimana cache Media3 berinteraksi dengan file tunggal yang sangat besar dan seek.
3. Verifikasi persyaratan foreground service Android untuk SDK target.
4. Aplikasi ini hanya untuk **file bebas DRM**. Aplikasi tidak perlu menangani atau menembus DRM, dan tidak boleh mencoba melakukannya.
