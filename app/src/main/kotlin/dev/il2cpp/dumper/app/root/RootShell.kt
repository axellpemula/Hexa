package dev.il2cpp.dumper.app.root

import com.topjohnwu.superuser.Shell
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Root access state reported by [RootShell.ensureRoot]. */
enum class RootStatus {
    /** A root shell is available and Hexa is allowed to use it. */
    GRANTED,

    /** No usable root shell: su missing, or the user denied the Superuser prompt. */
    DENIED,
}

/** A failure in the root process-dump flow, with a user-facing message. */
open class ProcessDumpException(message: String) : Exception(message)

/** A root command exceeded its timeout; the wedged shell has already been dropped. */
class SuTimeoutException(message: String) : ProcessDumpException(message)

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

    /**
     * Runs [command] in the root shell with a hard timeout and returns its
     * exit code and output.
     *
     * Two libsu pitfalls are handled here:
     *  - A job from [Shell.newJob] discards its output unless output lists
     *    are handed to it via [Shell.Job.to] (only the static `Shell.su` /
     *    `Shell.cmd` pending jobs preset a sink). Without this, every root
     *    command appears to produce no output at all.
     *  - libsu jobs have no internal timeout: a command that never returns
     *    (e.g. reading a stuck process under /proc) would block the caller
     *    forever. On timeout the shell is dropped — killing the process
     *    unblocks its reader threads — and a [SuTimeoutException] is thrown
     *    so the UI can surface an error instead of spinning indefinitely.
     */
    fun suExec(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): SuResult {
        val s = shell?.takeIf { it.isRoot && it.isAlive } ?: run {
            // No usable root shell (never built, wedged and dropped after a
            // timeout, or a leftover non-root fallback): rebuild it here so
            // callers don't fail forever until the UI re-runs its root check.
            if (ensureRoot() != RootStatus.GRANTED) {
                throw ProcessDumpException("Root shell is not available. Grant Hexa root access and try again.")
            }
            shell?.takeIf { it.isRoot && it.isAlive }
                ?: throw ProcessDumpException("Root shell is not available. Grant Hexa root access and try again.")
        }
        val out = ArrayList<String>()
        val err = ArrayList<String>()
        val future = s.newJob().to(out, err).add(command).enqueue()
        val result = try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            reset()
            throw SuTimeoutException("Root command timed out (${timeoutMs / 1000}s): ${command.take(80)}")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw ProcessDumpException("Root command interrupted")
        } catch (e: ExecutionException) {
            throw ProcessDumpException("Root command failed: ${e.cause?.message ?: e.message}")
        }
        return SuResult(result.code, out, err)
    }

    /**
     * Like [suExec] but turns a non-zero exit into a [ProcessDumpException]
     * carrying [failureMessage] plus whatever the command wrote to stderr.
     */
    fun suExecChecked(command: String, failureMessage: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): SuResult {
        val result = suExec(command, timeoutMs)
        if (result.code != 0) {
            val detail = result.err.firstOrNull()?.trim().orEmpty()
            throw ProcessDumpException(if (detail.isEmpty()) failureMessage else "$failureMessage ($detail)")
        }
        return result
    }

    /** Single-quotes [s] for safe embedding in a shell command line. */
    fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private const val DEFAULT_TIMEOUT_MS = 15_000L
}
