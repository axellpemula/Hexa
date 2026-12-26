using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection.Metadata;
using System.Reflection.PortableExecutable;
using Android.Runtime;
using Java.Interop;
using ICSharpCode.Decompiler;
using ICSharpCode.Decompiler.CSharp;
using ICSharpCode.Decompiler.Metadata;
using ICSharpCode.Decompiler.TypeSystem;

namespace Hexa.Decompiler;

/// <summary>
/// JNI-callable facade over the ILSpy decompiler engine. The [Register]
/// name fixes the Java stub class name; [Export] on the methods makes the
/// .NET Android build generate real Java stub methods (plain C# methods
/// would only register the type, not be callable from Java). Kotlin calls
/// the stub reflectively (DecompilerBridge), so the exact generated shape
/// is not a compile-time dependency of the app module.
/// Only JNI-friendly signatures (string / string[]) are exposed.
/// </summary>
[Register("com/hexa/decompiler/DecompilerFacade")]
public sealed class DecompilerFacade : Java.Lang.Object
{
    /// <summary>
    /// All type definitions in the assembly at <paramref name="dllPath"/>,
    /// in ILSpy full-name format (nested types joined with '+'), sorted.
    /// Works for real managed assemblies and for il2cpp dummy DLLs alike —
    /// both are plain ECMA-335 metadata at this layer.
    /// </summary>
    [Export]
    public string[] ListTypes(string dllPath)
    {
        using var stream = File.OpenRead(dllPath);
        using var peReader = new PEReader(stream);
        if (!peReader.HasMetadata)
        {
            return Array.Empty<string>();
        }

        var reader = peReader.GetMetadataReader();
        var names = new List<string>();
        foreach (var handle in reader.TypeDefinitions)
        {
            names.Add(FullName(reader, reader.GetTypeDefinition(handle)));
        }

        names.Sort(StringComparer.Ordinal);
        return names.ToArray();
    }

    /// <summary>
    /// Decompiles one type (ILSpy full name) to C# source text.
    /// <paramref name="searchDir"/> (may be empty) plus the DLL's own
    /// directory are searched for referenced assemblies, so sibling DLLs
    /// (UnityEngine.*, other dummy DLLs in the same folder) resolve.
    /// Unresolvable references degrade to warnings in the output rather
    /// than failures (ThrowOnAssemblyResolveErrors = false).
    /// </summary>
    [Export]
    public string DecompileType(string dllPath, string fullTypeName, string searchDir)
    {
        var settings = new DecompilerSettings
        {
            ThrowOnAssemblyResolveErrors = false
        };
        using var peFile = new PEFile(dllPath);
        var resolver = new UniversalAssemblyResolver(dllPath, false, null);
        var ownDir = Path.GetDirectoryName(dllPath);
        if (!string.IsNullOrEmpty(ownDir))
        {
            resolver.AddSearchDirectory(ownDir);
        }

        if (!string.IsNullOrEmpty(searchDir) && searchDir != ownDir)
        {
            resolver.AddSearchDirectory(searchDir);
        }

        var decompiler = new CSharpDecompiler(peFile, resolver, settings);
        return decompiler.DecompileTypeAsString(new FullTypeName(fullTypeName));
    }

    private static string FullName(MetadataReader reader, TypeDefinition typeDef)
    {
        var parts = new List<string> { reader.GetString(typeDef.Name) };
        var declaring = typeDef.GetDeclaringType();
        while (!declaring.IsNil)
        {
            var dt = reader.GetTypeDefinition(declaring);
            parts.Insert(0, reader.GetString(dt.Name));
            declaring = dt.GetDeclaringType();
        }

        var ns = reader.GetString(typeDef.Namespace);
        var nested = string.Join("+", parts);
        return string.IsNullOrEmpty(ns) ? nested : ns + "." + nested;
    }
}
