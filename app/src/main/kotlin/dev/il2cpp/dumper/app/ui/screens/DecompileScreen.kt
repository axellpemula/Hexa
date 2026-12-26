package dev.il2cpp.dumper.app.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.il2cpp.dumper.app.decompile.DecompilerBridge
import dev.il2cpp.dumper.app.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Minimal dnSpy-like browser over the embedded ILSpy engine (Stage 0/1):
 * pick a .dll, list its types, tap a type to see decompiled C#.
 * Works for managed assemblies (real IL bodies) and il2cpp dummy DLLs
 * (signatures with stub bodies).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecompileScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var engineReady by remember { mutableStateOf<Boolean?>(null) }
    var dllFile by remember { mutableStateOf<File?>(null) }
    var types by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<Pair<String, String>?>(null) }
    var diagTail by remember { mutableStateOf<List<String>>(emptyList()) }

    suspend fun refreshDiag() {
        diagTail = withContext(Dispatchers.IO) {
            DecompilerBridge.markerTail(context.applicationContext, 6)
        }
    }

    fun loadTypes() {
        val file = dllFile ?: return
        scope.launch {
            busy = "Reading types…"
            DecompilerBridge.logStep(context.applicationContext, "screen:loadTypes tap")
            try {
                val result = withContext(Dispatchers.IO) { DecompilerBridge.listTypes(file.absolutePath) }
                types = result
                DecompilerBridge.logStep(context.applicationContext, "screen:loadTypes done count=${result.size}")
                if (result.isEmpty()) {
                    snackbarHostState.showSnackbar("No types found in ${file.name} — is it a .NET assembly?")
                }
            } catch (e: Throwable) {
                DecompilerBridge.logStep(context.applicationContext, "screen:loadTypes error ${e.message}")
                snackbarHostState.showSnackbar(e.message ?: "Could not read types")
            } finally {
                busy = null
                refreshDiag()
            }
        }
    }

    fun openType(typeName: String) {
        val file = dllFile ?: return
        scope.launch {
            busy = "Decompiling $typeName…"
            try {
                val source = withContext(Dispatchers.IO) {
                    DecompilerBridge.decompileType(file.absolutePath, typeName, file.parent ?: "")
                }
                code = typeName to source
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "Decompile failed")
            } finally {
                busy = null
            }
        }
    }

    val pickDll = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        DecompilerBridge.logStep(
            context.applicationContext,
            "screen:pick result=${if (uri == null) "cancelled" else "chosen"}",
        )
        if (uri != null) {
            scope.launch {
                busy = "Copying DLL…"
                try {
                    val copied = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "decompile_input").apply { mkdirs() }
                        val name = queryDisplayName(context, uri)
                            .replace('/', '_').replace('\\', '_').ifBlank { "assembly.dll" }
                        val target = File(dir, name)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().buffered().use { out -> input.copyTo(out) }
                        } ?: throw IllegalStateException("Cannot open the selected file")
                        target
                    }
                    dllFile = copied
                    types = emptyList()
                    code = null
                    DecompilerBridge.logStep(
                        context.applicationContext,
                        "screen:copy done ${copied.name} bytes=${copied.length()}",
                    )
                } catch (e: Throwable) {
                    DecompilerBridge.logStep(context.applicationContext, "screen:copy error ${e.message}")
                    snackbarHostState.showSnackbar(e.message ?: "Could not open DLL")
                } finally {
                    busy = null
                    refreshDiag()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // Runtime init must happen before the facade class is touched: its
        // static block registers with the .NET runtime. Failures surface as
        // a Snackbar with the concrete reason; a marker stuck at "calling
        // LoadApplication" from a previous run means the process died
        // inside the native runtime call (hard crash, not catchable in
        // Java) — say so instead of silently retrying into the same crash.
        val appCtx = context.applicationContext
        val prevMarker = DecompilerBridge.lastInitMarker(appCtx)
        if (prevMarker == "init:calling LoadApplication" || prevMarker == "init:start") {
            snackbarHostState.showSnackbar(
                "Previous attempt died during .NET runtime init at step: $prevMarker"
            )
        }
        val initError = runCatching { DecompilerBridge.init(appCtx) }.exceptionOrNull()
        engineReady = initError == null && DecompilerBridge.isAvailable()
        if (initError != null) {
            snackbarHostState.showSnackbar(initError.message ?: "Decompiler runtime failed to start")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Decompile DLL") },
                navigationIcon = {
                    IconButton(onClick = { vm.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Column(
            Modifier
                .padding(top = pad.calculateTopPadding())
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            when (engineReady) {
                null -> Text(
                    "Checking decompiler engine…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                false -> Text(
                    "Decompiler engine is not available on this device/ABI (experimental build).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                true -> Spacer(Modifier.height(12.dp))
            }

            Button(
                onClick = { pickDll.launch(arrayOf("*/*")) },
                enabled = busy == null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Pick a .dll") }

            dllFile?.let { file ->
                Spacer(Modifier.height(8.dp))
                Text(
                    file.name,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            busy?.let { stage ->
                Row(
                    Modifier.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stage, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            val currentCode = code
            if (currentCode != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { code = null }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to types")
                    }
                    Text(
                        currentCode.first,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 24.dp),
                    ) {
                        Text(
                            currentCode.second,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { loadTypes() },
                    enabled = dllFile != null && busy == null && engineReady == true,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Load types") }

                if (types.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${types.size} types",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(types, key = { it }) { typeName ->
                            ListItem(
                                headlineContent = {
                                    Text(
                                        typeName,
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                                modifier = Modifier.fillMaxWidth().clickable { openType(typeName) },
                            )
                        }
                    }
                } else if (dllFile == null) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "Pick a managed or dummy .dll, then load its types. Tap a type to see decompiled C#.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (diagTail.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Diagnostics (cache/decompiler-init.log):\n" + diagTail.joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) return cursor.getString(idx) ?: ""
    }
    return uri.lastPathSegment ?: ""
}
