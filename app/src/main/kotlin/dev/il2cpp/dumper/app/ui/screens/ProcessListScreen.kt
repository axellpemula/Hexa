package dev.il2cpp.dumper.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.il2cpp.dumper.app.root.ProcessDumpException
import dev.il2cpp.dumper.app.root.ProcessDumper
import dev.il2cpp.dumper.app.root.RootShell
import dev.il2cpp.dumper.app.root.RootStatus
import dev.il2cpp.dumper.app.root.RunningProcess
import dev.il2cpp.dumper.app.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root process dump picker: lists running apps and, on tap, copies the
 * game's libil2cpp.so + decrypted metadata out of live memory and hands
 * them to the normal dump pipeline. Without root access a Snackbar explains
 * that Hexa has not been granted root.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcessListScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val dumper = remember { ProcessDumper(context.applicationContext, vm.appsRepo) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var rootStatus by remember { mutableStateOf<RootStatus?>(null) }
    var loading by remember { mutableStateOf(false) }
    var processes by remember { mutableStateOf<List<RunningProcess>>(emptyList()) }
    var busyStage by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var listError by remember { mutableStateOf<String?>(null) }

    fun loadProcesses() {
        scope.launch {
            loading = true
            listError = null
            try {
                processes = withContext(Dispatchers.IO) { dumper.listRunningProcesses() }
            } catch (e: Exception) {
                // Surface the failure instead of spinning forever or showing a
                // misleading empty list: root commands are timeout-bounded, so
                // reaching here always carries a concrete reason.
                listError = e.message ?: "Could not list running apps"
                snackbarHostState.showSnackbar(listError ?: "Could not list running apps")
            } finally {
                loading = false
            }
        }
    }

    fun checkRootAndLoad() {
        scope.launch {
            rootStatus = null
            // reset() first: a shell built while access was denied is a plain
            // non-root sh and must be dropped so Retry can re-ask Superuser.
            val status = withContext(Dispatchers.IO) {
                RootShell.reset()
                RootShell.ensureRoot()
            }
            rootStatus = status
            if (status == RootStatus.GRANTED) {
                loadProcesses()
            } else {
                snackbarHostState.showSnackbar(
                    "Hexa has not been granted root access. Allow Hexa in Magisk/SuperSU, then tap Retry."
                )
            }
        }
    }

    fun startDump(process: RunningProcess) {
        scope.launch {
            busyStage = "Reading memory of ${process.label}…" to -1f
            try {
                val files = withContext(Dispatchers.IO) {
                    dumper.dumpToFiles(process) { text, fraction -> busyStage = text to fraction }
                }
                busyStage = null
                vm.startProcessDump(files)
            } catch (e: ProcessDumpException) {
                busyStage = null
                snackbarHostState.showSnackbar(e.message ?: "Process dump failed")
            } catch (e: Exception) {
                busyStage = null
                snackbarHostState.showSnackbar(e.message ?: "Process dump failed")
            }
        }
    }

    LaunchedEffect(Unit) { checkRootAndLoad() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Running processes") },
                navigationIcon = {
                    IconButton(onClick = { vm.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = {
                    if (rootStatus == RootStatus.GRANTED) {
                        IconButton(
                            onClick = { loadProcesses() },
                            enabled = !loading && busyStage == null,
                        ) { Icon(Icons.Rounded.Refresh, "Refresh") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
            when {
                busyStage != null -> {
                    val (text, fraction) = busyStage!!
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (fraction >= 0f) {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        } else {
                            CircularProgressIndicator()
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                rootStatus == null -> {
                    CenteredStatus("Checking root access…")
                }
                rootStatus == RootStatus.DENIED -> {
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Rounded.Lock, null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Root access required", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Hexa hasn't been granted root access, so it can't read a running game's memory. " +
                                "Allow Hexa in your root manager (Magisk/SuperSU), then tap Retry.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { checkRootAndLoad() }) { Text("Retry") }
                    }
                }
                loading -> {
                    CenteredStatus("Listing running apps…")
                }
                listError != null -> {
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Rounded.Warning, null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Couldn't list running apps", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            listError ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { checkRootAndLoad() }) { Text("Retry") }
                    }
                }
                processes.isEmpty() -> {
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("No running apps found.", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Open a game first and leave it running, then come back here and refresh.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { loadProcesses() }) { Text("Refresh") }
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(processes, key = { it.packageName }) { process ->
                            ProcessRow(process, onClick = { startDump(process) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredStatus(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProcessRow(process: RunningProcess, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(process.packageName) {
        runCatching {
            val d = context.packageManager.getApplicationIcon(process.packageName)
            val bmp = android.graphics.Bitmap.createBitmap(
                d.intrinsicWidth.coerceIn(1, 144), d.intrinsicHeight.coerceIn(1, 144),
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            val canvas = android.graphics.Canvas(bmp)
            d.setBounds(0, 0, canvas.width, canvas.height); d.draw(canvas)
            bmp.asImageBitmap()
        }.getOrNull()
    }
    ListItem(
        headlineContent = { Text(process.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                "${process.packageName} · PID ${process.pid}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                if (icon != null) Image(icon, null, Modifier.size(44.dp))
                else Icon(Icons.Rounded.Refresh, null)
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}
