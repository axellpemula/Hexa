using System.IO.Compression;
using Il2CppDumper.Mobile;

var root = Path.Combine(Path.GetTempPath(), "archive-resolver-tests-" + Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(root);
try
{
    var cache = Path.Combine(root, "cache");
    Directory.CreateDirectory(cache);

    // A regular APK containing the expected architecture and canonical metadata name.
    var apk = Path.Combine(root, "base.apk");
    CreateArchive(apk, ("lib/arm64-v8a/libil2cpp.so", [0x7F, 0x45, 0x4C, 0x46, 1, 2, 3, 4]),
        ("assets/bin/Data/Managed/Metadata/global-metadata.dat", MakeMetadata(29)));
    var regular = await ArchiveInputResolver.ResolveAsync(apk, cache);
    Assert(regular.Abi == "arm64-v8a", "prefers arm64 ABI");
    Assert(regular.MetadataVersion == 29, "reads metadata version");
    Assert(File.Exists(regular.BinaryPath) && File.Exists(regular.MetadataPath), "extracts resolved pair");

    // An XAPK-like ZIP with a nested APK.
    var nestedApk = Path.Combine(root, "nested.apk");
    CreateArchive(nestedApk, ("lib/armeabi-v7a/libil2cpp.so", [1, 2, 3, 4, 5, 6, 7, 8]),
        ("assets/bin/Data/Managed/Metadata/global-metadata.dat", MakeMetadata(27)));
    var bundle = Path.Combine(root, "bundle.xapk");
    using (var output = ZipFile.Open(bundle, ZipArchiveMode.Create))
    {
        var e = output.CreateEntry("nested.apk");
        await using var target = e.Open();
        await using var source = File.OpenRead(nestedApk);
        await source.CopyToAsync(target);
    }
    var nested = await ArchiveInputResolver.ResolveAsync(bundle, cache);
    Assert(nested.Abi == "armeabi-v7a" && nested.MetadataVersion == 27, "resolves nested APK from XAPK");

    // Split APKs may place the executable and metadata in different files.
    var splitLib = Path.Combine(root, "split-config.arm64_v8a.apk");
    CreateArchive(splitLib, ("lib/arm64-v8a/libil2cpp.so", [9, 8, 7, 6, 5, 4, 3, 2]));
    var splitMeta = Path.Combine(root, "split-base.apk");
    CreateArchive(splitMeta, ("assets/bin/Data/Managed/Metadata/global-metadata.dat", MakeMetadata(24)));
    var split = await ArchiveInputResolver.ResolveManyAsync([splitLib, splitMeta], cache);
    Assert(split.Abi == "arm64-v8a" && split.MetadataVersion == 24, "combines separate split APK entries");

    // Some protected builds rename metadata while retaining the IL2CPP metadata header.
    var renamed = Path.Combine(root, "renamed-metadata.apk");
    CreateArchive(renamed, ("lib/arm64-v8a/libil2cpp.so", [1, 3, 5, 7, 2, 4, 6, 8]),
        ("assets/bin/Data/Managed/Metadata/resource.dat", MakeMetadata(31)));
    var renamedPair = await ArchiveInputResolver.ResolveAsync(renamed, cache);
    Assert(renamedPair.MetadataVersion == 31 && renamedPair.MetadataLabel.EndsWith("resource.dat"), "detects renamed metadata by header");

    var shortDiagnosis = Il2CppDumper.MetadataDoctor.Diagnose(new byte[32]);
    Assert(shortDiagnosis.Verdict == "NOT_METADATA", "doctor rejects a too-small file");
    var unsupported = new byte[512];
    BitConverter.GetBytes(0xFAB11BAFu).CopyTo(unsupported, 0);
    BitConverter.GetBytes(99).CopyTo(unsupported, 4);
    Assert(Il2CppDumper.MetadataDoctor.Diagnose(unsupported).Verdict == "UNSUPPORTED_VERSION", "doctor identifies unsupported metadata versions");

    Console.WriteLine("PASS: archive cases and basic Metadata Doctor classifications.");
}
finally
{
    try { Directory.Delete(root, recursive: true); } catch { }
}

static byte[] MakeMetadata(int version)
{
    var bytes = new byte[32];
    BitConverter.GetBytes(0xFAB11BAFu).CopyTo(bytes, 0);
    BitConverter.GetBytes(version).CopyTo(bytes, 4);
    return bytes;
}

static void CreateArchive(string path, params (string Name, byte[] Data)[] entries)
{
    using var archive = ZipFile.Open(path, ZipArchiveMode.Create);
    foreach (var (name, data) in entries)
    {
        var entry = archive.CreateEntry(name);
        using var stream = entry.Open();
        stream.Write(data);
    }
}

static void Assert(bool condition, string description)
{
    if (!condition) throw new InvalidOperationException("Test failed: " + description);
}
