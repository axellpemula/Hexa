using System.IO;

namespace Il2CppDumper
{
    public static class DummyAssemblyExporter
    {
        public static void Export(Il2CppExecutor il2CppExecutor, string outputDir, bool addToken)
        {
            var dummyDir = Path.Combine(outputDir, "DummyDll");
            if (Directory.Exists(dummyDir))
                Directory.Delete(dummyDir, true);
            Directory.CreateDirectory(dummyDir);
            var dummy = new DummyAssemblyGenerator(il2CppExecutor, addToken);
            foreach (var assembly in dummy.Assemblies)
            {
                var name = assembly.MainModule.Name.Replace('\\', '/').Split('/').LastOrDefault();
                if (string.IsNullOrWhiteSpace(name) || name is "." or ".." || name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0)
                    throw new InvalidDataException("Unsafe assembly filename in metadata.");
                var path = Path.Combine(dummyDir, name);
                using var stream = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None);
                assembly.Write(stream);
            }
        }
    }
}
