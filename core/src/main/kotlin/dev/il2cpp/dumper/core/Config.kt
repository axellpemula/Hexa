package dev.il2cpp.dumper.core

/** Port of Config.cs; defaults follow the config.json shipped with Il2CppDumper. */
data class Config(
    val dumpMethod: Boolean = true,
    val dumpField: Boolean = true,
    val dumpProperty: Boolean = true,
    val dumpAttribute: Boolean = true,
    val dumpFieldOffset: Boolean = true,
    val dumpMethodOffset: Boolean = true,
    val dumpTypeDefIndex: Boolean = true,
    val generateStruct: Boolean = true,
    val forceIl2CppVersion: Boolean = false,
    val forceVersion: Double = 24.3,
    val forceDump: Boolean = false,
    val noRedirectedPointer: Boolean = false,
    // ---- extensions ----
    /** Build the structured index used by the class browser / diff / code generators. */
    val generateIndex: Boolean = true,
    /** Copy IDA / Ghidra / Binary Ninja helper scripts next to script.json. */
    val copyScripts: Boolean = true,
    /** Write per-image dummy .dll files (DummyDll/) for browsing in dnSpy. */
    val generateDummyDll: Boolean = false,
    /** Generate frida-il2cpp offsets + C++ offsets header for all methods. */
    val generateOffsetsHeader: Boolean = true,
    /** Base address of a memory dump (0 = not a memory dump / continue as normal file). */
    val dumpBaseAddress: Long = 0L,
    /** Manual CodeRegistration; both manual registrations non-zero skip auto search. */
    val manualCodeRegistration: Long = 0L,
    /** Manual MetadataRegistration (used together with [manualCodeRegistration]). */
    val manualMetadataRegistration: Long = 0L,
)
