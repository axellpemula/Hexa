package dev.il2cpp.dumper.app.root

import com.topjohnwu.superuser.Shell

/** Root access state reported by [RootShell.ensureRoot]. */
enum class RootStatus {
    /** A root shell is available and Hexa is allowed to use it. */
    GRANTED,

    /** No usable root shell: su missing, or the user denied the Superuser prompt. */
    DENIED,
}

/** A failure in the root process-dump flow, with a user-facing message. */
class ProcessDumpException(message: String) : Exception(message)

data class SuResult(val code: Int, val out: List<String>, val err: List<String>)

/**
 * Thin wrapper over libsu owning one root [Shell]. All entry points block
 * (building the shell waits for the user to answer the Superuser prompt), so
 * callers must invoke them off the main thread.
 *
 * The shell is built explicitly instead of via `Shell.getShell()`: libsu
 * caches the first shell it builds, and a denied prompt would leave a
 * non-root `sh` cached for the process lifetime. Owning the build lets the
 * UI's Retry action drop the dead shell and re-ask after the user grants
 * access in their root manager. The "not granted" case therefore covers
 * both a missing su binary and a denied prompt.
 */
object RootShell {

    @Volatile
    private var shell: Shell? = null

    /**
     * Returns a usable root shell, building one (and prompting for Superuser
     * access) on first use. A previously built root shell is reused.
     */
    fun ensureRoot(): RootStatus {
        shell?.takeIf { it.isRoot && it.isAlive }?.let { return RootStatus.GRANTED }
        val built = runCatching {
            Shell.Builder.create().setTimeout(20).build()
        }.getOrNull()
        shell = built
        return if (built != null && built.isRoot) RootStatus.GRANTED else RootStatus.DENIED
    }

    /** Closes the current shell so the next [ensureRoot] re-asks for root. */
    fun reset() {
        runCatching { shell?.close() }
        shell = null
    }

    /** Runs [command] in the root shell and returns its exit code and output. */
    fun suExec(command: String): SuResult {
        val s = shell?.takeIf { it.isAlive }
            ?: throw ProcessDumpException("Root shell is not available. Grant Hexa root access and try again.")
        val result = s.newJob().add(command).exec()
        return SuResult(result.code, result.out, result.err)
    }

    /**
     * Like [suExec] but turns a non-zero exit into a [ProcessDumpException]
     * carrying [failureMessage] plus whatever the command wrote to stderr.
     */
    fun suExecChecked(command: String, failureMessage: String): SuResult {
        val result = suExec(command)
        if (result.code != 0) {
            val detail = result.err.firstOrNull()?.trim().orEmpty()
            throw ProcessDumpException(if (detail.isEmpty()) failureMessage else "$failureMessage ($detail)")
        }
        return result
    }

    /** Single-quotes [s] for safe embedding in a shell command line. */
    fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
