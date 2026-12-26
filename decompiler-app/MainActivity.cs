using Android.App;

namespace Hexa.Decompiler.Host;

/// <summary>
/// Throwaway launcher activity. This project is never installed as an app;
/// it exists only so the .NET Android SDK runs its runtime-bearing build
/// pipeline (assembly store, runtime .so files, Java callable wrappers)
/// whose outputs are hand-assembled into a host AAR for the Kotlin app
/// (Stage 0b). See dotnet/android#13787.
/// </summary>
[Activity(Label = "Hexa Decompiler Host", MainLauncher = true)]
public sealed class MainActivity : Activity
{
}
