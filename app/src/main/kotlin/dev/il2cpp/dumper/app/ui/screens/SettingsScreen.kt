package dev.il2cpp.dumper.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hexa.dump.BuildConfig
import dev.il2cpp.dumper.app.data.ThemeMode
import dev.il2cpp.dumper.app.ui.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { androidx.compose.material3.TopAppBar(title = { Text("Settings") }) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 120.dp)) {
            item { Group("Appearance") }
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    val modes = listOf(ThemeMode.SYSTEM to Icons.Rounded.SettingsBrightness, ThemeMode.LIGHT to Icons.Rounded.LightMode, ThemeMode.DARK to Icons.Rounded.DarkMode)
                    modes.forEachIndexed { i, (mode, icon) ->
                        SegmentedButton(
                            selected = s.themeMode == mode,
                            onClick = { vm.updateSettings { it.copy(themeMode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                            icon = { Icon(icon, null, Modifier.height(18.dp)) },
                        ) { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                    }
                }
            }
            item {
                Toggle("Dynamic color", "Use the wallpaper palette (Android 12+)", s.dynamicColor, Icons.Rounded.Palette) {
                    vm.updateSettings { it.copy(dynamicColor = !it.dynamicColor) }
                }
            }

            item { Group("What to dump") }
            item { Toggle("Methods", null, s.dumpMethod) { vm.updateSettings { it.copy(dumpMethod = !it.dumpMethod) } } }
            item { Toggle("Fields", null, s.dumpField) { vm.updateSettings { it.copy(dumpField = !it.dumpField) } } }
            item { Toggle("Properties", null, s.dumpProperty) { vm.updateSettings { it.copy(dumpProperty = !it.dumpProperty) } } }
            item { Toggle("Attributes", null, s.dumpAttribute) { vm.updateSettings { it.copy(dumpAttribute = !it.dumpAttribute) } } }
            item { Toggle("Field offsets", null, s.dumpFieldOffset) { vm.updateSettings { it.copy(dumpFieldOffset = !it.dumpFieldOffset) } } }
            item { Toggle("Method offsets (RVA)", null, s.dumpMethodOffset) { vm.updateSettings { it.copy(dumpMethodOffset = !it.dumpMethodOffset) } } }
            item { Toggle("TypeDefIndex comments", null, s.dumpTypeDefIndex) { vm.updateSettings { it.copy(dumpTypeDefIndex = !it.dumpTypeDefIndex) } } }

            item { Group("Extra outputs") }
            item { Toggle("Generate il2cpp.h + script.json", "structs for IDA / Ghidra / Binary Ninja", s.generateStruct) { vm.updateSettings { it.copy(generateStruct = !it.generateStruct) } } }
            item { Toggle("Copy disassembler scripts", "ida.py, ghidra.py, Il2CppBinaryNinja…", s.generateScripts) { vm.updateSettings { it.copy(generateScripts = !it.generateScripts) } } }
            item { Toggle("Generate offsets.h", "C++ offsets header for all methods", s.generateOffsets) { vm.updateSettings { it.copy(generateOffsets = !it.generateOffsets) } } }

            item { Group("Advanced") }
            item { Toggle("Force IL2CPP version", "Use a fixed version instead of the detected one", s.forceVersionOn) {
                vm.updateSettings { it.copy(forceVersionOn = !it.forceVersionOn) }
            } }
            if (s.forceVersionOn) item {
                Field(s.forceVersion, "Version", "24.3") { v -> vm.updateSettings { it.copy(forceVersion = v) } }
            }
            item { Toggle("Treat as memory dump", "For dumps taken from process memory", s.memoryDump) {
                vm.updateSettings { it.copy(memoryDump = !it.memoryDump) }
            } }
            if (s.memoryDump) {
                item { Field(s.dumpBaseAddress, "Base address (hex)", "0x7100000000") { v -> vm.updateSettings { it.copy(dumpBaseAddress = v) } } }
                item { Toggle("No redirected pointer", "Skip the pointer reload step", s.noRedirectedPointer) {
                    vm.updateSettings { it.copy(noRedirectedPointer = !it.noRedirectedPointer) }
                } }
            }
            item { Field(s.codeRegistration, "CodeRegistration (hex)", "0x0 = auto") { v -> vm.updateSettings { it.copy(codeRegistration = v) } } }
            item { Field(s.metadataRegistration, "MetadataRegistration (hex)", "0x0 = auto") { v -> vm.updateSettings { it.copy(metadataRegistration = v) } } }

            item { Group("Output") }
            item {
                val context = LocalContext.current
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri != null) {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                        vm.updateSettings { it.copy(outputTreeUri = uri.toString()) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dump location", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (s.outputTreeUri.isEmpty()) "App data only"
                            else "Copies to ${treeLabel(s.outputTreeUri)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (s.outputTreeUri.isNotEmpty()) {
                        TextButton(onClick = { vm.updateSettings { it.copy(outputTreeUri = "") } }) { Text("Reset") }
                    }
                    TextButton(onClick = { picker.launch(null) }) { Text("Choose…") }
                }
            }

            item { Group("About") }
            item {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Hexa · IL2CPP workbench", style = MaterialTheme.typography.titleSmall)
                    Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("Kotlin port of Perfare's Il2CppDumper 6.7.46. See PC_PARITY.md for gaps vs the desktop tool.", 
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Group(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
}

@Composable
private fun Field(value: String, label: String, hint: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(hint) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** "primary:Download/Hexa" → "Download/Hexa" for the settings summary line. */
private fun treeLabel(uri: String): String = runCatching {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(uri))
    if (':' in id) id.substringAfter(':') else id
}.getOrDefault("chosen folder")

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}
