package dev.il2cpp.dumper.app.ui.screens

import android.content.Intent
import android.net.Uri
import java.io.File
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hexa.dump.BuildConfig
import dev.il2cpp.dumper.app.data.SettingsPreset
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
        // imePadding keeps the viewport above the keyboard so a focused field is
        // scrolled in front of it instead of ending up behind it.
        LazyColumn(
            modifier = Modifier.imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 24.dp),
        ) {
            item { Group("Appearance") }
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    val modes = listOf(ThemeMode.SYSTEM to Icons.Rounded.PhoneAndroid, ThemeMode.LIGHT to Icons.Rounded.LightMode, ThemeMode.DARK to Icons.Rounded.DarkMode)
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
            item { Toggle("Copy disassembler scripts", "ida.py, ghidra.py, hopper…", s.generateScripts) { vm.updateSettings { it.copy(generateScripts = !it.generateScripts) } } }
            item { Toggle("Generate offsets.h", "C++ offsets header for all methods", s.generateOffsets) { vm.updateSettings { it.copy(generateOffsets = !it.generateOffsets) } } }
            item { Toggle("Generate dummy DLLs", "per-image .dll for browsing in dnSpy", s.generateDummyDll) { vm.updateSettings { it.copy(generateDummyDll = !it.generateDummyDll) } } }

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
                var pendingPath by remember { mutableStateOf<String?>(null) }
                var pickError by remember { mutableStateOf<String?>(null) }

                fun saveLocation(path: String) {
                    val writable = runCatching {
                        val d = File(path)
                        if (!d.isDirectory) d.mkdirs()
                        File(d, ".hexa_probe").writeText("ok")
                    }.isSuccess
                    runCatching { File(path, ".hexa_probe").delete() }
                    if (!writable) {
                        pickError = "Can't write to that folder — check All files access, then pick it again"
                        return
                    }
                    pickError = null
                    vm.updateSettings { it.copy(outputPath = path) }
                }

                val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                    val p = pendingPath
                    pendingPath = null
                    if (p == null) {
                        pickError = "Pick the folder again"
                        return@rememberLauncherForActivityResult
                    }
                    if (Environment.isExternalStorageManager()) saveLocation(p)
                    else pickError = "All-files access is required — enable it, then pick the folder again"
                }
                val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    val p = pendingPath
                    pendingPath = null
                    if (p == null) return@rememberLauncherForActivityResult
                    if (granted) saveLocation(p) else pickError = "Storage permission is required"
                }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    val path = pathFromTree(uri)
                    if (path == null) {
                        pickError = "Pick a folder on this device's storage"
                        return@rememberLauncherForActivityResult
                    }
                    val needsAllFiles = Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()
                    val needsWrite = Build.VERSION.SDK_INT < 30 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                        PackageManager.PERMISSION_GRANTED
                    when {
                        needsAllFiles -> {
                            pendingPath = path
                            val intent = Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            )
                            try {
                                allFilesLauncher.launch(intent)
                            } catch (e: android.content.ActivityNotFoundException) {
                                try {
                                    allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                } catch (e2: Exception) {
                                    pendingPath = null
                                    pickError = "Enable All files access for Hexa in system settings"
                                }
                            }
                        }
                        needsWrite -> {
                            pendingPath = path
                            writeLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                        else -> saveLocation(path)
                    }
                }

                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dump location", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (s.outputPath.isEmpty()) "App data only" else s.outputPath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (pickError != null) {
                            Text(pickError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (s.outputPath.isNotEmpty()) {
                        TextButton(onClick = { saveLocation("") }) { Text("Reset") }
                    }
                    TextButton(onClick = { picker.launch(null) }) { Text("Choose…") }
                }
            }

            item { Group("Preset") }
            item {
                val context = LocalContext.current
                var presetMsg by remember { mutableStateOf<String?>(null) }
                val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    val ok = runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(SettingsPreset.export(s).toByteArray(Charsets.UTF_8))
                        } ?: error("no stream")
                    }.isSuccess
                    presetMsg = if (ok) "Config saved" else "Couldn't write the file"
                }
                val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    val transform = runCatching {
                        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                            ?: error("no stream")
                        SettingsPreset.parse(text) ?: error("unrecognised")
                    }.getOrNull()
                    if (transform != null) {
                        vm.updateSettings(transform)
                        presetMsg = "Config loaded"
                    } else {
                        presetMsg = "That file isn't a Hexa config.json"
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dump options preset", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            presetMsg ?: "Share or load a config.json",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { exporter.launch("hexa-config.json") }) { Text("Export") }
                    TextButton(onClick = {
                        importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    }) { Text("Import") }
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

/** SAF tree URI → absolute path, only for the system externalstorage provider. */
private fun pathFromTree(uri: Uri): String? {
    if (uri.authority != "com.android.externalstorage.documents") return null
    val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val parts = id.split(':', limit = 2)
    if (parts.size != 2 || parts[1].isEmpty()) return null
    val base = if (parts[0] == "primary") Environment.getExternalStorageDirectory().absolutePath
               else "/storage/${parts[0]}"
    return "$base/${parts[1]}"
}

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
