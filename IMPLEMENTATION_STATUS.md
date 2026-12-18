# Hexa — status implementasi parity PC dan migrasi MAUI

**Identitas:** nama produk Hexa, Android package/application ID `com.hexa.dump`; konsep dan asset logo ada di `branding/brand-identity.md`.

**Arah produk saat ini:** replatform ke MAUI/.NET Android supaya engine C# dan Mono.Cecil berada dalam satu runtime. UI Kotlin tetap dipertahankan sebagai referensi; perubahan MAUI masih parsial. Tidak ada APK rilis yang sudah divalidasi.

## Urutan parity yang diminta

1. **DummyDll:** integrasi engine/exporter tersedia dan engine dapat dibuild. Belum diuji terhadap sampel game atau dibuka dengan dnSpy/ILSpy.
2. **Kontrol lanjutan:** Force IL2CPP version, ForceDump, dan NoRedirectedPointer tersedia di MAUI.
3. **Mode manual:** field CodeRegistration dan MetadataRegistration diteruskan saat pencarian otomatis gagal.
4. **Memory dump:** tersedia input base address dan toggle pointer.
5. **FAT Mach-O:** tersedia input indeks slice zero-based; belum ada fixture FAT untuk validasi.
6. **Lokasi output:** hasil ke app-private storage; ekspor ZIP melalui Android share sheet. Pemilih folder langsung belum ada.
7. **Konfigurasi:** load JSON serta save/share JSON tersedia; round-trip config PC belum diuji.

## Migrasi fitur Kotlin yang sedang berjalan

- **Input arsip dan split APK:** picker kini mendukung satu atau beberapa file arsip. `ArchiveInputResolver` mencari executable dan metadata di APK biasa, arsip APK/ZIP bersarang (mis. XAPK), atau beberapa APK split; metadata standar maupun kandidat metadata rename diperiksa via magic/version. Unit-smoke tests sintetis untuk APK biasa, nested APK dan pasangan split lulus.
- **Pembatasan input:** salinan arsip dan ekstraksi entry dibatasi ukuran dan jumlah entri untuk membatasi konsumsi sumber daya.
- **Progress/cancel:** log runner kini menjadi status tahap, dan ada tombol cancel dengan cancellation checks di batas tahap utama. Operasi pencarian registration/dekompilasi di dalam engine belum interruptible; ini bukan pembatalan segera/foreground worker.
- **Metadata Doctor:** engine .NET menyediakan klasifikasi metadata, entropy/marker, serta pemulihan terbatas (header/magic/version, single-byte atau repeating XOR) yang hanya diterima jika parser engine memvalidasi hasil. UI dapat menganalisis metadata dan memilih salinan recovered; analisis dibatasi 128 MiB, sedangkan probing recovery dibatasi input 16 MiB untuk menghindari alokasi berulang besar.
- **Dump history dasar:** completed dump diberi manifest lokal dan tampil dalam daftar 30 hasil terbaru, dengan ekspor ZIP per item. Belum ada detail screen, viewer, pencarian, browser class, atau penghapusan dari UI.
- **Sudah ada di MAUI:** pasangan file mentah, konfigurasi, kontrol lanjutan, input manual, memory dump/FAT index, ekspor output ZIP, dan generator script/DummyDll tersedia pada source.
- **GitHub Actions:** workflow `.github/workflows/build.yml` menjalankan smoke tests, memasang .NET MAUI Android workload, membangun APK debug, dan mengunggah artifact `hexa-android-debug`.

## Belum dimigrasikan / masih gap

- History hanya daftar/ekspor; detail dump, viewer, pencarian serta Class Browser belum dimigrasikan.
- Metadata diff dan pengalaman Apps/install scan dari UI Kotlin.
- Pemilihan folder output langsung; saat ini share ZIP.
- Progress foreground tahan background dan pembatalan di tengah kerja CPU-heavy.
- Fixture nyata IL2CPP untuk DummyDll, memory dump, manual registration, FAT Mach-O, metadata rename dan split/OBB.
- Validasi runtime Android dan bundling asset scripts.

## Hasil build dan pengujian terkini

- `dotnet-engine/Il2CppDumper.Engine.csproj`: build berhasil dengan .NET SDK 10.0.405, 0 error dan 3 warning CA2022 yang sudah ada di parser NSO.
- `dotnet-android-tests/ArchiveResolver.Tests.csproj`: lulus pada synthetic APK biasa, nested APK di bundle XAPK-like, split APK yang menyimpan executable/metadata terpisah, deteksi metadata rename berbasis header, serta klasifikasi Metadata Doctor untuk file terlalu kecil dan versi unsupported. Jalur recovery positif belum diuji dengan fixture metadata valid.
- MAUI Android kini dibangun hijau di GitHub Actions: run [50241975542](https://github.com/axellpemula/Hexa/actions/runs/50241975542) (ubuntu-24.04, .NET 10, JDK 21, API 36) selesai dalam ~2 menit dan mengunggah artifact `hexa-android-debug` (≈57 MB). Perbaikan yang diperlukan agar lolos: nama aset ikon wajib lowercase+alphanumeric+underscore untuk Resizetizer (`hexa_base.svg`, `hexa_foreground.svg/png`), `CancelDump` mengembalikan `Task` untuk handler tombol, escape newline laporan Metadata Doctor, null-guard hasil `PickMultipleAsync` (item nullable di MAUI 10), dan `DisplayAlertAsync` menggantikan `DisplayAlert` yang obsolete.
- Workspace agent ini tidak memiliki .NET SDK/Android SDK sehingga build lokal tidak mungkin; validasi build sepenuhnya lewat CI. Workflow menyimpan output publish ke `build.log` dan meneruskannya sebagai anotasi `::error` karena host log GitHub tidak selalu terjangkau dari lingkungan tertentu.
- Tidak ada device/emulator: APK debug belum diuji runtime; seluruh klaim fitur MAUI (dump, Metadata Doctor, history, script bundling) masih menunggu validasi perangkat.
- Sisa warning CI: 3× CA2022 pada parser NSO engine (pra-ada) dan deprecation notice untuk action berbasis Node 20 serta setup-java v4 (pihak ketiga, bukan kode aplikasi).

Jangan mengartikan kelulusan smoke test arsip sebagai validasi seluruh alur dump. Metadata rename, XAPK/APKS/APKM nyata, OBB, pemilihan ABI pada paket multi-arsitektur, dan resolver end-to-end pada Android masih perlu diuji.
