using System.IO.Compression;

namespace Il2CppDumper.Mobile;

internal static class ArchiveInputResolver
{
    private const long MaxEntryBytes = 1L * 1024 * 1024 * 1024;
    private const int MaxEntries = 100_000;
    private static readonly string[] AbiPriority = ["arm64-v8a", "armeabi-v7a", "x86_64", "x86", "armeabi"];

    private sealed record LibRef(string ArchivePath, string EntryName, string Abi, long Length);
    private sealed record MetadataRef(string ArchivePath, string EntryName, long Length, int Version, bool Named);
    internal sealed record ExtractedPair(string BinaryPath, string MetadataPath, string BinaryLabel, string MetadataLabel, int MetadataVersion, string Abi);

    internal static Task<ExtractedPair> ResolveAsync(string rootArchivePath, string cacheDirectory, CancellationToken cancellationToken = default) =>
        ResolveManyAsync([rootArchivePath], cacheDirectory, cancellationToken);

    internal static async Task<ExtractedPair> ResolveManyAsync(IEnumerable<string> rootArchivePaths, string cacheDirectory, CancellationToken cancellationToken = default)
    {
        var roots = rootArchivePaths.Where(File.Exists).Distinct(StringComparer.Ordinal).ToList();
        if (roots.Count == 0) throw new FileNotFoundException("No readable APK files were found.");
        if (roots.Count > 100) throw new InvalidDataException("Select no more than 100 APK/ZIP files at once.");
        var archivePaths = new List<string>(roots);
        var nestedRoot = Path.Combine(cacheDirectory, "nested-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(nestedRoot);
        try
        {
            var nestedCount = 0;
            foreach (var rootArchivePath in roots)
            {
                cancellationToken.ThrowIfCancellationRequested();
                using var root = ZipFile.OpenRead(rootArchivePath);
                if (root.Entries.Count > MaxEntries) throw new InvalidDataException("Archive contains too many entries.");
                foreach (var entry in root.Entries)
                {
                    cancellationToken.ThrowIfCancellationRequested();
                    if (entry.FullName.EndsWith('/') || entry.FullName.EndsWith('\\')) continue;
                    if (!entry.FullName.EndsWith(".apk", StringComparison.OrdinalIgnoreCase) &&
                        !entry.FullName.EndsWith(".zip", StringComparison.OrdinalIgnoreCase)) continue;
                    if (++nestedCount > 100) throw new InvalidDataException("Archive contains too many nested APK/ZIP files.");
                    if (entry.Length <= 0 || entry.Length > MaxEntryBytes) continue;
                    var nestedPath = Path.Combine(nestedRoot, nestedCount.ToString("D3") + "-" + Guid.NewGuid().ToString("N") + ".zip");
                    await using var input = entry.Open();
                    await using var output = File.Create(nestedPath);
                    var copied = await CopyBoundedAsync(input, output, MaxEntryBytes, cancellationToken);
                    if (copied != entry.Length) throw new InvalidDataException("Nested archive size did not match its directory record.");
                    archivePaths.Add(nestedPath);
                }
            }

            var libs = new List<LibRef>();
            var metadata = new List<MetadataRef>();
            foreach (var archivePath in archivePaths)
            {
                cancellationToken.ThrowIfCancellationRequested();
                using var archive = ZipFile.OpenRead(archivePath);
                if (archive.Entries.Count > MaxEntries) throw new InvalidDataException("Nested archive contains too many entries.");
                foreach (var entry in archive.Entries)
                {
                    if (entry.FullName.EndsWith('/')) continue;
                    var normalized = entry.FullName.Replace('\\', '/');
                    if (entry.Length < 0 || entry.Length > MaxEntryBytes) continue;
                    if (TryGetAbi(normalized, out var abi))
                        libs.Add(new LibRef(archivePath, entry.FullName, abi, entry.Length));

                    var named = normalized.EndsWith("global-metadata.dat", StringComparison.OrdinalIgnoreCase);
                    var plausibleRename = !named && (normalized.StartsWith("assets/", StringComparison.OrdinalIgnoreCase) || normalized.Contains("/Data/", StringComparison.OrdinalIgnoreCase)) &&
                        !normalized.EndsWith(".so", StringComparison.OrdinalIgnoreCase) && !normalized.EndsWith(".dex", StringComparison.OrdinalIgnoreCase) &&
                        !normalized.EndsWith(".png", StringComparison.OrdinalIgnoreCase) && !normalized.EndsWith(".ogg", StringComparison.OrdinalIgnoreCase);
                    if (!named && !plausibleRename) continue;
                    var version = await ReadMetadataVersionAsync(entry, cancellationToken);
                    if (version is >= 16 and <= 40) metadata.Add(new MetadataRef(archivePath, entry.FullName, entry.Length, version, named));
                }
            }

            var libChoice = libs.OrderBy(x => Array.IndexOf(AbiPriority, x.Abi) is var rank && rank >= 0 ? rank : 999).FirstOrDefault();
            var metadataChoice = metadata.OrderByDescending(x => x.Named).ThenByDescending(x => x.Version).FirstOrDefault();
            if (libChoice is null || metadataChoice is null)
                throw new InvalidDataException("Tidak ditemukan pasangan libil2cpp.so dan global-metadata.dat yang valid di APK/bundle.");

            var outputDir = Path.Combine(cacheDirectory, "resolved-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(outputDir);
            var binaryPath = Path.Combine(outputDir, "libil2cpp.so");
            var metadataPath = Path.Combine(outputDir, "global-metadata.dat");
            await ExtractEntryAsync(libChoice.ArchivePath, libChoice.EntryName, binaryPath, cancellationToken);
            await ExtractEntryAsync(metadataChoice.ArchivePath, metadataChoice.EntryName, metadataPath, cancellationToken);
            return new ExtractedPair(binaryPath, metadataPath, libChoice.EntryName, metadataChoice.EntryName, metadataChoice.Version, libChoice.Abi);
        }
        finally
        {
            try { Directory.Delete(nestedRoot, recursive: true); } catch { }
        }
    }

    private static bool TryGetAbi(string path, out string abi)
    {
        abi = "";
        var parts = path.Split('/', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length < 3 || parts[^1] != "libil2cpp.so" || parts[^3] != "lib") return false;
        abi = parts[^2];
        return AbiPriority.Contains(abi, StringComparer.Ordinal);
    }

    private static async Task<int> ReadMetadataVersionAsync(ZipArchiveEntry entry, CancellationToken cancellationToken)
    {
        await using var stream = entry.Open();
        var header = new byte[8];
        var offset = 0;
        while (offset < header.Length)
        {
            var read = await stream.ReadAsync(header.AsMemory(offset, header.Length - offset), cancellationToken);
            if (read == 0) return -1;
            offset += read;
        }
        var magic = BitConverter.ToUInt32(header, 0);
        if (magic != 0xFAB11BAF) return -1;
        return BitConverter.ToInt32(header, 4);
    }

    private static async Task ExtractEntryAsync(string archivePath, string entryName, string target, CancellationToken cancellationToken)
    {
        using var archive = ZipFile.OpenRead(archivePath);
        var entry = archive.GetEntry(entryName) ?? throw new InvalidDataException("Archive entry disappeared during extraction.");
        if (entry.Length <= 0 || entry.Length > MaxEntryBytes) throw new InvalidDataException("APK entry exceeds the 1 GiB safety limit.");
        await using var input = entry.Open();
        await using var output = File.Create(target);
        var copied = await CopyBoundedAsync(input, output, MaxEntryBytes, cancellationToken);
        if (copied != entry.Length) throw new InvalidDataException("Extracted file size did not match its directory record.");
    }

    private static async Task<long> CopyBoundedAsync(Stream input, Stream output, long limit, CancellationToken cancellationToken)
    {
        var buffer = new byte[64 * 1024];
        long total = 0;
        while (true)
        {
            var read = await input.ReadAsync(buffer.AsMemory(), cancellationToken);
            if (read == 0) return total;
            if (read > limit - total) throw new InvalidDataException("Archive entry exceeds the safety limit.");
            await output.WriteAsync(buffer.AsMemory(0, read), cancellationToken);
            total += read;
        }
    }
}
