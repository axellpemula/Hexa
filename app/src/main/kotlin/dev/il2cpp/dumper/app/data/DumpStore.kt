package dev.il2cpp.dumper.app.data

import android.content.Context
import dev.il2cpp.dumper.core.extra.DumpIndex
import org.json.JSONObject
import java.io.File

/** A finished dump on disk: a directory with dump.cs, il2cpp.h, script.json, index.i2dx and meta.json. */
class DumpRecord(val dir: File) {
    val meta: JSONObject = runCatching { JSONObject(File(dir, META).readText()) }.getOrDefault(JSONObject())

    val id: String get() = dir.name
    val title: String get() = meta.optString("title", dir.name)
    val packageName: String get() = meta.optString("packageName")
    val unityVersion: String get() = meta.optString("unityVersion")
    val metadataVersion: String get() = meta.optString("metadataVersion")
    val il2cppVersion: String get() = meta.optString("il2cppVersion")
    val arch: String get() = meta.optString("arch")
    val format: String get() = meta.optString("format")
    val createdAt: Long get() = meta.optLong("createdAt")
    val typeCount: Int get() = meta.optInt("typeCount")
    val methodCount: Int get() = meta.optInt("methodCount")
    val stringCount: Int get() = meta.optInt("stringCount")
    val isDumped: Boolean get() = meta.optBoolean("isDumped")
    val maybeProtected: Boolean get() = meta.optBoolean("maybeProtected")

    val dumpCs: File get() = File(dir, "dump.cs")
    val header: File get() = File(dir, "il2cpp.h")
    val scriptJson: File get() = File(dir, "script.json")
    val indexFile: File get() = File(dir, DumpIndex.FILE_NAME)

    fun hasIndex(): Boolean = indexFile.isFile

    fun loadIndex(): DumpIndex = DumpIndex.load(indexFile)

    fun outputFiles(): List<File> = dir.listFiles()
        ?.filter { it.isFile && it.name != META }
        ?.sortedBy { it.name } ?: emptyList()

    fun sizeBytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        const val META = "meta.json"

        fun writeMeta(dir: File, json: JSONObject) {
            File(dir, META).writeText(json.toString(2))
        }
    }
}

class DumpStore(context: Context) {
    private val legacyRoot = File(context.filesDir, "dumps")
    private val appRoot = File(context.getExternalFilesDir(null) ?: context.filesDir, "dumps").apply { mkdirs() }

    /** Active dumps root. Default is app-specific storage; Settings can point it at a user folder. */
    @Volatile
    var root: File = appRoot
        private set

    private val moveLock = Any()
    private val activeDumps = HashSet<File>()
    private var pendingRoot: File? = null

    /** One-time move of dumps from the old internal location; call off the main thread, idempotent. */
    fun migrateLegacyNow() {
        synchronized(moveLock) { moveDumps(legacyRoot, appRoot) }
    }

    /**
     * Switch the dumps root (blank = app data). Finished dumps move to the new root so history,
     * Class Browser and the viewer keep working from there. Returns false when the target is unusable.
     */
    fun setLocation(path: String): Boolean = synchronized(moveLock) {
        val target = if (path.isBlank()) appRoot else File(path)
        when {
            target == root -> { pendingRoot = null; true }
            !target.isDirectory && !target.mkdirs() -> false
            !canWrite(target) -> false
            activeDumps.isNotEmpty() -> { pendingRoot = target; true }
            else -> {
                moveDumps(root, target)
                root = target
                true
            }
        }
    }

    /** Actual write test — isDirectory alone passes without storage permission. */
    private fun canWrite(dir: File): Boolean {
        val probe = File(dir, ".hexa_probe")
        val ok = runCatching { probe.writeText("ok") }.isSuccess
        if (ok) probe.delete()
        return ok
    }

    /** Moves finished dump dirs from [from] to [to]; rename first, copy+delete across mounts. */
    private fun moveDumps(from: File, to: File) {
        if (from == to || !from.isDirectory) return
        val items = from.listFiles() ?: return
        for (item in items) {
            if (item in activeDumps || !item.isDirectory || !File(item, DumpRecord.META).isFile) continue
            val dest = File(to, item.name)
            if (dest.exists()) continue
            if (!item.renameTo(dest)) {
                val ok = runCatching { item.copyRecursively(dest, overwrite = false) }.isSuccess && dest.isDirectory
                if (ok) item.deleteRecursively()
            }
        }
        if (from.listFiles()?.isNotEmpty() != true) from.delete()
    }

    fun newDumpDir(baseName: String): File = synchronized(moveLock) {
        val safe = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60).ifEmpty { "dump" }
        var dir = File(root, "${safe}_${System.currentTimeMillis()}")
        var i = 1
        while (dir.exists()) dir = File(root, "${safe}_${System.currentTimeMillis()}_${i++}")
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw dev.il2cpp.dumper.core.DumpException(
                "Couldn't create the dump folder at ${dir.parent}. " +
                    "Check the output location in Settings → Output and its storage permission."
            )
        }
        activeDumps.add(dir)
        dir
    }

    /** Complete a dump and apply a location change that was requested while it was running. */
    fun finishDumpDir(dir: File): File = synchronized(moveLock) {
        activeDumps.remove(dir)
        var completedDir = dir
        val target = pendingRoot
        if (target != null && activeDumps.isEmpty() && target != root) {
            if (File(target, completedDir.name).exists() && completedDir.exists()) {
                var suffix = 1
                var renamed: File
                do { renamed = File(root, "${completedDir.name}_$suffix") } while (renamed.exists() || File(target, renamed.name).exists())
                if (!completedDir.renameTo(renamed)) return@synchronized completedDir
                completedDir = renamed
            }
            applyPendingLocation()
        }
        val relocated = File(root, completedDir.name)
        if (relocated.isDirectory) relocated else completedDir
    }

    /** Remove a failed/aborted output and apply any pending root change. */
    fun discardDumpDir(dir: File) = synchronized(moveLock) {
        activeDumps.remove(dir)
        dir.deleteRecursively()
        applyPendingLocation()
    }

    private fun applyPendingLocation() {
        val target = pendingRoot ?: return
        if (activeDumps.isNotEmpty()) return
        pendingRoot = null
        if (target != root) {
            moveDumps(root, target)
            root = target
        }
    }

    fun list(): List<DumpRecord> = root.listFiles()
        ?.filter { it.isDirectory && File(it, DumpRecord.META).isFile }
        ?.map { DumpRecord(it) }
        ?.sortedByDescending { it.createdAt } ?: emptyList()

    fun get(id: String): DumpRecord? {
        val dir = File(root, id)
        return if (dir.isDirectory && File(dir, DumpRecord.META).isFile) DumpRecord(dir) else null
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }
}
