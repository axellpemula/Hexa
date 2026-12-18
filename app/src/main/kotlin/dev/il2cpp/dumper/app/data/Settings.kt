package dev.il2cpp.dumper.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val dumpMethod: Boolean = true,
    val dumpField: Boolean = true,
    val dumpProperty: Boolean = true,
    val dumpAttribute: Boolean = true,
    val dumpFieldOffset: Boolean = true,
    val dumpMethodOffset: Boolean = true,
    val dumpTypeDefIndex: Boolean = true,
    val generateStruct: Boolean = true,
    val generateScripts: Boolean = true,
    val generateOffsets: Boolean = true,
    val generateDummyDll: Boolean = false,
    // Advanced controls (hard games)
    val forceVersionOn: Boolean = false,
    val forceVersion: String = "24.3",
    val memoryDump: Boolean = false,
    val dumpBaseAddress: String = "",
    val noRedirectedPointer: Boolean = false,
    val codeRegistration: String = "",
    val metadataRegistration: String = "",
    // Output: absolute dumps root ("" = default app data)
    val outputPath: String = "",
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val theme = intPreferencesKey("theme_mode")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val dumpMethod = booleanPreferencesKey("dump_method")
        val dumpField = booleanPreferencesKey("dump_field")
        val dumpProperty = booleanPreferencesKey("dump_property")
        val dumpAttribute = booleanPreferencesKey("dump_attribute")
        val dumpFieldOffset = booleanPreferencesKey("dump_field_offset")
        val dumpMethodOffset = booleanPreferencesKey("dump_method_offset")
        val dumpTypeDefIndex = booleanPreferencesKey("dump_typedef_index")
        val generateStruct = booleanPreferencesKey("generate_struct")
        val generateScripts = booleanPreferencesKey("generate_scripts")
        val generateOffsets = booleanPreferencesKey("generate_offsets")
        val generateDummyDll = booleanPreferencesKey("generate_dummy_dll")
        val forceVersionOn = booleanPreferencesKey("force_version_on")
        val forceVersion = stringPreferencesKey("force_version")
        val memoryDump = booleanPreferencesKey("memory_dump")
        val dumpBaseAddress = stringPreferencesKey("dump_base_address")
        val noRedirectedPointer = booleanPreferencesKey("no_redirected_pointer")
        val codeRegistration = stringPreferencesKey("code_registration")
        val metadataRegistration = stringPreferencesKey("metadata_registration")
        val outputPath = stringPreferencesKey("output_path")
    }

    private fun read(p: Preferences) = AppSettings(
        themeMode = ThemeMode.entries[p[Keys.theme] ?: 0],
        dynamicColor = p[Keys.dynamic] ?: true,
        dumpMethod = p[Keys.dumpMethod] ?: true,
        dumpField = p[Keys.dumpField] ?: true,
        dumpProperty = p[Keys.dumpProperty] ?: true,
        dumpAttribute = p[Keys.dumpAttribute] ?: true,
        dumpFieldOffset = p[Keys.dumpFieldOffset] ?: true,
        dumpMethodOffset = p[Keys.dumpMethodOffset] ?: true,
        dumpTypeDefIndex = p[Keys.dumpTypeDefIndex] ?: true,
        generateStruct = p[Keys.generateStruct] ?: true,
        generateScripts = p[Keys.generateScripts] ?: true,
        generateOffsets = p[Keys.generateOffsets] ?: true,
        generateDummyDll = p[Keys.generateDummyDll] ?: false,
        forceVersionOn = p[Keys.forceVersionOn] ?: false,
        forceVersion = p[Keys.forceVersion] ?: "24.3",
        memoryDump = p[Keys.memoryDump] ?: false,
        dumpBaseAddress = p[Keys.dumpBaseAddress] ?: "",
        noRedirectedPointer = p[Keys.noRedirectedPointer] ?: false,
        codeRegistration = p[Keys.codeRegistration] ?: "",
        metadataRegistration = p[Keys.metadataRegistration] ?: "",
        outputPath = p[Keys.outputPath] ?: "",
    )

    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> read(p) }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val n = transform(read(p))
            p[Keys.theme] = n.themeMode.ordinal
            p[Keys.dynamic] = n.dynamicColor
            p[Keys.dumpMethod] = n.dumpMethod
            p[Keys.dumpField] = n.dumpField
            p[Keys.dumpProperty] = n.dumpProperty
            p[Keys.dumpAttribute] = n.dumpAttribute
            p[Keys.dumpFieldOffset] = n.dumpFieldOffset
            p[Keys.dumpMethodOffset] = n.dumpMethodOffset
            p[Keys.dumpTypeDefIndex] = n.dumpTypeDefIndex
            p[Keys.generateStruct] = n.generateStruct
            p[Keys.generateScripts] = n.generateScripts
            p[Keys.generateOffsets] = n.generateOffsets
            p[Keys.generateDummyDll] = n.generateDummyDll
            p[Keys.forceVersionOn] = n.forceVersionOn
            p[Keys.forceVersion] = n.forceVersion
            p[Keys.memoryDump] = n.memoryDump
            p[Keys.dumpBaseAddress] = n.dumpBaseAddress
            p[Keys.noRedirectedPointer] = n.noRedirectedPointer
            p[Keys.codeRegistration] = n.codeRegistration
            p[Keys.metadataRegistration] = n.metadataRegistration
            p[Keys.outputPath] = n.outputPath
        }
    }
}

/** Hex text ("0x…" or bare) to a Long; blank/invalid = 0 (auto). */
private fun parseHex0(s: String): Long =
    s.trim().removePrefix("0x").removePrefix("0X").takeIf { it.isNotEmpty() }?.toLongOrNull(16) ?: 0L

fun AppSettings.toDumpConfig() = dev.il2cpp.dumper.core.Config(
    dumpMethod = dumpMethod,
    dumpField = dumpField,
    dumpProperty = dumpProperty,
    dumpAttribute = dumpAttribute,
    dumpFieldOffset = dumpFieldOffset,
    dumpMethodOffset = dumpMethodOffset,
    dumpTypeDefIndex = dumpTypeDefIndex,
    generateStruct = generateStruct,
    generateIndex = true,
    copyScripts = generateScripts,
    generateOffsetsHeader = generateOffsets,
    generateDummyDll = generateDummyDll,
    forceIl2CppVersion = forceVersionOn,
    forceVersion = forceVersion.toDoubleOrNull() ?: 24.3,
    forceDump = memoryDump,
    noRedirectedPointer = noRedirectedPointer,
    dumpBaseAddress = parseHex0(dumpBaseAddress),
    manualCodeRegistration = parseHex0(codeRegistration),
    manualMetadataRegistration = parseHex0(metadataRegistration),
)
