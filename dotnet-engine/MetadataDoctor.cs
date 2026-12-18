using System.Buffers.Binary;
using System.Text;

namespace Il2CppDumper;

/// <summary>Diagnoses common IL2CPP metadata problems and only returns recovery bytes if the engine parses them.</summary>
public static class MetadataDoctor
{
    private const uint Magic = 0xFAB11BAF;
    private const int RecoveryLimit = 16 * 1024 * 1024;
    private static readonly byte[] MagicBytes = [0xAF, 0x1B, 0xB1, 0xFA];
    private static readonly string[] Markers = ["mscorlib", "Assembly-CSharp", "UnityEngine", "System.", "<Module>", ".ctor", "netstandard", "PlayerPrefs"];
    private static readonly int[] CandidateVersions = [31, 29, 27, 24, 23, 22, 21, 19];

    public sealed record Diagnosis(
        string Verdict, string Headline, long FileSize, bool MagicPresent, int Version,
        double ZeroRatio, double Entropy, IReadOnlyList<string> MarkersFound,
        int Images, int Types, int Methods, string Advice,
        byte[] RecoveryBytes = null, string RecoveryMethod = null);

    public static Diagnosis Diagnose(byte[] bytes)
    {
        ArgumentNullException.ThrowIfNull(bytes);
        var zeros = ZeroRatio(bytes);
        var entropy = Entropy(bytes);
        var text = Encoding.Latin1.GetString(bytes, 0, Math.Min(bytes.Length, 4 * 1024 * 1024));
        var found = Markers.Where(text.Contains).ToArray();
        if (bytes.Length < 0x110)
            return Result("NOT_METADATA", "File terlalu kecil untuk metadata IL2CPP", bytes, false, 0, zeros, entropy, found,
                "Pastikan file yang dipilih adalah global-metadata.dat hasil ekstraksi lengkap.");

        var magic = BinaryPrimitives.ReadUInt32LittleEndian(bytes);
        var version = BinaryPrimitives.ReadInt32LittleEndian(bytes.AsSpan(4));
        if (magic == Magic)
        {
            if (version is < 16 or > 31)
                return Result("UNSUPPORTED_VERSION", $"Magic valid, tetapi versi metadata {version} tidak didukung", bytes, true, version, zeros, entropy, found,
                    "File tampak seperti metadata IL2CPP. Versi engine yang tersedia mendukung versi 16–31.");
            try
            {
                var metadata = Parse(bytes);
                return new Diagnosis("VALID", $"Metadata valid (v{metadata.Version})", bytes.LongLength, true, version,
                    zeros, entropy, found, metadata.imageDefs.Length, metadata.typeDefs.Length, metadata.methodDefs.Length,
                    "Pasangkan dengan libil2cpp.so yang berasal dari build aplikasi yang sama.");
            }
            catch (EndOfStreamException e)
            {
                return Result("TRUNCATED", "Metadata tampak terpotong", bytes, true, version, zeros, entropy, found,
                    "Ekstrak ulang berkas dari APK atau salinan sumber; parser berhenti sebelum seluruh tabel selesai dibaca. " + e.Message);
            }
            catch (Exception e)
            {
                return Result("HEADER_SCRAMBLED", "Magic dan versi ada, tetapi header/tabel metadata tidak dapat dibaca", bytes, true, version, zeros, entropy, found,
                    "Berkas mungkin terpotong atau header-nya diacak oleh protektor. Coba dump metadata yang sudah didekripsi dari memori. " + e.Message);
            }
        }

        var recovered = TryRecover(bytes);
        if (recovered is not null)
            return new Diagnosis("HEADER_OBFUSCATED", "Transformasi sederhana dapat dipulihkan", bytes.LongLength, false, version,
                zeros, entropy, found, 0, 0, 0, "Pemulihan diverifikasi dengan parser IL2CPP. Simpan salinan hasil; file asli tidak diubah.",
                recovered.Value.Bytes, recovered.Value.Method);

        if (found.Length > 0 && entropy < 7.5)
            return Result("HEADER_OBFUSCATED", "Header tidak standar, tetapi beberapa teks metadata masih terbaca", bytes, false, version, zeros, entropy, found,
                "Pemulihan otomatis tidak menemukan transformasi sederhana yang valid. Coba metadata hasil dump memori.");
        return Result("FULLY_ENCRYPTED", "Tidak ditemukan header atau teks metadata yang dapat dikenali", bytes, false, version, zeros, entropy, found,
            "Bisa jadi file terenkripsi, salah file, atau format tidak dikenal. Enkripsi yang sebenarnya tidak dapat dipulihkan dari file ini saja; gunakan dump metadata yang sudah didekripsi dari memori.");
    }

    private static Diagnosis Result(string verdict, string headline, byte[] bytes, bool magic, int version,
        double zeros, double entropy, IReadOnlyList<string> markers, string advice) =>
        new(verdict, headline, bytes.LongLength, magic, version, zeros, entropy, markers, 0, 0, 0, advice);

    private static double ZeroRatio(byte[] bytes)
    {
        var n = Math.Min(bytes.Length, 2 * 1024 * 1024);
        if (n == 0) return 0;
        var count = 0;
        for (var i = 0; i < n; i++) if (bytes[i] == 0) count++;
        return (double)count / n;
    }

    private static double Entropy(byte[] bytes)
    {
        var n = Math.Min(bytes.Length, 2 * 1024 * 1024);
        if (n == 0) return 0;
        var counts = new int[256];
        for (var i = 0; i < n; i++) counts[bytes[i]]++;
        double entropy = 0;
        foreach (var count in counts)
        {
            if (count == 0) continue;
            var p = (double)count / n;
            entropy -= p * Math.Log2(p);
        }
        return entropy;
    }

    private static Metadata Parse(byte[] bytes) => new(new MemoryStream(bytes, writable: false));

    private static bool IsValid(byte[] bytes)
    {
        try
        {
            var metadata = Parse(bytes);
            if (metadata.imageDefs.Length == 0) return false;
            return metadata.imageDefs.Take(5).All(image => metadata.GetStringFromIndex(image.nameIndex).EndsWith(".dll", StringComparison.OrdinalIgnoreCase));
        }
        catch { return false; }
    }

    private static (byte[] Bytes, string Method)? TryRecover(byte[] bytes)
    {
        if (bytes.Length < 0x110 || bytes.Length > RecoveryLimit || IsValid(bytes)) return null;

        var currentVersion = BinaryPrimitives.ReadInt32LittleEndian(bytes.AsSpan(4));
        var candidates = (currentVersion is >= 16 and <= 31 ? new[] { currentVersion }.Concat(CandidateVersions) : CandidateVersions).Distinct();
        foreach (var candidate in candidates)
        {
            var fixedBytes = bytes.ToArray();
            MagicBytes.CopyTo(fixedBytes, 0);
            BinaryPrimitives.WriteInt32LittleEndian(fixedBytes.AsSpan(4), candidate);
            if (IsValid(fixedBytes)) return (fixedBytes, $"restored magic/version {candidate}");
        }

        var singleKey = (byte)(bytes[0] ^ MagicBytes[0]);
        if (singleKey != 0)
        {
            var candidate = Xor(bytes, [singleKey]);
            if (IsValid(candidate)) return (candidate, $"single-byte XOR 0x{singleKey:X2}");
        }

        // Bounded repeating-key XOR probe, only for files small enough to avoid large transient allocations.
        var sample = Math.Min(bytes.Length, 2 * 1024 * 1024);
        var counts = new int[256];
        for (var period = 2; period <= 32; period++)
        {
            var key = new byte[period];
            for (var slot = 0; slot < period; slot++)
            {
                Array.Clear(counts, 0, counts.Length);
                for (var i = slot; i < sample; i += period) counts[bytes[i]]++;
                var best = 0;
                for (var b = 1; b < counts.Length; b++) if (counts[b] > counts[best]) best = b;
                key[slot] = (byte)best;
            }
            for (var i = 0; i < Math.Min(4, period); i++) key[i] = (byte)(bytes[i] ^ MagicBytes[i]);
            if (key.All(k => k == 0)) continue;
            var candidate = Xor(bytes, key);
            if (IsValid(candidate)) return (candidate, $"repeating-key XOR ({period} bytes)");
        }
        return null;
    }

    private static byte[] Xor(byte[] bytes, byte[] key)
    {
        var result = new byte[bytes.Length];
        for (var i = 0; i < bytes.Length; i++) result[i] = (byte)(bytes[i] ^ key[i % key.Length]);
        return result;
    }
}
