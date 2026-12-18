# Hexa — panduan singkat

## Aplikasi aktif: Kotlin
Nama produk: **Hexa** · package Android: `com.hexa.dump`. Aplikasi utama ada di `app/` (Compose UI) dengan engine di `core/` (JVM murni, bisa jalan di desktop). Varian MAUI di `dotnet-android/` + `dotnet-engine/` (termasuk fitur DummyDll) **dijeda** dan disimpan sebagai referensi. Lihat `branding/brand-identity.md` untuk konsep visual dan asset.

## Build app Kotlin (utama)
Persyaratan: JDK 17+ (CI memakai 21), Android SDK Platform 37. Buka project di Android Studio, atau dari terminal:

```bash
./gradlew :core:test :app:assembleDebug
# hasil: app/build/outputs/apk/debug/app-debug.apk (sudah signed debug key)
```

CI (`.github/workflows/build.yml`) menjalankan test `:core`, membangun APK debug, memverifikasi signature (`apksigner`) dan icon launcher (`aapt2 badging`), lalu mengunggah satu artifact `hexa-android-debug`. APK belum diuji di device; lihat `IMPLEMENTATION_STATUS.md` sebelum menganggap fitur selesai.

## Build app .NET Android (dijeda)
Persyaratan: .NET SDK 10, workload `maui-android`, JDK 21, Android SDK Platform 36 dan Build Tools 36.

```bash
dotnet workload install maui-android
dotnet build dotnet-android/Dumper.Mobile.csproj \
  -f net10.0-android \
  -p:JavaSdkDirectory="$JAVA_HOME" \
  -p:AndroidSdkDirectory="$ANDROID_HOME"
```

Build .NET sempat hijau di GitHub Actions sebelum workflow dialihkan ke Kotlin; tidak ada pengujian runtime di device.

## Memakai UI MAUI (dijeda)
- Pilih satu atau beberapa **APK/ZIP** (termasuk paket nested/split), atau pilih `libil2cpp.so` lalu metadata terpisah.
- **Metadata Doctor** memeriksa file metadata dan dapat menggunakan salinan hasil pemulihan sederhana bila lolos validasi parser.
- Setelan **DummyDll** dan token aktif default. Hasil selesai muncul pada history dasar; ekspor ZIP bisa dibagikan/disimpan lewat Android share sheet.
- Bagian **Advanced** menyediakan force-version, ForceDump, pointer mode, base address memory dump, CodeRegistration/MetadataRegistration, serta indeks FAT Mach-O.
- Load/save config memakai JSON yang kompatibel dengan properti config desktop.

## Test core Kotlin
Test fixture-dependent memakai `assumeTrue` dan dilewati tanpa sample. Test synthetic jalan penuh di CI setiap build.

Untuk perbandingan fitur PC lihat `PC_PARITY.md`; progres migrasi dan batas uji ada di `IMPLEMENTATION_STATUS.md`. Review keamanan ada di `SECURITY_REVIEW.md`. `WORKING_RULES.md` menyimpan ringkasan aturan kerja lokal, bukan instalasi skill global Arena.
