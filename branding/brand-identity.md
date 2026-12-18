# Hexa — brand identity

## Nama dan identifier

- **Nama produk:** Hexa
- **Deskriptor:** IL2CPP dumper / metadata workbench
- **Android application ID (release):** `com.hexa.dump`
- **Android namespace:** `com.hexa.dump`.
- **Kotlin source package declarations:** masih `dev.il2cpp.dumper.app` secara internal; komponen manifest menunjuk nama kelas lengkap. Generated `R`/`BuildConfig` berada pada namespace `com.hexa.dump`.
- **Debug/release application ID Kotlin:** keduanya `com.hexa.dump`.
- **MAUI application ID:** `com.hexa.dump`

`com.hexa.dump` adalah identifier teknis, bukan klaim bahwa nama merek sudah tersedia secara hukum. Periksa trademark/domain sebelum distribusi publik.

## Konsep visual

Tanda Hexa memakai bentuk heksagonal berlapis dengan ruang negatif yang mengisyaratkan huruf **h** dan celah ekstraksi kecil. Bentuk ini menghubungkan nama Hexa dengan kerja inti produk: membuka struktur metadata yang tersembunyi tanpa memakai ikon kaca pembesar, chip, robot, kode biner, atau kilau generik.

- **Graphite:** `#171A18` — latar kerja yang tenang dan kontras tinggi.
- **Hexa lime:** `#CFF34C` — aksi/struktur yang berhasil dibaca.
- **Warm ivory:** `#E6E2CF` — aksen kecil untuk titik ekstraksi.
- **Gaya:** geometri tebal, flat, tepi tegas; tanpa gradien, glow, atau efek 3D.

## Asset

- `hexa-mark.png` — hasil visual mark yang dipilih.
- `hexa-icon.png` — ikon kotak siap pratinjau/ekspor.
- `hexa-foreground.svg` — foreground mark vektor yang dapat diedit.
- `hexa-icon.svg` — ikon vektor lengkap dengan latar.
- `hexa-foreground.png` / `hexa-icon.png` — raster hi-res untuk platform dan preview.
- `hexa-lockup.svg` — wordmark + deskriptor pada latar graphite; mark-nya vektor, bukan bitmap tertanam.
- `../app/src/main/res/drawable-nodpi/` — foreground/monochrome Android Kotlin.
- `../dotnet-android/Resources/AppIcon/` — icon assets MAUI.

Ikon Android di kedua target sudah diarahkan ke mark baru; identitas package/title diperbarui pada source MAUI dan Kotlin.
