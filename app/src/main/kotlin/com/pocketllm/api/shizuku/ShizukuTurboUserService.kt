package com.pocketllm.api.shizuku

import android.content.Context
import android.os.Process
import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Optional Shizuku UserService that runs with the Shizuku backend identity (shell UID 2000 or root).
 *
 * Security rules:
 *  - Every argument is validated before use.
 *  - No shell interpreter is ever started; all commands are executed via ProcessBuilder with an
 *    explicit argv list built from constants and validated arguments only.
 *  - Only the small, fixed set of optimization commands below can be executed.
 *
 * The class is instantiated reflectively by Shizuku, hence the public no-arg and (Context)
 * constructors and the @Keep annotation.
 */
@Keep
class ShizukuTurboUserService : IShizukuTurboService.Stub {

    @Suppress("unused")
    private val context: Context?

    @Keep
    constructor() : super() {
        context = null
    }

    @Keep
    constructor(context: Context) : super() {
        this.context = context.applicationContext ?: context
    }

    /** Serializes mutating operations so fixed-performance mode cannot be enabled/disabled concurrently. */
    private val stateLock = Any()

    @Volatile
    private var fixedPerformanceApplied = false

    /**
     * Transaction 16777115. Shizuku calls this when the UserService is removed/replaced.
     * Restore normal power scaling first so the device can never stay stuck in fixed-performance
     * mode, then exit as required by the UserService lifecycle.
     */
    override fun destroy() {
        try {
            runProgram(
                listOf("cmd", "power", "set-fixed-performance-mode-enabled", "false"),
                DESTROY_POWER_TIMEOUT_MS,
            )
        } catch (_: Throwable) {
            // Best effort only: never block service teardown.
        }
        try {
            exitProcess(0)
        } catch (_: Throwable) {
            Process.killProcess(Process.myPid())
        }
    }

    override fun applyServerBoost(packageName: String?, enableFixedPerf: Boolean): String =
        synchronized(stateLock) {
            val pkg = packageName
                ?: return@synchronized invalidArgument("applyServerBoost", "package_name_null")
            validatePackageName(pkg)?.let { error ->
                return@synchronized invalidArgument("applyServerBoost", error)
            }

            val steps = JSONArray()
            var requiredStepsOk = true

            // Allowlisted commands only. Every element of each argv array is a constant except the
            // package name, which has been validated against PACKAGE_NAME_REGEX above.
            val operations: List<Pair<String, List<String>>> = listOf(
                "doze_whitelist" to listOf("cmd", "deviceidle", "whitelist", "+$pkg"),
                "standby_bucket_active" to listOf("am", "set-standby-bucket", pkg, "active"),
                "run_in_background" to listOf("appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"),
                "run_any_in_background" to listOf("appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow"),
                "wake_lock" to listOf("appops", "set", pkg, "WAKE_LOCK", "allow"),
            )

            for ((name, argv) in operations) {
                val result = runProgram(argv)
                val ok = effectivelyOk(result)
                if (!ok) requiredStepsOk = false
                steps.put(stepJson(name, result).put("stepOk", ok))
            }

            var fixedPerfOutcome = "disabled"
            if (enableFixedPerf) {
                val result = runProgram(
                    listOf("cmd", "power", "set-fixed-performance-mode-enabled", "true"),
                    FIXED_PERF_TIMEOUT_MS,
                )
                fixedPerfOutcome = classifyFixedPerformance(result, enabling = true)
                if (fixedPerfOutcome == "applied") {
                    fixedPerformanceApplied = true
                }
                steps.put(
                    stepJson("fixed_performance_mode", result)
                        .put("stepOk", fixedPerfOutcome == "applied")
                        .put("outcome", fixedPerfOutcome),
                )
            }

            JSONObject().apply {
                put("ok", requiredStepsOk)
                put("package", pkg)
                // "applied" | "unsupported" | "failed" | "disabled"
                put("fixedPerf", fixedPerfOutcome)
                put("uid", Process.myUid())
                put("steps", steps)
            }.toString()
        }

    override fun releaseServerBoost(packageName: String?): String =
        synchronized(stateLock) {
            val pkg = packageName
                ?: return@synchronized invalidArgument("releaseServerBoost", "package_name_null")
            validatePackageName(pkg)?.let { error ->
                return@synchronized invalidArgument("releaseServerBoost", error)
            }

            // Always disable fixed-performance mode, regardless of whether this service instance
            // remembers enabling it. This is the safety net when the LLM server stops.
            val result = runProgram(
                listOf("cmd", "power", "set-fixed-performance-mode-enabled", "false"),
                FIXED_PERF_TIMEOUT_MS,
            )
            val outcome = classifyFixedPerformance(result, enabling = false)
            val restored = outcome == "disabled" || outcome == "unsupported"
            val wasApplied = fixedPerformanceApplied
            if (restored) {
                fixedPerformanceApplied = false
            }

            JSONObject().apply {
                // "failed" is only meaningful for a caller that believed the mode was on.
                put("ok", restored || !wasApplied)
                put("package", pkg)
                // "disabled" | "unsupported" | "failed"
                put("fixedPerf", outcome)
                put("wasApplied", wasApplied)
                put("uid", Process.myUid())
                put(
                    "steps",
                    JSONArray().put(
                        stepJson("fixed_performance_mode", result)
                            .put("stepOk", restored)
                            .put("outcome", outcome),
                    ),
                )
            }.toString()
        }

    override fun reclaimBackgroundRam(): String = synchronized(stateLock) {
        val beforeKb = readAvailableKb()
        val killAll = runProgram(listOf("am", "kill-all"), KILL_ALL_TIMEOUT_MS)

        if (killAll.ok) {
            try {
                Thread.sleep(RECLAIM_SETTLE_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val afterKb = readAvailableKb()
        // Only attribute memory to us when the kill command actually succeeded.
        val reclaimedKb = if (effectivelyOk(killAll)) afterKb - beforeKb else 0L
        "reclaimed_kb=$reclaimedKb;before_kb=$beforeKb;after_kb=$afterKb"
    }

    override fun optimizeProcessScheduling(
        pid: Int,
        bigCoreMaskHex: String?,
        niceValue: Int,
    ): String {
        if (pid <= 1) {
            return invalidArgument("optimizeProcessScheduling", "invalid_pid")
        }
        if (bigCoreMaskHex == null || !CORE_MASK_REGEX.matches(bigCoreMaskHex)) {
            return invalidArgument("optimizeProcessScheduling", "invalid_big_core_mask")
        }
        if (!File("/proc/$pid").exists()) {
            return invalidArgument("optimizeProcessScheduling", "process_not_found")
        }

        // Clamp the requested nice value to the safe [-15, 0] range. Values below -15 would
        // require CAP_SYS_NICE anyway and could starve system threads.
        val nice = niceValue.coerceIn(NICE_MIN, NICE_MAX)
        val mask = bigCoreMaskHex.uppercase(Locale.US)
        val pidText = pid.toString()

        // renice: try the "-n" form first, then the bare-priority form used by older toybox.
        // Both are best effort; a lack of privileges is reported, never fatal.
        val reniceAttempts = JSONArray()
        val firstRenice = runProgram(listOf("renice", "-n", nice.toString(), "-p", pidText))
        reniceAttempts.put(stepJson("renice_-n", firstRenice).put("stepOk", effectivelyOk(firstRenice)))
        var reniceOk = effectivelyOk(firstRenice)
        if (!reniceOk) {
            val secondRenice = runProgram(listOf("renice", nice.toString(), "-p", pidText))
            reniceAttempts.put(stepJson("renice_bare", secondRenice).put("stepOk", effectivelyOk(secondRenice)))
            reniceOk = effectivelyOk(secondRenice)
        }

        // CPU affinity is best effort. Many builds have no taskset, and shell UID 2000 usually
        // cannot change another app's affinity; those cases are reported as unsupported/failed.
        val affinityResult = runProgram(listOf("taskset", "-p", mask, pidText))
        val affinityStatus = when {
            effectivelyOk(affinityResult) -> "applied"
            isUnsupported(affinityResult) -> "unsupported"
            else -> "failed"
        }

        val schedulerStats = readSchedulerStats(pid)

        return JSONObject().apply {
            put("ok", reniceOk || affinityStatus == "applied")
            put("pid", pid)
            put("requestedNice", niceValue)
            put("nice", nice)
            put("mask", mask)
            put("uid", Process.myUid())
            put(
                "renice",
                JSONObject().apply {
                    put("ok", reniceOk)
                    put("attempts", reniceAttempts)
                },
            )
            put(
                "affinity",
                JSONObject().apply {
                    put("ok", affinityStatus == "applied")
                    put("status", affinityStatus)
                    put("mask", mask)
                    put("result", stepJson("taskset", affinityResult))
                },
            )
            put("scheduler", schedulerStats)
        }.toString()
    }

    override fun readDeepTelemetry(): String {
        val meminfo = readMemInfo()
        val totalKb = meminfo["MemTotal"] ?: 0L
        val availableKb = availableKb(meminfo)
        val swapFreeKb = meminfo["SwapFree"] ?: 0L

        val thermal = runProgram(listOf("dumpsys", "thermalservice"), TELEMETRY_TIMEOUT_MS)
        val thermalHead = firstLines(thermal.output, MAX_THERMAL_LINES)
        val thermalOk = thermal.ok && thermalHead.isNotEmpty()

        return JSONObject().apply {
            put("memTotalKb", totalKb)
            put("memAvailableKb", availableKb)
            put("memAvailableMb", availableKb / 1024L)
            put("swapFreeKb", swapFreeKb)
            put("thermalServiceOk", thermalOk)
            put("thermalServiceHead", thermalHead)
            if (!thermalOk) {
                put(
                    "thermalServiceError",
                    thermal.error ?: if (thermal.timedOut) "timeout" else "exit_${thermal.exitCode}",
                )
            }
            put("uid", Process.myUid())
        }.toString()
    }

    // ---------------------------------------------------------------------------------------------
    // Validation
    // ---------------------------------------------------------------------------------------------

    private fun validatePackageName(packageName: String): String? {
        if (packageName.isEmpty() || packageName.length > MAX_PACKAGE_NAME_LENGTH) {
            return "invalid_package_name_length"
        }
        if (!PACKAGE_NAME_REGEX.matches(packageName)) {
            return "invalid_package_name"
        }
        return null
    }

    private fun invalidArgument(method: String, reason: String): String =
        JSONObject().apply {
            put("ok", false)
            put("error", reason)
            put("method", method)
        }.toString()

    // ---------------------------------------------------------------------------------------------
    // Process execution (no shell, explicit argv only)
    // ---------------------------------------------------------------------------------------------

    private fun runProgram(
        args: List<String>,
        timeoutMs: Long = COMMAND_TIMEOUT_MS,
    ): CommandResult {
        if (args.isEmpty()) {
            return CommandResult(emptyList(), -1, "", timedOut = false, error = "empty_command")
        }
        val executable = resolveBinary(args[0])
        val argv = listOf(executable) + args.drop(1)

        val process = try {
            ProcessBuilder(argv)
                .redirectErrorStream(true)
                .start()
        } catch (t: Throwable) {
            return CommandResult(argv, -1, "", timedOut = false, error = "spawn_failed:${t.javaClass.simpleName}")
        }

        // The service never provides stdin; close it so a command cannot wait for input.
        try {
            process.outputStream.close()
        } catch (_: Throwable) {
        }

        // Drain output on a daemon thread so a full pipe can never block the child or this thread.
        val captured = StringBuilder()
        val drainer = Thread({
            try {
                process.inputStream.bufferedReader().use { reader ->
                    val buffer = CharArray(2048)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        synchronized(captured) {
                            val remaining = MAX_CAPTURE_CHARS - captured.length
                            if (remaining > 0) {
                                captured.append(buffer, 0, minOf(read, remaining))
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }, "shizuku-turbo-io")
        drainer.isDaemon = true
        drainer.start()

        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (_: Throwable) {
            false
        }

        if (!finished) {
            try {
                process.destroyForcibly()
            } catch (_: Throwable) {
            }
        } else {
            try {
                drainer.join(500L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val exitCode = if (finished) {
            try {
                process.exitValue()
            } catch (_: Throwable) {
                -1
            }
        } else {
            -1
        }
        val output = synchronized(captured) { captured.toString() }
        return CommandResult(argv, exitCode, output, timedOut = !finished, error = null)
    }

    private fun resolveBinary(name: String): String {
        if (name.contains('/')) return name
        for (directory in BINARY_DIRECTORIES) {
            val candidate = File(directory, name)
            if (candidate.isFile && candidate.canExecute()) {
                return candidate.absolutePath
            }
        }
        // Fall back to PATH resolution by the child process.
        return name
    }

    private fun classifyFixedPerformance(result: CommandResult, enabling: Boolean): String {
        if (result.timedOut || result.error != null) {
            return if (result.error?.startsWith("spawn_failed") == true) "unsupported" else "failed"
        }
        val lowered = result.output.lowercase(Locale.US)
        val unsupported = UNSUPPORTED_HINTS.any { lowered.contains(it) }
        val failed = ERROR_HINTS.any { lowered.contains(it) }
        return when {
            result.exitCode == 0 && unsupported -> "unsupported"
            result.exitCode == 0 && failed -> "failed"
            result.exitCode == 0 -> if (enabling) "applied" else "disabled"
            unsupported -> "unsupported"
            else -> "failed"
        }
    }

    private fun effectivelyOk(result: CommandResult): Boolean {
        if (!result.ok) return false
        val lowered = result.output.lowercase(Locale.US)
        return ERROR_HINTS.none { lowered.contains(it) }
    }

    private fun isUnsupported(result: CommandResult): Boolean {
        if (result.error?.startsWith("spawn_failed") == true) return true
        val lowered = result.output.lowercase(Locale.US)
        return UNSUPPORTED_HINTS.any { lowered.contains(it) }
    }

    private fun stepJson(name: String, result: CommandResult): JSONObject =
        JSONObject().apply {
            put("step", name)
            put("cmd", result.argv.joinToString(" "))
            put("exit", result.exitCode)
            put("ok", result.ok)
            if (result.timedOut) put("timedOut", true)
            result.error?.let { put("error", it) }
            put("output", sanitizeOutput(result.output, MAX_REPORT_OUTPUT_CHARS))
        }

    private fun sanitizeOutput(output: String, maxChars: Int): String {
        val oneLine = output.replace(WHITESPACE, " ").trim()
        return if (oneLine.length <= maxChars) oneLine else oneLine.take(maxChars) + "..."
    }

    // ---------------------------------------------------------------------------------------------
    // /proc readers
    // ---------------------------------------------------------------------------------------------

    private fun readMemInfo(): Map<String, Long> {
        val values = LinkedHashMap<String, Long>()
        try {
            File("/proc/meminfo").forEachLine { rawLine ->
                val colon = rawLine.indexOf(':')
                if (colon > 0) {
                    val key = rawLine.substring(0, colon).trim()
                    val number = rawLine.substring(colon + 1)
                        .trim()
                        .split(WHITESPACE)
                        .firstOrNull()
                        ?.toLongOrNull()
                    if (number != null) {
                        values[key] = number
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return values
    }

    private fun availableKb(meminfo: Map<String, Long>): Long {
        meminfo["MemAvailable"]?.let { return it }
        // Old kernels without MemAvailable: approximate the same quantity.
        return (meminfo["MemFree"] ?: 0L) +
            (meminfo["Buffers"] ?: 0L) +
            (meminfo["Cached"] ?: 0L) +
            (meminfo["SReclaimable"] ?: 0L)
    }

    private fun readAvailableKb(): Long = availableKb(readMemInfo())

    private fun readSchedulerStats(pid: Int): JSONObject {
        val stats = JSONObject()
        try {
            val fields = File("/proc/$pid/schedstat").readText().trim().split(WHITESPACE)
            if (fields.size >= 3) {
                fields[0].toLongOrNull()?.let { stats.put("runtimeNs", it) }
                fields[1].toLongOrNull()?.let { stats.put("waitNs", it) }
                fields[2].toLongOrNull()?.let { stats.put("timeslices", it) }
            }
        } catch (_: Throwable) {
        }
        try {
            val stat = File("/proc/$pid/stat").readText()
            val commEnd = stat.lastIndexOf(')')
            if (commEnd >= 0) {
                val afterComm = stat.substring(commEnd + 1).trim().split(WHITESPACE)
                // After "pid (comm)" the first element is field 3 (state), so field N is index N-3.
                afterComm.getOrNull(15)?.toIntOrNull()?.let { stats.put("priority", it) }
                afterComm.getOrNull(16)?.toIntOrNull()?.let { stats.put("nice", it) }
                afterComm.getOrNull(17)?.toIntOrNull()?.let { stats.put("threads", it) }
                afterComm.getOrNull(36)?.toIntOrNull()?.let { stats.put("lastCpu", it) }
            }
        } catch (_: Throwable) {
        }
        try {
            File("/proc/$pid/status").forEachLine { line ->
                when {
                    line.startsWith("voluntary_ctxt_switches:") ->
                        line.substringAfter(':').trim().toLongOrNull()?.let {
                            stats.put("voluntaryCtxSwitches", it)
                        }
                    line.startsWith("nonvoluntary_ctxt_switches:") ->
                        line.substringAfter(':').trim().toLongOrNull()?.let {
                            stats.put("nonvoluntaryCtxSwitches", it)
                        }
                }
            }
        } catch (_: Throwable) {
        }
        return stats
    }

    private fun firstLines(text: String, maxLines: Int): String {
        if (text.isBlank()) return ""
        return text.lineSequence()
            .take(maxLines)
            .joinToString("\n")
            .trimEnd()
            .take(MAX_THERMAL_CHARS)
    }

    private data class CommandResult(
        val argv: List<String>,
        val exitCode: Int,
        val output: String,
        val timedOut: Boolean,
        val error: String?,
    ) {
        val ok: Boolean
            get() = error == null && !timedOut && exitCode == 0
    }

    private companion object {
        private const val MAX_PACKAGE_NAME_LENGTH = 255
        private const val NICE_MIN = -15
        private const val NICE_MAX = 0

        private const val RECLAIM_SETTLE_MS = 150L
        private const val COMMAND_TIMEOUT_MS = 3_000L
        private const val KILL_ALL_TIMEOUT_MS = 4_000L
        private const val FIXED_PERF_TIMEOUT_MS = 2_500L
        private const val TELEMETRY_TIMEOUT_MS = 4_000L
        private const val DESTROY_POWER_TIMEOUT_MS = 1_500L

        private const val MAX_CAPTURE_CHARS = 16_384
        private const val MAX_REPORT_OUTPUT_CHARS = 240
        private const val MAX_THERMAL_LINES = 20
        private const val MAX_THERMAL_CHARS = 2_000

        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_.]+$")
        private val CORE_MASK_REGEX = Regex("^[0-9a-fA-F]{1,16}$")
        private val WHITESPACE = Regex("\\s+")

        private val BINARY_DIRECTORIES = listOf(
            "/system/bin",
            "/system/xbin",
            "/vendor/bin",
            "/product/bin",
        )

        private val UNSUPPORTED_HINTS = listOf(
            "unknown",
            "not supported",
            "unsupported",
            "not found",
            "no such",
            "not implemented",
            "invalid",
            "doesn't exist",
            "does not exist",
        )

        private val ERROR_HINTS = listOf(
            "error",
            "exception",
            "denied",
            "permission denial",
            "failure",
            "failed",
        )
    }
}
