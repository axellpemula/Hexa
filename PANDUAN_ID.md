# Hexa — panduan singkat

## Aplikasi aktif: Kotlin
Nama produk: **Hexa** · package Android: `com.hexa.dump`. Aplikasi utama ada di `app/` (Compose UI) dengan engine di `core/` (JVM murni, bisa jalan di desktop). Varian .NET/MAUI sudah dihapus dari repo (2026-12-18); riwayatnya tetap di git. Lihat `branding/brand-identity.md` untuk konsep visual dan asset.

## Build app Kotlin (utama)
Persyaratan: JDK 17+ (CI memakai 21), Android SDK Platform 37. Buka project di Android Studio, atau dari terminal:

```bash
./gradlew :core:test :app:assembleDebug
# hasil: app/build/outputs/apk/debug/app-debug.apk (sudah signed debug key)
```

CI (`.github/workflows/build.yml`) menjalankan test `:core`, membangun APK debug, memverifikasi signature (`apksigner`) dan icon launcher (`aapt2 badging`), lalu mengunggah satu artifact `hexa-android-debug`. APK belum diuji di device; lihat `IMPLEMENTATION_STATUS.md` sebelum menganggap fitur selesai.

## Test core Kotlin
Test fixture-dependent memakai `assumeTrue` dan dilewati tanpa sample. Test synthetic jalan penuh di CI setiap build.

Untuk perbandingan fitur PC lihat `PC_PARITY.md`; progres migrasi dan batas uji ada di `IMPLEMENTATION_STATUS.md`. Review keamanan ada di `SECURITY_REVIEW.md`. `WORKING_RULES.md` menyimpan ringkasan aturan kerja lokal, bukan instalasi skill global Arena.
