package dev.il2cpp.dumper.app.data

import org.json.JSONObject

/**
 * Dump-options preset (config.json). Key names follow Il2CppDumper's PC config.json
 * so files travel both ways; unknown keys are ignored and absent keys keep current values.
 * Theme, dynamic color and output location are device-local and never exported.
 */
object SettingsPreset {
    fun export(s: AppSettings): String {
        val o = JSONObject()
        o.put("ForceIl2CppVersion", s.forceVersionOn)
        val v = s.forceVersion.toDoubleOrNull()
        if (v != null) o.put("ForceVersion", v) else o.put("ForceVersion", s.forceVersion)
        o.put("ForceDump", s.memoryDump)
        o.put("NoRedirectedPointer", s.noRedirectedPointer)
        o.put("DumpMethod", s.dumpMethod)
        o.put("DumpField", s.dumpField)
        o.put("DumpProperty", s.dumpProperty)
        o.put("DumpAttribute", s.dumpAttribute)
        o.put("DumpFieldOffset", s.dumpFieldOffset)
        o.put("DumpMethodOffset", s.dumpMethodOffset)
        o.put("DumpTypeDefIndex", s.dumpTypeDefIndex)
        o.put("GenerateStruct", s.generateStruct)
        o.put("GenerateScripts", s.generateScripts)
        o.put("GenerateOffsets", s.generateOffsets)
        o.put("GenerateDummyDll", s.generateDummyDll)
        o.put("DumpBaseAddress", s.dumpBaseAddress)
        o.put("CodeRegistration", s.codeRegistration)
        o.put("MetadataRegistration", s.metadataRegistration)
        return o.toString(2)
    }

    /** Applies the recognized keys; null when the text is not JSON or contains no known key. */
    fun parse(text: String): ((AppSettings) -> AppSettings)? {
        val o = try { JSONObject(text) } catch (e: Exception) { return null }
        var applied = 0
        val transform: (AppSettings) -> AppSettings = { s ->
            var n = s
            if (o.has("DumpMethod")) { n = n.copy(dumpMethod = o.optBoolean("DumpMethod")); applied++ }
            if (o.has("DumpField")) { n = n.copy(dumpField = o.optBoolean("DumpField")); applied++ }
            if (o.has("DumpProperty")) { n = n.copy(dumpProperty = o.optBoolean("DumpProperty")); applied++ }
            if (o.has("DumpAttribute")) { n = n.copy(dumpAttribute = o.optBoolean("DumpAttribute")); applied++ }
            if (o.has("DumpFieldOffset")) { n = n.copy(dumpFieldOffset = o.optBoolean("DumpFieldOffset")); applied++ }
            if (o.has("DumpMethodOffset")) { n = n.copy(dumpMethodOffset = o.optBoolean("DumpMethodOffset")); applied++ }
            if (o.has("DumpTypeDefIndex")) { n = n.copy(dumpTypeDefIndex = o.optBoolean("DumpTypeDefIndex")); applied++ }
            if (o.has("GenerateStruct")) { n = n.copy(generateStruct = o.optBoolean("GenerateStruct")) ; applied++ }
            if (o.has("GenerateScripts")) { n = n.copy(generateScripts = o.optBoolean("GenerateScripts")); applied++ }
            if (o.has("GenerateOffsets")) { n = n.copy(generateOffsets = o.optBoolean("GenerateOffsets")); applied++ }
            if (o.has("GenerateDummyDll")) { n = n.copy(generateDummyDll = o.optBoolean("GenerateDummyDll")); applied++ }
            if (o.has("ForceIl2CppVersion")) { n = n.copy(forceVersionOn = o.optBoolean("ForceIl2CppVersion")); applied++ }
            if (o.has("ForceVersion")) { n = n.copy(forceVersion = o.opt("ForceVersion").toString()); applied++ }
            if (o.has("ForceDump")) { n = n.copy(memoryDump = o.optBoolean("ForceDump")); applied++ }
            if (o.has("NoRedirectedPointer")) { n = n.copy(noRedirectedPointer = o.optBoolean("NoRedirectedPointer")); applied++ }
            if (o.has("DumpBaseAddress")) { n = n.copy(dumpBaseAddress = o.opt("DumpBaseAddress").toString()); applied++ }
            if (o.has("CodeRegistration")) { n = n.copy(codeRegistration = o.opt("CodeRegistration").toString()); applied++ }
            if (o.has("MetadataRegistration")) { n = n.copy(metadataRegistration = o.opt("MetadataRegistration").toString()); applied++ }
            n
        }
        transform(AppSettings())
        if (applied == 0) return null
        applied = 0
        return transform
    }
}
