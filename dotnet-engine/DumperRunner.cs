using System;
using System.IO;
using System.Linq;

namespace Il2CppDumper;

/// <summary>Callable dump pipeline for a mobile UI; desktop console prompts become explicit options.</summary>
public static class DumperRunner
{
    public static void Run(
        string binaryPath,
        string metadataPath,
        string outputDirectory,
        Config config,
        ulong dumpAddress = 0,
        ulong codeRegistration = 0,
        ulong metadataRegistration = 0,
        int fatArchitectureIndex = 0,
        Action<string> log = null,
        CancellationToken cancellationToken = default)
    {
        void CheckCancelled() => cancellationToken.ThrowIfCancellationRequested();
        void WriteLog(string message)
        {
            Console.WriteLine(message);
            log?.Invoke(message);
        }

        CheckCancelled();
        if (!File.Exists(binaryPath)) throw new FileNotFoundException("IL2CPP binary not found.", binaryPath);
        if (!File.Exists(metadataPath)) throw new FileNotFoundException("Metadata file not found.", metadataPath);
        EnsureInputSize(binaryPath);
        EnsureInputSize(metadataPath);
        Directory.CreateDirectory(outputDirectory);

        CheckCancelled();
        var metadataBytes = File.ReadAllBytes(metadataPath);
        CheckCancelled();
        var metadata = new Metadata(new MemoryStream(metadataBytes));
        WriteLog($"Metadata Version: {metadata.Version}");

        CheckCancelled();
        var binaryBytes = File.ReadAllBytes(binaryPath);
        CheckCancelled();
        if (binaryBytes.Length < 8) throw new InvalidDataException("IL2CPP binary is too small.");
        var magic = BitConverter.ToUInt32(binaryBytes, 0);
        using var binaryStream = new MemoryStream(binaryBytes);
        Il2Cpp il2Cpp;
        switch (magic)
        {
            case 0x6D736100:
                il2Cpp = new WebAssembly(binaryStream).CreateMemory();
                break;
            case 0x304F534E:
                il2Cpp = new NSO(binaryStream).UnCompress();
                break;
            case 0x905A4D:
                il2Cpp = new PE(binaryStream);
                break;
            case 0x464C457F:
                il2Cpp = binaryBytes[4] == 2 ? new Elf64(binaryStream) : new Elf(binaryStream);
                break;
            case 0xCAFEBABE:
            case 0xBEBAFECA:
            {
                var fat = new MachoFat(new MemoryStream(binaryBytes));
                if (fatArchitectureIndex < 0 || fatArchitectureIndex >= fat.fats.Length)
                    throw new ArgumentOutOfRangeException(nameof(fatArchitectureIndex), "Choose a valid FAT Mach-O slice.");
                var selected = fat.fats[fatArchitectureIndex];
                var sliceBytes = fat.GetMacho(fatArchitectureIndex);
                var sliceStream = new MemoryStream(sliceBytes);
                il2Cpp = selected.magic == 0xFEEDFACF ? new Macho64(sliceStream) : new Macho(sliceStream);
                break;
            }
            case 0xFEEDFACF:
                il2Cpp = new Macho64(binaryStream);
                break;
            case 0xFEEDFACE:
                il2Cpp = new Macho(binaryStream);
                break;
            default:
                throw new NotSupportedException("Unsupported IL2CPP executable format.");
        }

        var version = config.ForceIl2CppVersion ? config.ForceVersion : metadata.Version;
        il2Cpp.SetProperties(version, metadata.metadataUsagesCount);
        WriteLog($"IL2CPP Version: {il2Cpp.Version}");
        if (config.ForceDump || il2Cpp.CheckDump())
        {
            if (il2Cpp is ElfBase elf && dumpAddress != 0)
            {
                il2Cpp.ImageBase = dumpAddress;
                il2Cpp.IsDumped = true;
                if (!config.NoRedirectedPointer) elf.Reload();
            }
            else if (il2Cpp is not ElfBase)
            {
                il2Cpp.IsDumped = true;
            }
        }

        CheckCancelled();
        WriteLog("Searching registrations...");
        var found = il2Cpp.PlusSearch(metadata.methodDefs.Count(x => x.methodIndex >= 0), metadata.typeDefs.Length, metadata.imageDefs.Length);
        if (!found) found = il2Cpp.Search();
        if (!found) found = il2Cpp.SymbolSearch();
        if (!found)
        {
            if (codeRegistration == 0 || metadataRegistration == 0)
                throw new InvalidOperationException("Automatic search failed. Enter CodeRegistration and MetadataRegistration in Advanced settings.");
            il2Cpp.Init(codeRegistration, metadataRegistration);
        }
        CheckCancelled();
        if (il2Cpp.Version >= 27 && il2Cpp.IsDumped)
        {
            var typeDef = metadata.typeDefs[0];
            var il2CppType = il2Cpp.types[typeDef.byvalTypeIndex];
            metadata.ImageBase = il2CppType.data.typeHandle - metadata.header.typeDefinitionsOffset;
        }

        var executor = new Il2CppExecutor(metadata, il2Cpp);
        CheckCancelled();
        new Il2CppDecompiler(executor).Decompile(config, outputDirectory);
        CheckCancelled();
        if (config.GenerateStruct)
            new StructGenerator(executor).WriteScript(outputDirectory);
        CheckCancelled();
        if (config.GenerateDummyDll)
            DummyAssemblyExporter.Export(executor, outputDirectory, config.DummyDllAddToken);
        CheckCancelled();
        WriteLog("Dump complete.");
    }

    private static void EnsureInputSize(string path)
    {
        const long maxBytes = 1L * 1024 * 1024 * 1024;
        var length = new FileInfo(path).Length;
        if (length <= 0 || length > maxBytes)
            throw new InvalidDataException($"Input file must be between 1 byte and {maxBytes} bytes.");
    }
}
