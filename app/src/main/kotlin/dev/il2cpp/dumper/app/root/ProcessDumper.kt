package dev.il2cpp.dumper.app.root

import android.content.Context
import dev.il2cpp.dumper.app.data.DumpInput
import dev.il2cpp.dumper.app.data.InstalledAppsRepository
import dev.il2cpp.dumper.core.extra.MetadataCarver
import java.io.File
import java.io.FileInputStream

/** A running app's main process, labelled for display. */
data class RunningProcess(val pid: Int, val packageName: String, val label: String)

/** One `[start, end)` line of `/proc/<pid>/maps`. */
data class MapRegion(val start: Long, val end: Long, val perms: String, val path: String) {
    val size: Long get() = end - start
    val isWritable: Boolean get() = perms.startsWith("rw")
    val isAnonymous: Boolean get() = path.isEmpty() || path.startsWith("[anon")
}

/**
 * Dumps IL2CPP binaries straight out of a running process.
 *
 * The target's memory is copied with the bundled native helper
 * (`libmemdump.so`, run under su): the libil2cpp.so span becomes the binary
 * (its base address comes from `/proc/<pid>/maps`), and the decrypted
 * global-metadata image is carved out of the dumped memory with
 * [MetadataCarver] — the same code path used for on-disk dumps. The result
 * is handed to the regular dump pipeline as [DumpInput.Files].
 *
 * All functions block; call them off the main thread.
 */
class ProcessDumper(private val context: Context, private val apps: InstalledAppsRepository) {

    private val helperPath: String
        get() = File(context.applicationInfo.nativeLibraryDir, HELPER_NAME).absolutePath

    /**
     * Main processes of installed apps that are currently running, matched
     * against PackageManager labels. Two strategies are tried in order:
     *
     *  1. `ps -A -o PID,ARGS` — a single simple command. ARGS is the full
     *     cmdline (unlike NAME/comm, truncated to 15 chars), so its first
     *     token is the package name.
     *  2. `/proc` scan — PIDs from a shell glob, then each
     *     `/proc/<pid>/cmdline` in small `head -c 512` batches under a hard
     *     timeout (a batch whose read wedges is skipped after the shell is
     *     rebuilt).
     *
     * If neither strategy matches anything, a [ProcessDumpException]
     * summarising what each strategy saw is thrown so the UI can show the
     * concrete failure instead of an empty list.
     */
    fun listRunningProcesses(): List<RunningProcess> {
        val installed = apps.list(includeSystem = true).associateBy({ it.packageName }, { it.label })
        if (installed.isEmpty()) return emptyList()

        val attempts = ArrayList<String>()

        var viaPs: Map<String, RunningProcess> = emptyMap()
        try {
            viaPs = listViaPs(installed)
        } catch (e: Exception) {
            attempts += "ps: ${e.message ?: e.javaClass.simpleName}"
        }
        if (viaPs.isNotEmpty()) return viaPs.values.sortedBy { it.label.lowercase() }
        if (attempts.none { it.startsWith("ps:") }) attempts += "ps: 0 matches"

        var viaProc: Map<String, RunningProcess> = emptyMap()
        try {
            viaProc = listViaProc(installed)
        } catch (e: Exception) {
            attempts += "proc: ${e.message ?: e.javaClass.simpleName}"
        }
        if (viaProc.isNotEmpty()) return viaProc.values.sortedBy { it.label.lowercase() }
        if (attempts.none { it.startsWith("proc:") }) attempts += "proc: 0 matches"

        throw ProcessDumpException("No running apps matched. ${attempts.joinToString("; ")}")
    }

    private fun listViaPs(installed: Map<String, String>): Map<String, RunningProcess> {
        val res = RootShell.suExec("ps -A -o PID,ARGS", timeoutMs = 15_000L)
        if (res.code != 0) {
            val detail = res.err.firstOrNull()?.trim().orEmpty()
            throw ProcessDumpException("ps exited ${res.code}" + if (detail.isEmpty()) "" else ": $detail")
        }
        val byPackage = HashMap<String, RunningProcess>()
        for (raw in res.out) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("PID")) continue
            val sp = line.indexOfFirst { it.isWhitespace() }
            if (sp < 0) continue
            val pid = line.substring(0, sp).toIntOrNull() ?: continue
            val token = line.substring(sp + 1).trim().substringBefore(' ').trim()
            consider(byPackage, installed, pid, token)
        }
        return byPackage
    }

    private fun listViaProc(installed: Map<String, String>): Map<String, RunningProcess> {
        val pidResult = RootShell.suExec("echo /proc/[0-9]*", timeoutMs = 10_000L)
        if (pidResult.code != 0) {
            throw ProcessDumpException("listing /proc exited ${pidResult.code}")
        }
        val pids = pidResult.out.joinToString(" ")
            .split(Regex("\\s+"))
            .mapNotNull { it.removePrefix("/proc/").toIntOrNull() }
        val byPackage = HashMap<String, RunningProcess>()
        for (chunk in pids.chunked(BATCH_SIZE)) {
            val ids = chunk.joinToString(" ")
            val cmd = "for p in $ids; do printf '%s=' \$p; head -c 512 /proc/\$p/cmdline 2>/dev/null; printf '\\n'; done"
            val res = try {
                RootShell.suExec(cmd, timeoutMs = BATCH_TIMEOUT_MS)
            } catch (e: SuTimeoutException) {
                if (RootShell.ensureRoot() != RootStatus.GRANTED) throw e
                continue
            }
            if (res.code != 0) {
                throw ProcessDumpException("reading cmdlines exited ${res.code}")
            }
            for (line in res.out) {
                // "<pid>=<cmdline with NUL separators>"
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val pid = line.substring(0, eq).toIntOrNull() ?: continue
                val token = line.substring(eq + 1)
                    .split('\u0000').first().substringBefore(' ').trim()
                consider(byPackage, installed, pid, token)
            }
        }
        return byPackage
    }

    /** Keeps the lowest PID per package; main processes only (see token filters). */
    private fun consider(
        byPackage: MutableMap<String, RunningProcess>,
        installed: Map<String, String>,
        pid: Int,
        token: String,
    ) {
        // Skip native binaries (path-like cmdline) and ":sub" processes
        // (the game logic lives in the main process).
        if (token.isEmpty() || token.startsWith("/") || ':' in token) return
        val label = installed[token] ?: return
        val existing = byPackage[token]
        if (existing == null || pid < existing.pid) {
            byPackage[token] = RunningProcess(pid, token, label)
        }
    }

    private fun readMaps(pid: Int, label: String): List<MapRegion> {
        val mapsText = RootShell.suExecChecked(
            "cat /proc/$pid/maps",
            "$label (PID $pid) is no longer running",
        ).out.joinToString("\n")
        return parseMaps(mapsText)
    }

    /**
     * Copies [process]'s libil2cpp.so and its decrypted global-metadata out
     * of memory into the work dir, ready for [DumpInput.Files].
     * [onStage] receives (text, fraction) progress updates; fraction is -1
     * when the current phase has no measurable progress.
     */
    fun dumpToFiles(process: RunningProcess, onStage: (String, Float) -> Unit): DumpInput.Files {
        val work = File(context.cacheDir, WORK_DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        ensureHelperExecutable()

        onStage("Reading memory map of ${process.label}…", -1f)
        var effective = process
        var regions = readMaps(effective.pid, effective.label)
        var libRegions = regions.filter { it.path.contains(LIB_NAME) }
        if (libRegions.isEmpty()) {
            // The listing PID may be stale (game restarted since the list
            // was shown). Re-resolve it by package name once and retry
            // before declaring the library missing.
            val fresh = listRunningProcesses()
                .firstOrNull { it.packageName == process.packageName }
            if (fresh != null && fresh.pid != effective.pid) {
                effective = fresh
                regions = readMaps(effective.pid, effective.label)
                libRegions = regions.filter { it.path.contains(LIB_NAME) }
            }
        }
        if (libRegions.isEmpty()) {
            val il2cppish = regions.count { it.path.contains("il2cpp", ignoreCase = true) }
            throw ProcessDumpException(
                "${process.label} does not have $LIB_NAME loaded " +
                    "(${regions.size} memory regions, $il2cppish with 'il2cpp' in the path). " +
                    "Open the game fully (past the loading screen), then try again."
            )
        }
        val base = libRegions.minOf { it.start }
        val libEnd = libRegions.maxOf { it.end }
        onStage("Dumping $LIB_NAME (${fmtSize(libEnd - base)})…", -1f)
        val libFile = File(work, LIB_NAME)
        runHelper(effective.pid, base, libEnd, libFile)

        val metadataFile = File(work, METADATA_NAME)
        if (!carveMetadata(effective, regions, libFile, metadataFile, work, onStage)) {
            throw ProcessDumpException(
                "Decrypted metadata not found in ${process.label}'s memory. " +
                    "Let the game finish loading (reach the main menu), then try again."
            )
        }
        return DumpInput.Files(
            binary = libFile,
            metadata = metadataFile,
            title = process.label,
            packageName = process.packageName,
            dumpBaseAddress = base,
        )
    }

    /**
     * Hunts for the decrypted metadata image, in order:
     *  1. the file-mapped global-metadata.dat region, if any;
     *  2. inside the dumped libil2cpp.so span (metadata often lives in its
     *     data segment);
     *  3. anonymous writable regions, largest first, under a byte budget.
     * Returns true when [metadataFile] was carved.
     */
    private fun carveMetadata(
        process: RunningProcess,
        regions: List<MapRegion>,
        libFile: File,
        metadataFile: File,
        work: File,
        onStage: (String, Float) -> Unit,
    ): Boolean {
        val metaRegions = regions.filter { it.path.contains(METADATA_NAME) }
        if (metaRegions.isNotEmpty()) {
            val span = File(work, "meta_span.bin")
            val dumped = runCatching {
                onStage("Dumping $METADATA_NAME mapping…", -1f)
                runHelper(process.pid, metaRegions.minOf { it.start }, metaRegions.maxOf { it.end }, span)
            }.isSuccess
            if (dumped && scanAndCarve(span, metadataFile, onStage, "Scanning metadata…")) {
                span.delete()
                return true
            }
            span.delete()
        }

        if (scanAndCarve(libFile, metadataFile, onStage, "Scanning $LIB_NAME dump…")) return true

        val candidates = regions
            .filter { it.isAnonymous && it.isWritable && it.size in MIN_REGION_BYTES..MAX_REGION_BYTES }
            .sortedByDescending { it.size }
        var budget = MAX_TOTAL_SCAN_BYTES
        var tried = 0
        for (region in candidates) {
            if (tried >= MAX_CANDIDATE_REGIONS || budget <= 0L) break
            tried++
            budget -= region.size
            onStage("Scanning anonymous memory region $tried (${fmtSize(region.size)})…", -1f)
            val tmp = File(work, "region_${region.start.toString(16)}.bin")
            val dumped = runCatching { runHelper(process.pid, region.start, region.end, tmp) }.isSuccess
            if (!dumped) {
                tmp.delete()
                continue
            }
            val ok = scanAndCarve(tmp, metadataFile, onStage, "Scanning…")
            tmp.delete()
            if (ok) return true
        }
        return false
    }

    /** Scans [src] for a metadata image and carves the largest hit into [out]. */
    private fun scanAndCarve(
        src: File,
        out: File,
        onStage: (String, Float) -> Unit,
        label: String,
    ): Boolean {
        if (!src.exists() || src.length() == 0L) return false
        val total = src.length()
        val hits = MetadataCarver.scan(
            open = { FileInputStream(src) },
            totalSize = total,
            progress = { done -> onStage(label, if (total > 0) done.toFloat() / total else -1f) },
        )
        val hit = hits.maxByOrNull { it.size } ?: return false
        out.outputStream().buffered().use { output ->
            MetadataCarver.carveTo({ FileInputStream(src) }, hit, output)
        }
        return out.exists() && out.length() > 0
    }

    /** Runs the native helper to copy [start, end) of [pid] into [out]. */
    private fun runHelper(pid: Int, start: Long, end: Long, out: File) {
        val cmd = "${RootShell.shQuote(helperPath)} $pid ${start.toString(16)} ${end.toString(16)} ${RootShell.shQuote(out.absolutePath)}"
        RootShell.suExecChecked(cmd, "Memory dump helper failed", timeoutMs = HELPER_TIMEOUT_MS)
        // The file was created by root inside our cache dir: make it readable
        // by the app and relabel it to this dir's SELinux context.
        RootShell.suExec("chmod 0644 ${RootShell.shQuote(out.absolutePath)}; restorecon ${RootShell.shQuote(out.absolutePath)}")
    }

    private fun ensureHelperExecutable() {
        RootShell.suExec("chmod 0755 ${RootShell.shQuote(helperPath)}")
    }

    private fun parseMaps(text: String): List<MapRegion> {
        val out = ArrayList<MapRegion>()
        for (line in text.lineSequence()) {
            // "<start>-<end> <perms> <offset> <dev> <inode> [<pathname>]"
            val sp = line.indexOf(' ')
            if (sp <= 0) continue
            val range = line.substring(0, sp)
            val dash = range.indexOf('-')
            if (dash <= 0) continue
            val start = range.substring(0, dash).toLongOrNull(16) ?: continue
            val end = range.substring(dash + 1).toLongOrNull(16) ?: continue
            if (end <= start) continue
            val rest = line.substring(sp + 1).trimStart()
            val perms = rest.substringBefore(' ')
            val path = rest.split(Regex("\\s+"), limit = 6).getOrNull(5)?.trim()
                ?.removeSuffix(" (deleted)").orEmpty()
            out.add(MapRegion(start, end, perms, path))
        }
        return out
    }

    private fun fmtSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> "${bytes / 1024} KB"
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
        else -> "%.1f GB".format(bytes / 1073741824.0)
    }

    private companion object {
        const val HELPER_NAME = "libmemdump.so"
        const val LIB_NAME = "libil2cpp.so"
        const val METADATA_NAME = "global-metadata.dat"
        const val WORK_DIR = "process_dump_wip"
        const val MIN_REGION_BYTES = 64L * 1024
        const val MAX_REGION_BYTES = 384L * 1024 * 1024
        const val MAX_TOTAL_SCAN_BYTES = 896L * 1024 * 1024
        const val MAX_CANDIDATE_REGIONS = 48
        const val BATCH_SIZE = 16
        const val BATCH_TIMEOUT_MS = 15_000L
        const val HELPER_TIMEOUT_MS = 120_000L
    }
}
