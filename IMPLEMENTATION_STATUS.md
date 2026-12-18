# Hexa — status implementasi parity PC dan migrasi MAUI

**Identitas:** nama produk Hexa, Android package/application ID `com.hexa.dump`; konsep dan asset logo ada di `branding/brand-identity.md`.

**Arah produk saat ini (keputusan 2026-12-18):** kembali ke Kotlin sebagai codebase utama (`app/` + `core/`) — pertimbangan hybrid .NET/Kotlin ditimbang dan ditunda; user lebih paham di Kotlin. Varian MAUI (`dotnet-android/`) dan engine C# (`dotnet-engine/`) disimpan sebagai referensi yang dijeda; fitur DummyDll kini dikerjakan di Kotlin: Fase 1 penulis DLL ECMA-335 selesai dan divalidasi user di dnSpy (2026-12-18); default tetap OFF (`generateDummyDll=false`), dan folder `Il2CppBinaryNinja` tidak lagi dibuat dari hasil dump (`il2cpp_header_to_binja.py` tetap). CI membangun satu APK debug signed dari sisi Kotlin. Tidak ada APK rilis yang sudah divalidasi di device.

## Urutan parity yang diminta (DIJEDA — hanya berlaku bila migrasi MAUI dilanjutkan)

1. **DummyDll:** Fase 1 penulis DLL (TypeDef/Field/Method/Param + PE32+/CLI) sudah ada di Kotlin, lulus unit test, dan divalidasi user di dnSpy (2026-12-18). Fase 2 (interfaces, properties, custom attributes, Constant, generics) ditunda sesuai keputusan user.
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
- **Dump history lengkap (2026-12-18):** daftar + detail dump, viewer file, pencarian, Class Browser, diff antar dump, dan penghapusan sudah ada di UI Kotlin; ekspor tetap via share sheet.
- **Sudah ada di MAUI:** pasangan file mentah, konfigurasi, kontrol lanjutan, input manual, memory dump/FAT index, ekspor output ZIP, dan generator script tersedia pada source (folder `Il2CppBinaryNinja` dihapus dari output dump dan repo; `il2cpp_header_to_binja.py` tetap).
- **Kontrol lanjutan + memory dump + lokasi output (2026-12-18):** Settings kini memuat paksa versi IL2CPP, mode memory dump (alamat basis hex + no redirected pointer), dan registrasi manual CodeRegistration/MetadataRegistration (dipakai sebelum pencarian otomatis bila diisi; fallback saat auto gagal). Lokasi output kini pindahan root nyata: pilih folder lewat SAF (izin All files access di Android 11+, WRITE_EXTERNAL_STORAGE di Android 10-), dump yang sudah ada ikut dipindah, dan riwayat/Class Browser/Viewer membaca dari folder tersebut; default tetap data aplikasi tanpa izin apa pun. Pemilihan folder diverifikasi dengan probe tulis nyata (bukan sekadar cek keberadaan folder), `newDumpDir` gagal dengan pesan jelas bila izin kurang, dan `requestLegacyExternalStorage` dipasang untuk Android 10.
- **GitHub Actions:** workflow `.github/workflows/build.yml` menjalankan smoke tests, memasang .NET MAUI Android workload, membangun APK debug, dan mengunggah artifact `hexa-android-debug`.
- **Lokasi output (2026-12-18):** dump disimpan di storage eksternal aplikasi `Android/data/com.hexa.dump/files/dumps` (tanpa izin storage); dump lama di `filesDir/dumps` dimigrasikan sekali saat aplikasi dibuka. Pemilih folder SAF belum ada — share sheet tetap jalur ekspor ke PC/lain app (Android 13+ membatasi akses `Android/data` untuk app lain).

## Belum dimigrasikan / masih gap

- **DummyDll:** Fase 1 selesai di Kotlin (`CliBuilder` + `DummyDllGenerator` + `DummyDllWriterTest`) dan divalidasi user di dnSpy (2026-12-18); default `generateDummyDll` tetap OFF. Sisa: Fase 2 (interfaces, properties, custom attributes, Constant, generics) — ditunda sesuai keputusan user.
- Fixture sampel game nyata untuk memory dump dan mode registrasi manual (fiturnya sudah ada di Settings → Advanced, belum diuji dengan sampel sungguhan).
- Validasi preset config.json lintas PC (impor dari config.json PC) dan artifact release di device — keduanya baru masuk build.
- Fixture lain yang sudah tercakup sintetis per 2026-12-18: FAT Mach-O (MachoFatTest), OBB (ApkInspectorTest), metadata rename, split/XAPK, APK biasa, klasifikasi MetadataDoctor.

## Hasil build dan pengujian terkini

**Kotlin (utama):**
- Batch 5 — DummyDll Fase 1 (2026-12-18, run [50296729551](https://github.com/axellpemula/Hexa/actions/runs/50296729551)) hijau: penulis DLL ECMA-335 per-image (PE32+ + CLI header + metadata `#~` rows Module/TypeRef/TypeDef/Field/MethodDef/Param/Assembly/AssemblyRef/NestedClass, body tiny `ret`, VAR/MVAR→OBJECT, GENERICINST strip), bridge metadata→writer, wiring `generateDummyDll` (default false) + Settings toggle + preset key, dan test `DummyDllWriterTest` (6 test), lulus validasi user di dnSpy (2026-12-18). Infra CI ikut diperbaiki saat debugging: `build.log` diunggah sebagai artifact saat gagal dan pola anotasi diperluas (termasuk window setelah "What went wrong") karena blob log GitHub tak terjangkau dari sandbox. Commit `ad9c99e` juga menghapus script BinaryNinja dari repo.
- Batch 4 fitur (2026-12-18, run [50272775403](https://github.com/axellpemula/Hexa/actions/runs/50272775403)) hijau: preset config.json export/import di Settings (kunci PascalCase ala PC Il2CppDumper), fixture test FAT Mach-O + OBB, dan artifact **release signed** (`hexa-android-release`, apksigner + badging terverifikasi) dari keystore committed `signing/hexa-release.p12` — R8 dimatikan di release karena belum ada loop uji runtime. Catatan: install release di atas debug butuh uninstall dulu (signature berbeda); token agent tidak punya akses kelola secrets (403), sehingga keystore di-commit — pindah ke repo secrets bila diinginkan.
- Validasi device oleh user (2026-12-18): dump end-to-end 2 game nyata lolos setelah fix OOM (spool header + largeHeap + offsets streaming), lokasi output pindah root berfungsi (probe tulis + pesan error jelas); preset dan artifact release masih menunggu uji device.
- CI hijau: run [50246575685](https://github.com/axellpemula/Hexa/actions/runs/50246575685) (ubuntu-24.04, JDK 21, AGP 9.4.1, Gradle 9.8.0) menjalankan `:core:test` lalu `:app:assembleDebug`, memverifikasi signature (`apksigner verify`) dan icon launcher + aktivitas (`aapt2 badging`), dan mengunggah satu artifact `hexa-android-debug` — total 3m13s, tanpa warning kode aplikasi. Satu error kompilasi diperbaiki agar lolos: cabang raw-pair di `DumpEngine.prepare` tidak melakukan `return` (bug nyata — pemilihan pasangan file mentah tidak akan berfungsi).
- `gradlew` tadinya mode 100644 (tidak executable) — dikembalikan ke 100755 agar wrapper jalan di CI dan terminal.
- Test `core` bergantung fixture memakai `assumeTrue` dan dilewati tanpa sample; test synthetic jalan penuh.
- Icon launcher Kotlin diverifikasi utuh: adaptive icon `mipmap-anydpi-v26` → background `#171A18` + foreground mark lime + monochrome, semua resource ada dan masuk paket.

**.NET (dijeda):**
- `dotnet-engine/Il2CppDumper.Engine.csproj`: build berhasil dengan .NET SDK 10.0.405, 0 error dan 3 warning CA2022 yang sudah ada di parser NSO.
- `dotnet-android-tests/ArchiveResolver.Tests.csproj`: lulus pada synthetic APK biasa, nested APK di bundle XAPK-like, split APK yang menyimpan executable/metadata terpisah, deteksi metadata rename berbasis header, serta klasifikasi Metadata Doctor untuk file terlalu kecil dan versi unsupported. Jalur recovery positif belum diuji dengan fixture metadata valid.
- MAUI Android pernah dibangun hijau di GitHub Actions: run [50241975542](https://github.com/axellpemula/Hexa/actions/runs/50241975542) selesai dalam ~2 menit dengan artifact ≈57 MB, setelah perbaikan nama aset ikon untuk Resizetizer (`hexa_base.svg` dsb.), `CancelDump` mengembalikan `Task`, escape newline Metadata Doctor, null-guard `PickMultipleAsync`, dan `DisplayAlertAsync`. Workflow kini dialihkan ke Kotlin; riwayat build .NET tetap di git.

**Umum:**
- Workspace agent ini tidak memiliki JDK/.NET SDK/Android SDK sehingga build lokal tidak mungkin; validasi build sepenuhnya lewat CI. Workflow menyimpan output ke `build.log` dan meneruskannya sebagai anotasi `::error` karena host log GitHub tidak selalu terjangkau dari lingkungan tertentu.
- Tidak ada device/emulator: APK debug belum diuji runtime; seluruh klaim fitur (dump, Metadata Doctor, class browser, diff, history) masih menunggu validasi perangkat.
- Sisa warning CI Kotlin: hanya deprecation notice action pihak ketiga (Node 20 / setup-java v4), bukan kode aplikasi.

Jangan mengartikan kelulusan test synthetic sebagai validasi seluruh alur dump. Metadata rename, XAPK/APKS/APKM nyata, OBB, pemilihan ABI pada paket multi-arsitektur, dan resolver end-to-end pada Android masih perlu diuji.
