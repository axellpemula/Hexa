package dev.il2cpp.dumper.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dangerous
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.il2cpp.dumper.app.ui.MainViewModel
import dev.il2cpp.dumper.app.ui.Screen
import dev.il2cpp.dumper.app.ui.components.StatTile
import dev.il2cpp.dumper.app.ui.components.Tag
import dev.il2cpp.dumper.core.extra.MetadataCarver
import dev.il2cpp.dumper.core.extra.MetadataDoctor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataDoctorScreen(vm: MainViewModel, metaUri: String?) {
    val context = LocalContext.current
    var uri by rememberSaveable { mutableStateOf(metaUri) }
    val scope = rememberCoroutineScope()

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            uri = picked.toString()
        }
    }

    // Load bytes + diagnose off the main thread. Tri-state so a read failure is distinct from loading.
    val state by produceState<DoctorState>(initialValue = DoctorState.Loading, uri) {
        val u = uri
        value = DoctorState.Loading
        if (u == null) { value = DoctorState.Idle; return@produceState }
        value = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(u.toUri()).use { input ->
                    if (input == null) return@use DoctorState.Failed("Couldn't open the file. It may have moved, or its app still needs to download it.")
                    val bytes = input.readBytes()
                    if (bytes.size > MAX_BYTES) DoctorState.Failed("${bytes.size / 1024 / 1024} MB — too big to analyze. Real metadata stays under 64 MB.")
                    else DoctorState.Loaded(MetadataDoctor.diagnose(bytes), bytes)
                }
            } catch (e: Exception) {
                DoctorState.Failed(e.message ?: "Couldn't read that file.")
            }
        }
    }

    // --- extra operations: .so key recovery + memory-dump scan ---
    var extra by remember { mutableStateOf<ExtraState>(ExtraState.Idle) }
    var cancelRequested by remember { mutableStateOf(false) }
    var pendingBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingCarve by remember { mutableStateOf<CarveRequest?>(null) }
    var dumpSource by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(uri) {
        extra = ExtraState.Idle
        pendingBytes = null
        pendingCarve = null
        dumpSource = null
    }

    fun sizeOf(u: String): Long = runCatching {
        context.contentResolver.openFileDescriptor(u.toUri(), "r")?.use { it.statSize } ?: -1L
    }.getOrDefault(-1L)

    val soPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        val ct = (state as? DoctorState.Loaded)?.bytes
        if (picked != null && ct != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            cancelRequested = false
            extra = ExtraState.Running("Searching libil2cpp.so for a key…", null)
            scope.launch {
                val total = withContext(Dispatchers.IO) { sizeOf(picked.toString()) }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        MetadataDoctor.recoverWithSoKey(
                            ct,
                            { context.contentResolver.openInputStream(picked) },
                            soSize = total,
                            progress = { b ->
                                if (total > 0) extra = ExtraState.Running("Searching libil2cpp.so for a key…", b.toFloat() / total)
                            },
                            cancelled = { cancelRequested },
                        )
                    }
                }
                extra = when {
                    cancelRequested -> ExtraState.Idle
                    result.isSuccess -> ExtraState.SoDone(
                        result.getOrNull() ?: MetadataDoctor.SoKeySearch.NotFound("Key search failed.")
                    )
                    else -> ExtraState.Error(result.exceptionOrNull()?.message ?: "Key search failed.")
                }
            }
        }
    }

    val dumpPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            cancelRequested = false
            dumpSource = picked.toString()
            extra = ExtraState.Running("Scanning memory dump for AF1BB1FA…", null)
            scope.launch {
                val total = withContext(Dispatchers.IO) { sizeOf(picked.toString()) }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        MetadataCarver.scan(
                            open = { context.contentResolver.openInputStream(picked) },
                            totalSize = total,
                            progress = { b ->
                                if (total > 0) extra = ExtraState.Running("Scanning memory dump for AF1BB1FA…", b.toFloat() / total)
                            },
                            cancelled = { cancelRequested },
                        )
                    }
                }
                extra = when {
                    cancelRequested -> ExtraState.Idle
                    result.isSuccess -> ExtraState.CarveDone(result.getOrNull() ?: emptyList())
                    else -> ExtraState.Error(result.exceptionOrNull()?.message ?: "Scan failed.")
                }
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { dest ->
        val bytes = pendingBytes
        val carve = pendingCarve
        pendingBytes = null
        pendingCarve = null
        if (dest != null && (bytes != null || carve != null)) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        when {
                            bytes != null -> context.contentResolver.openOutputStream(dest)?.use { it.write(bytes) }
                            carve != null -> context.contentResolver.openInputStream(carve.sourceUri.toUri())?.use { src ->
                                context.contentResolver.openOutputStream(dest)?.use { out ->
                                    MetadataCarver.carveTo({ src }, carve.hit, out)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text("Metadata Doctor") },
                navigationIcon = { IconButton(onClick = { vm.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = state) {
                is DoctorState.Idle -> {
                    item { Intro() }
                    item {
                        Button(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                            Text("Pick global-metadata.dat")
                        }
                    }
                    item { ScanDumpButton { dumpPick.launch(arrayOf("*/*")) } }
                }
                is DoctorState.Loading -> item {
                    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text("Analyzing…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                is DoctorState.Failed -> {
                    item { FailedCard(s.message) }
                    item {
                        Button(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Pick another file")
                        }
                    }
                    item { ScanDumpButton { dumpPick.launch(arrayOf("*/*")) } }
                }
                is DoctorState.Loaded -> {
                    val d = s.diagnosis
                    item { VerdictHero(d) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatTile("%.2f".format(d.entropy), "entropy /8", Modifier.weight(1f))
                            StatTile("%.0f%%".format(d.zeroRatio * 100), "zero bytes", Modifier.weight(1f))
                        }
                    }
                    item { SignalsCard(d) }
                    if (d.verdict == MetadataDoctor.Verdict.VALID) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                StatTile(d.types.toString(), "types", Modifier.weight(1f))
                                StatTile(d.methods.toString(), "methods", Modifier.weight(1f))
                            }
                        }
                    }
                    item { AdviceCard(d.advice) }
                    // Recovery was already computed during diagnosis — present it directly, no re-read/re-search.
                    d.recovery?.let { rec ->
                        item {
                            RecoveredCard(rec) {
                                pendingBytes = rec.bytes
                                saveLauncher.launch("global-metadata.dat")
                            }
                        }
                    }
                    // Encrypted-ish files get the two extra routes up front.
                    if (d.recovery == null && d.verdict != MetadataDoctor.Verdict.VALID) {
                        if (!d.magicPresent && d.verdict != MetadataDoctor.Verdict.NOT_METADATA) {
                            item {
                                ExtraActionButton("Search libil2cpp.so for an XOR key") { soPick.launch(arrayOf("*/*")) }
                            }
                        }
                        item { ScanDumpButton { dumpPick.launch(arrayOf("*/*")) } }
                    }
                    item {
                        OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Analyze another file")
                        }
                    }
                }
            }

            // Results / progress of the extra operations, whatever the doctor state is.
            when (val e = extra) {
                is ExtraState.Idle -> {}
                is ExtraState.Running -> item { RunningCard(e) { cancelRequested = true } }
                is ExtraState.SoDone -> when (val s = e.search) {
                    is MetadataDoctor.SoKeySearch.Found -> item {
                        RecoveredCard(s.recovery) {
                            pendingBytes = s.recovery.bytes
                            saveLauncher.launch("global-metadata.dat")
                        }
                    }
                    is MetadataDoctor.SoKeySearch.UnsupportedVersion -> item {
                        InfoCard(
                            "Key found — metadata v${s.version} not supported yet",
                            "The key from this file decrypted the header to metadata v${s.version}, but this dumper currently supports v16–v31 and v39. That usually means a newer or uncommon Unity metadata version — the version tables need updating before a dump can run.",
                        )
                    }
                    is MetadataDoctor.SoKeySearch.NotFound -> item {
                        InfoCard(
                            "No key found in this file",
                            s.reason + " Next options: scan a process memory dump for the decrypted copy, or dump it from a rooted device.",
                        )
                    }
                }
                is ExtraState.CarveDone -> {
                    if (e.hits.isEmpty()) {
                        item {
                            InfoCard(
                                "No metadata in that file",
                                "No AF1BB1FA magic with a valid header turned up — the decrypted copy isn't in this dump.",
                            )
                        }
                    } else {
                        items(e.hits.size) { i ->
                            val hit = e.hits[i]
                            HitCard(hit) {
                                pendingCarve = CarveRequest(hit, dumpSource ?: return@HitCard)
                                saveLauncher.launch("global-metadata.dat")
                            }
                        }
                    }
                }
                is ExtraState.Error -> item { FailedCard(e.message) }
            }
        }
    }
}

private const val MAX_BYTES = 64L * 1024 * 1024

private sealed interface DoctorState {
    data object Idle : DoctorState
    data object Loading : DoctorState
    data class Failed(val message: String) : DoctorState
    data class Loaded(val diagnosis: MetadataDoctor.Diagnosis, val bytes: ByteArray) : DoctorState
}

private sealed interface ExtraState {
    data object Idle : ExtraState
    data class Running(val label: String, val fraction: Float?) : ExtraState
    data class SoDone(val search: MetadataDoctor.SoKeySearch) : ExtraState
    data class CarveDone(val hits: List<MetadataCarver.Hit>) : ExtraState
    data class Error(val message: String) : ExtraState
}

private data class CarveRequest(val hit: MetadataCarver.Hit, val sourceUri: String)

@Composable
private fun FailedCard(message: String) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Dangerous, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text("Couldn't read the file", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
private fun Intro() {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(20.dp)) {
            Icon(Icons.Rounded.HealthAndSafety, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(32.dp))
            Spacer(Modifier.height(10.dp))
            Text("Why won't it dump?", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                "Most dumpers reject the file because the game encrypted or obfuscated global-metadata.dat. Pick it to see which case you have. Simple ones recover automatically.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun VerdictHero(d: MetadataDoctor.Diagnosis) {
    val icon: ImageVector
    val container: Color
    val content: Color
    when (d.verdict) {
        MetadataDoctor.Verdict.VALID -> {
            icon = Icons.Rounded.CheckCircle; container = MaterialTheme.colorScheme.primaryContainer; content = MaterialTheme.colorScheme.onPrimaryContainer
        }
        MetadataDoctor.Verdict.FULLY_ENCRYPTED, MetadataDoctor.Verdict.NOT_METADATA -> {
            icon = Icons.Rounded.Dangerous; container = MaterialTheme.colorScheme.errorContainer; content = MaterialTheme.colorScheme.onErrorContainer
        }
        else -> {
            icon = Icons.Rounded.Warning; container = MaterialTheme.colorScheme.tertiaryContainer; content = MaterialTheme.colorScheme.onTertiaryContainer
        }
    }
    val bg by animateColorAsState(container, label = "bg")
    Card(shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = bg)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = content, modifier = Modifier.size(40.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(d.headline, style = MaterialTheme.typography.titleLarge, color = content)
                Text(verdictLabel(d.verdict), style = MaterialTheme.typography.labelLarge, color = content)
            }
        }
    }
}

private fun verdictLabel(v: MetadataDoctor.Verdict): String = when (v) {
    MetadataDoctor.Verdict.VALID -> "Ready to dump"
    MetadataDoctor.Verdict.UNSUPPORTED_VERSION -> "Genuine file, new version"
    MetadataDoctor.Verdict.TRUNCATED -> "Incomplete file"
    MetadataDoctor.Verdict.HEADER_SCRAMBLED -> "Header fields obfuscated"
    MetadataDoctor.Verdict.HEADER_OBFUSCATED -> "Header obfuscated"
    MetadataDoctor.Verdict.FULLY_ENCRYPTED -> "Encrypted — try the routes below"
    MetadataDoctor.Verdict.NOT_METADATA -> "Not metadata"
}

@Composable
private fun SignalsCard(d: MetadataDoctor.Diagnosis) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Signals", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            SignalRow("Magic AF1BB1FA", if (d.magicPresent) "present" else "missing", d.magicPresent)
            if (d.magicPresent) SignalRow("Version field", "${d.versionField}", d.versionSupported)
            SignalRow("File size", "${d.fileSize / 1024} KB", d.fileSize > 0x110)
            Spacer(Modifier.height(8.dp))
            Text("Entropy ${"%.2f".format(d.entropy)} / 8.0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { (d.entropy / 8.0).toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            if (d.markersFound.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Plaintext names visible:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    d.markersFound.forEach { Tag(it, container = MaterialTheme.colorScheme.surfaceContainerHigh, content = MaterialTheme.colorScheme.onSurface) }
                }
            }
        }
    }
}

@Composable
private fun SignalRow(label: String, value: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdviceCard(advice: List<String>) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("What to do", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            advice.forEachIndexed { i, line ->
                Row {
                    Text("${i + 1}. ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Text(line, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun RecoveredCard(rec: MetadataDoctor.Recovery, onSave: () -> Unit) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.width(10.dp))
                Text("Recovered valid metadata (v${rec.version})", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(4.dp))
            Text("Method: ${rec.method}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Save clean global-metadata.dat")
            }
        }
    }
}

@Composable
private fun ExtraActionButton(label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(label)
    }
}

@Composable
private fun ScanDumpButton(onClick: () -> Unit) = ExtraActionButton("Scan a memory dump for clean metadata", onClick)

@Composable
private fun RunningCard(e: ExtraState.Running, onCancel: () -> Unit) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(e.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (e.fraction != null) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { e.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.height(4.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

@Composable
private fun HitCard(hit: MetadataCarver.Hit, onSave: () -> Unit) {
    val sizeLabel = if (hit.size >= 1024 * 1024) "%.1f MB".format(hit.size / 1024.0 / 1024.0) else "${hit.size / 1024} KB"
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.width(10.dp))
                Text("Clean metadata found", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "offset 0x${hit.offset.toString(16)} · v${hit.version} · $sizeLabel",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer, fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Save global-metadata.dat")
            }
        }
    }
}
