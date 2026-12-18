# Hexa — panduan singkat

## Aplikasi yang sedang dipindahkan
Nama produk: **Hexa** · package Android: `com.hexa.dump`. Build target MAUI ada di `dotnet-android/` dan memakai engine C# Perfare di `dotnet-engine/`. Project Kotlin lama tetap ada sebagai referensi sampai build .NET Android dan uji runtime selesai. Lihat `branding/brand-identity.md` untuk konsep visual dan asset.

## Build app .NET Android
Persyaratan: .NET SDK 10, workload `maui-android`, JDK 21, Android SDK Platform 36 dan Build Tools 36.

```bash
dotnet workload install maui-android
dotnet build dotnet-android/Dumper.Mobile.csproj \
  -f net10.0-android \
  -p:JavaSdkDirectory="$JAVA_HOME" \
  -p:AndroidSdkDirectory="$ANDROID_HOME"
```

APK belum berhasil dihasilkan di workspace ini; tahap C# berhasil dikompilasi tetapi packaging D8 timeout. Lihat `IMPLEMENTATION_STATUS.md` sebelum menganggap fitur selesai.

## Memakai UI MAUI saat build tersedia
- Pilih satu atau beberapa **APK/ZIP** (termasuk paket nested/split), atau pilih `libil2cpp.so` lalu metadata terpisah.
- **Metadata Doctor** memeriksa file metadata dan dapat menggunakan salinan hasil pemulihan sederhana bila lolos validasi parser.
- Setelan **DummyDll** dan token aktif default. Hasil selesai muncul pada history dasar; ekspor ZIP bisa dibagikan/disimpan lewat Android share sheet.
- Bagian **Advanced** menyediakan force-version, ForceDump, pointer mode, base address memory dump, CodeRegistration/MetadataRegistration, serta indeks FAT Mach-O.
- Load/save config memakai JSON yang kompatibel dengan properti config desktop.

## Project Kotlin lama
Jika ingin menjalankan prototype Kotlin yang ada di folder root, buka project di Android Studio (JDK 17, SDK Platform/Build Tools 37), lalu:

```bash
./gradlew :app:assembleDebug
```

Core Kotlin sebelumnya lulus 10 test; 7 test fixture-dependent dilewati. Itu bukan bukti end-to-end untuk app .NET baru.

Untuk perbandingan fitur PC lihat `PC_PARITY.md`; progres migrasi dan batas uji ada di `IMPLEMENTATION_STATUS.md`. Review keamanan ada di `SECURITY_REVIEW.md`. `WORKING_RULES.md` menyimpan ringkasan aturan kerja lokal, bukan instalasi skill global Arena.
