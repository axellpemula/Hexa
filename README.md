# Hexa — IL2CPP Dumper

Panduan bahasa Indonesia: [`PANDUAN_ID.md`](PANDUAN_ID.md).

> **Active target: Kotlin.** The Kotlin/Compose app in `app/` (with the pure-JVM engine in `core/`) is the only codebase as of 2026-12-18 — the user's decision after evaluating a hybrid plan. The earlier C#/.NET variant (`dotnet-android/`, `dotnet-engine/`, `dotnet-android-tests/`) was removed from the repo on 2026-12-18; its history remains in git. See [`IMPLEMENTATION_STATUS.md`](IMPLEMENTATION_STATUS.md).

An Android IL2CPP dumper project with a Kotlin/Compose app. The engine is adapted from [Perfare's Il2CppDumper](https://github.com/Perfare/Il2CppDumper) `6.7.46`. End-to-end dump against two real game samples passed on device (2026-12-18); other features still await device validation — see [`IMPLEMENTATION_STATUS.md`](IMPLEMENTATION_STATUS.md) and [`PC_PARITY.md`](PC_PARITY.md).

## Kotlin app (primary)

`app/` is the Android application (Compose UI, foreground dump service, class browser, diff, Metadata Doctor) and `core/` is the pure Kotlin/JVM dumper engine, also runnable on desktop. The product identity is **Hexa**, Android application ID `com.hexa.dump`; visual assets and the palette rationale are in [`branding/brand-identity.md`](branding/brand-identity.md). **CI builds one signed debug APK (artifact `hexa-android-debug`), verified with `apksigner` and `aapt2` badging (launcher icon + activity present); it has not yet been validated on a device.**

The GitHub Actions workflow is at the canonical GitHub path [`.github/workflows/build.yml`](.github/workflows/build.yml) (GitHub requires the `workflows` directory, plural). Push or open a pull request against `main`/`master`, or run it manually from Actions. It runs the `:core` tests, builds the debug APK, verifies the signature and icon, uploads `hexa-android-debug` as the single workflow artifact, and on failure surfaces compiler errors as annotations.

## Kotlin reference app: existing feature inventory

The following inventory describes the primary `app/` Kotlin implementation.

* **Pick a game three ways**
  * **Installed apps** – scans your installed apps, auto-detects IL2CPP (incl. split / OBB APKs)
    and shows only the ones that can be dumped.
  * **APK / XAPK / APKS / APKM / ZIP** – opens the archive in place (HTTP-style random access,
    no full extraction) and finds `libil2cpp.so` + `global-metadata.dat`, even across split APKs
    and even when the metadata was **renamed** (located by magic).
  * **Raw files** – a `libil2cpp.so` + `global-metadata.dat` pair, including memory dumps.
* **Kotlin reference outputs:** `dump.cs`, `il2cpp.h`, `script.json`, `stringliteral.json`, plus
  the `ida*.py` and `ghidra*.py` scripts. DummyDll (Fase 1 + Fase 2: interfaces, properties,
  attributes, constants, generics) is implemented in Kotlin; its Fase 2 output still awaits dnSpy
  validation; see [`PC_PARITY.md`](PC_PARITY.md).
* Runs in a **foreground service** so large games keep dumping when you leave the app, with a
  live progress + log screen using the expressive **loading indicator**.

## Features that go beyond the original

| Feature | Why it helps |
|---|---|
| **In-app class browser & search** | Browse namespaces/types, search methods, fields, string literals, by name, `0xRVA`, or `/regex/` — no need to open `dump.cs` in another app. |
| **One-tap code generators** | For any method: **Frida** (raw) and **frida-il2cpp-bridge** hook scripts, and a **C++ hook template** (Dobby / ShadowHook / And64InlineHook). For any type: C# source, C++ field-offset layout, and an **`offsets.h`** header. |
| **Dump diff** | Compare two dumps of the same game (e.g. after an update) — added/removed types, **moved method RVAs** and changed field offsets, with a shareable report. Perfect for porting cheats/mods across versions. |
| **Android packed relocations (APS2)** | Applies `DT_ANDROID_REL(A)` packed relocations that many modern `libil2cpp.so` builds use — files the original tool mis-reads are handled correctly. |
| **Structured index** | Every dump also produces a compact `index.i2dx` that powers the browser, search, diff and code-gen instantly without re-parsing. |
| **Metadata inspector** | Validates `global-metadata.dat`, reports version, section sizes and truncation before you dump. |
| **Memory-dump support** | The Kotlin core accepts a dumped `libil2cpp.so`; dump base address and pointer-mode controls live in Settings → Advanced. |
| **Material 3 Expressive UI** | Dynamic color (Android 12+), expressive motion & shapes, edge-to-edge, light/dark. |

## Project layout

```
Il2CppDumperDroid/
├── core/                    Pure Kotlin/JVM port of Il2CppDumper (no Android deps)
│   ├── …/core/io            Little-endian BinaryStream, UTF-8 writer matching .NET
│   ├── …/core/il2cpp        Metadata + Il2Cpp readers (v16–v31 and v39 / Unity 6)
│   ├── …/core/formats       ELF32/64, Mach-O (+FAT), PE, NSO (+LZ4), WebAssembly
│   ├── …/core/outputs       dump.cs / il2cpp.h / script.json writers
│   ├── …/core/extra         APK/ZIP reader, code generators, diff, search, index
│   └── …/core/cli           Desktop CLI (`./gradlew :core:run`)
├── app/                     Kotlin/Compose Android app
└── .github/workflows/       GitHub Actions Android build workflow
```

The `core` module has **zero Android dependencies** and is covered by JUnit tests that compare
its output byte-for-byte against the original C# tool.

## Building the Kotlin reference app

Requirements: JDK 17, Android SDK with platform 37 & build-tools 37 (Android Studio installs
these automatically).

```bash
# Debug APK  ->  app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug

# Release APK is unsigned unless you provide a signing key through environment variables.
# Never commit a keystore or put its password in build files.
export ANDROID_KEYSTORE_PATH="$HOME/keys/dumper-release.jks"
export ANDROID_KEYSTORE_PASSWORD="<your secret>"
export ANDROID_KEY_ALIAS="dumper"
export ANDROID_KEY_PASSWORD="<your secret>"
./gradlew :app:assembleRelease

# Run the dumper on a desktop (ELF/PE/Mach-O/NSO/WASM)
./gradlew :core:run --args="libil2cpp.so global-metadata.dat out/"

# Verify the port against the original tool's output
IL2CPP_SAMPLES=/path/to/samples ./gradlew :core:test
```

`compileSdk`/`targetSdk` is 37, `minSdk` is 26 (Android 8.0). Installed-app discovery requests broad package visibility; APK and raw-file workflows use Android's document picker. The app does not upload selected files. For Play Store distribution, review whether the installed-app scanner and `QUERY_ALL_PACKAGES` permission are justified by the store policy.

## Verification

The upstream project documents checks against the C# `Il2CppDumper 6.7.46` for metadata
**v24, v24.2, v27.1, v29 and v31**. Those sample comparisons were not independently rerun in
this workspace. **v39 (Unity 6)** support was written here after studying public references
(the format changes are documented in open-source pull requests); it is verified against a
synthetic v39 fixture in CI, not yet against a real Unity 6 game dump. The local Gradle test attempt could not finish because the daemon timed out or
exited under the available memory limit. See `SECURITY_REVIEW.md` for what was and was not
verified here.

## Credits & license

The Android app baseline was adapted from [sexy-shkebede/il2cppDroidDumper](https://github.com/sexy-shkebede/il2cppDroidDumper), commit `928613a`, with the user's confirmation of authorization. The dumping logic is attributed to **Perfare/Il2CppDumper**; its MIT notice is bundled at `core/src/main/resources/scripts/LICENSE-Il2CppDumper.txt`. Confirm all upstream rights and notices before redistributing. Use only on software you own or are authorized to analyze; respect its license and terms.
