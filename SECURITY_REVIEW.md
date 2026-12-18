# Security review (initial pass)

Scope: static review of the Kotlin Android app and engine (an earlier pass also covered the MAUI/.NET path, removed from the repo on 2026-12-18 — history in git). This is not a formal security audit. No game samples were supplied and no runtime/device validation was completed.

## Changes made
- Removed the predictable release-keystore password fallback from the Kotlin project; signing now requires explicit environment variables.
- Disabled Android app backup in the Kotlin prototype.
- Reduced Gradle/test heap sizes and disabled parallel execution for constrained environments.
- Preserved upstream Perfare attribution (MIT notice bundled with the Kotlin core).
- Added ZIP central-directory/entry-count bounds, checked nested archive windows/entry offsets, and capped Kotlin archive extraction.

## Remaining review items
- The app requests `QUERY_ALL_PACKAGES` for installed-app scanning. It reveals app inventory; confirm it is justified for store policy.
- Fuzz malformed ZIP64, unusual metadata, oversized entries, and malformed IL2CPP binaries before public release. CRC validation and broad parser fuzzing remain future work.
- Confirm local dump retention, deletion, and exported archive contents on-device before using it with sensitive target files.
- Run DummyDll outputs through independent .NET assembly readers (dnSpy/ILSpy) on representative fixtures.

## Build and tests
- Kotlin `:core:compileKotlin` and `:core:test` pass in CI on every build (sample-dependent tests skip without fixtures).
