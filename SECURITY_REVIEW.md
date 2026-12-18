# Security review (initial pass)

Scope: static review of the earlier Kotlin Android prototype and the new MAUI/.NET engine path. This is not a formal security audit. No game samples were supplied and no runtime/device validation was completed.

## Changes made
- Removed the predictable release-keystore password fallback from the Kotlin project; signing now requires explicit environment variables.
- Disabled Android app backup in the Kotlin prototype.
- Reduced Gradle/test heap sizes and disabled parallel execution for constrained environments.
- Kept the Perfare MIT notice in the .NET engine source and preserved upstream attribution.
- Added ZIP central-directory/entry-count bounds, checked nested archive windows/entry offsets, capped Kotlin archive extraction and capped .NET file/entry copy at 1 GiB.
- `DummyAssemblyExporter` now uses an explicit output directory and sanitizes generated assembly filenames rather than changing process working directory.

## Remaining review items
- The older Kotlin prototype requests `QUERY_ALL_PACKAGES` for installed-app scanning. It reveals app inventory; the new MAUI app does not implement that scanner.
- Fuzz malformed ZIP64, unusual metadata, oversized entries, and malformed IL2CPP binaries before public release. CRC validation and broad parser fuzzing remain future work.
- Confirm local dump retention, deletion, and exported archive contents on-device before using it with sensitive target files.
- Run DummyDll outputs through independent .NET assembly readers (dnSpy/ILSpy) on representative fixtures.

## Build and tests
- Kotlin `:core:compileKotlin` succeeded and `:core:test` passed 10 tests; 7 sample-dependent tests were skipped.
- .NET engine `dotnet-engine/Il2CppDumper.Engine.csproj` builds successfully under .NET 10; three inherited CA2022 warnings remain in NSO/LZ4 reads.
- The MAUI C# app compiled to `Dumper.Mobile.dll`. APK packaging did not finish: D8 exceeded the workspace command timeout. No APK or device test is claimed.
- D8 used the installed Android SDK 36 / JDK 21; a local build environment with adequate time/resources is still needed for APK packaging and runtime validation.
