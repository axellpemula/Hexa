# Parity Il2CppDumper PC dan fitur MAUI

Baseline: Perfare/Il2CppDumper v6.7.46. Replatform MAUI/.NET Android dipilih agar engine C# dapat memakai Mono.Cecil di runtime .NET Android. Project Kotlin lama dipertahankan sebagai referensi, bukan dianggap sudah berpindah otomatis.

## Parity dumper yang diminta

- **DummyDll:** exporter Mono.Cecil terintegrasi dan diaktifkan lewat konfigurasi UI. Engine build berhasil; output belum divalidasi dengan sampel nyata atau dnSpy/ILSpy.
- **Kontrol lanjutan:** Force IL2CPP version, ForceDump, dan NoRedirectedPointer tersedia.
- **Mode manual:** CodeRegistration dan MetadataRegistration tersedia untuk fallback ketika auto-search gagal.
- **Memory dump:** input base address dan pointer mode tersedia.
- **FAT Mach-O:** pilihan indeks slice zero-based tersedia, belum diuji dengan fixture FAT.
- **Lokasi output:** hasil disimpan di app-private storage dan dapat diekspor sebagai ZIP melalui share sheet. Folder picker langsung belum ada.
- **Konfigurasi:** load config JSON dan save/share JSON tersedia; kompatibilitas round-trip dengan file config PC belum diverifikasi.

## Migrasi tambahan dari Kotlin

- Pemilih arsip mendukung satu atau beberapa APK/ZIP. Resolver memeriksa arsip akar dan APK/ZIP bersarang; dapat menggabungkan executable dan metadata dari APK split terpisah, memilih ABI dengan prioritas, serta mengenali kandidat metadata melalui header magic/version bila namanya berubah.
- Uji sintetis yang lulus: APK biasa, APK bersarang dalam bundle ZIP, pasangan split APK, dan metadata rename berbasis header. Ini bukan pengujian Android atau paket nyata.
- Log engine ditampilkan sebagai status tahap; tombol cancel membatalkan pada batas tahap. Pencarian registrasi, dekompilasi, dan ekspor yang sedang berlangsung belum menghormati cancel di setiap iterasi.
- **Metadata Doctor:** implementasi .NET mendiagnosis header/version, menghitung entropy/zero ratio dan marker, serta mencoba pemulihan sederhana yang diverifikasi ulang melalui parser. UI menganalisis file hingga 128 MiB (recovery probe dibatasi 16 MiB) dan hanya memilih salinan recovered baru setelah persetujuan. Belum ada fixture valid untuk memverifikasi pemulihan positif.
- **History dasar:** manifest lokal untuk dump selesai, daftar 30 item, dan ekspor ZIP per item. Detail, file viewer, pencarian, dan class browser masih belum ada.
- Pasangan file mentah dan bundling script generator tetap tersedia pada source MAUI; runtime packaging script belum diverifikasi.

## Gap migrasi Kotlin

History/store dan detail dump, Class Browser/viewer/search, Metadata Doctor, metadata diff, serta installed-app browser/scanner belum dimigrasikan ke MAUI. Pemilih folder output langsung, worker tahan background, dan cancel granular juga belum ada.

## Validasi

Engine .NET berhasil dibuild dengan 0 error (3 warning CA2022 dari parser NSO). Test resolver arsip sintetis lulus. Source MAUI terbaru belum dibuild ulang dan tidak ada APK yang dapat diuji; validasi end-to-end DummyDll, memory dump, manual registration, FAT Mach-O, rename metadata dan dukungan paket produksi masih terbuka.
