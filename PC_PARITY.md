# Parity Il2CppDumper PC

Baseline: Perfare/Il2CppDumper v6.7.46. Implementasi berjalan di Kotlin (`app/` + `core/`); upaya replatform MAUI/.NET dihapus dari repo pada 2026-12-18 (riwayat di git).

## Parity dumper yang diminta

- **DummyDll:** penulis DLL ECMA-335 di Kotlin — Fase 1 (TypeDef/Field/Method/Param + PE32+/CLI) divalidasi user di dnSpy (2026-12-18); Fase 2 (interfaces, properties, custom attributes, Constant, generics) lulus CI, output-nya masih menunggu validasi dnSpy. Default `generateDummyDll=false`.
- **Kontrol lanjutan:** Force IL2CPP version, ForceDump, dan NoRedirectedPointer tersedia di Settings.
- **Mode manual:** CodeRegistration dan MetadataRegistration tersedia untuk fallback ketika auto-search gagal.
- **Memory dump:** input base address dan pointer mode tersedia.
- **FAT Mach-O:** pilihan indeks slice zero-based tersedia, dengan fixture FAT sintetis.
- **Lokasi output:** pilih folder lewat SAF (izin sesuai versi Android) atau default app-private storage; ekspor ZIP via share sheet.
- **Konfigurasi:** load config JSON dan save/share JSON tersedia; kompatibilitas round-trip dengan file config PC belum diverifikasi.

## Status uji

- Test sintetis lulus: APK biasa, APK bersarang dalam bundle ZIP, pasangan split APK, metadata rename berbasis header, FAT Mach-O, OBB, dan klasifikasi MetadataDoctor. Ini bukan pengujian paket nyata.
- Dump end-to-end dua game nyata lolos di device (2026-12-18) setelah fix OOM; preset config dan artifact release masih menunggu uji device.
- Validasi end-to-end DummyDll Fase 2 (atribut, constant, generics, property) di dnSpy masih terbuka.

## Gap yang tersisa

- Fixture sampel game nyata untuk mode registrasi manual; jalur recovery positif Metadata Doctor; pemilih folder bila izin kurang pada Android versi lama; cancel granular untuk operasi engine yang panjang.
