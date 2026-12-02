# Audiobook Streamer

Aplikasi Android pribadi untuk streaming audiobook `.m4b` bebas DRM dari penyimpanan cloud WebDAV (Koofr).

## Prasyarat Build & Run

- **JDK:** 17 atau lebih tinggi (proyek ini diuji dengan JDK 20)
- **Android SDK:** `platforms;android-37.2`, `build-tools;37.0.0`, dan `platform-tools` (`adb`)
- Konfigurasi SDK via environment variable `ANDROID_HOME` atau file `local.properties` (tidak di-commit ke Git):
  ```properties
  sdk.dir=C\:\\Users\\<USER>\\AppData\\Local\\Android\\Sdk
  ```

## Cara Build APK Debug

Di Windows PowerShell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-20"
.\gradlew.bat assembleDebug
```

APK hasil build berada di `app\build\outputs\apk\debug\app-debug.apk`.

## Cara Memasang & Menjalankan di Perangkat Android

1. Aktifkan **Developer Options** dan **USB Debugging** di HP Android (minimal Android 8.0 / API 26).
2. Hubungkan HP via kabel USB dan setujui dialog izin RSA fingerprint di layar HP.
3. Jalankan:
   ```powershell
   $adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
   & $adb devices
   .\gradlew.bat installDebug
   & $adb shell am start -n com.example.audiobookstreamer/.MainActivity
   ```
   Atau langsung install file APK menggunakan `& $adb install -r app\build\outputs\apk\debug\app-debug.apk`.
