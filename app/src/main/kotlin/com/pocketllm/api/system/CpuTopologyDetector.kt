package com.pocketllm.api.system

import android.os.Build
import java.io.File

/** Tier of a single CPU core inside a heterogeneous (big.LITTLE) SoC. */
enum class CoreTier {
    /** Highest-frequency "big" cluster(s), for example Cortex-X / Oryon prime cores. */
    PRIME,

    /** Performance "big" cluster(s) that are not the absolute fastest cluster. */
    PERFORMANCE,

    /** Lowest-frequency LITTLE cluster(s). */
    EFFICIENCY,
}

/**
 * Detected static information about one CPU core.
 *
 * @property cpuIndex kernel CPU index (the `N` in `/sys/devices/system/cpu/cpuN`).
 * @property maxFreqKhz maximum frequency reported by sysfs in kHz, or `0` when
 *   sysfs could not be read.
 * @property tier cluster classification.
 */
data class CpuCoreInfo(
    val cpuIndex: Int,
    val maxFreqKhz: Long,
    val tier: CoreTier,
)

/**
 * Result of CPU topology discovery, used to size the inference thread pools.
 *
 * The server deliberately uses fewer threads for autoregressive decode than for
 * prompt prefill: decode is memory-bandwidth bound, so spreading a single token
 * across LITTLE cores adds contention without adding useful throughput.
 *
 * @property totalCores number of logical cores discovered.
 * @property primeCores CPU indices in the prime (fastest) cluster, empty on
 *   dual-cluster and homogeneous devices.
 * @property performanceCores CPU indices in the performance (big) cluster(s).
 * @property efficiencyCores CPU indices in the efficiency (LITTLE) cluster.
 * @property recommendedDecodeThreads decode thread budget (big cores, clamped to 2..4).
 * @property recommendedPrefillThreads prefill thread budget (clamped to 2..6).
 * @property bigCoreMask bitmask of big (prime + performance) core indices; core
 *   indices `>= 63` are omitted because a `Long` cannot represent them.
 * @property socName SoC name reported by the platform.
 */
data class CpuTopology(
    val totalCores: Int,
    val primeCores: List<Int>,
    val performanceCores: List<Int>,
    val efficiencyCores: List<Int>,
    val recommendedDecodeThreads: Int,
    val recommendedPrefillThreads: Int,
    val bigCoreMask: Long,
    val socName: String,
)

/**
 * Discovers the CPU topology of an Android device without root.
 *
 * Frequencies come from `cpuinfo_max_freq` (with a `scaling_max_freq` fallback)
 * under `/sys/devices/system/cpu/cpuN/cpufreq/`. Sysfs access can be blocked by
 * SELinux or be absent on unusual devices, so every read is defensive and a
 * homogeneous fallback based on [Runtime.availableProcessors] is used instead.
 */
class CpuTopologyDetector {

    /** Detects the topology of the current device. */
    fun detect(): CpuTopology = detectInternal().topology

    /** Returns per-core frequency/tier information for the current device. */
    fun detectCores(): List<CpuCoreInfo> = detectInternal().cores

    companion object {
        private const val CPU_ROOT = "/sys/devices/system/cpu"
        private const val DEFAULT_SOC_NAME = "unknown"

        /**
         * Relative frequency difference tolerated inside one cluster. Cores of a
         * single cluster normally report identical maximum frequencies, while
         * adjacent clusters differ by noticeably more than this (a few percent).
         */
        private const val CLUSTER_TOLERANCE = 0.04

        private val CPU_DIR_REGEX = Regex("^cpu\\d+$")

        /** Detects the topology of the current device. */
        fun detect(): CpuTopology = detectInternal().topology

        /** Returns per-core frequency/tier information for the current device. */
        fun detectCores(): List<CpuCoreInfo> = detectInternal().cores

        private data class DetectionResult(
            val topology: CpuTopology,
            val cores: List<CpuCoreInfo>,
        )

        private data class Cluster(val cpuIndices: List<Int>)

        private fun detectInternal(): DetectionResult {
            val availableProcessors = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val socName = readSocName()
            val freqs = readMaxFrequencies()

            if (freqs.isEmpty()) {
                return homogeneousFallback(availableProcessors, socName)
            }

            val clusters = buildClusters(freqs)
            if (clusters.size <= 1) {
                // All readable cores report the same frequency: treat the device
                // as homogeneous rather than inventing big/LITTLE clusters.
                val total = freqs.size
                val cpuIndices = freqs.keys.sorted()
                return DetectionResult(
                    topology = CpuTopology(
                        totalCores = total,
                        primeCores = emptyList(),
                        performanceCores = cpuIndices,
                        efficiencyCores = emptyList(),
                        recommendedDecodeThreads = total.coerceIn(2, 4),
                        recommendedPrefillThreads = (total - 2).coerceIn(2, 6),
                        bigCoreMask = maskOf(cpuIndices),
                        socName = socName,
                    ),
                    cores = cpuIndices.map { cpu ->
                        CpuCoreInfo(cpu, freqs.getValue(cpu), CoreTier.PERFORMANCE)
                    },
                )
            }

            // Clusters are ordered from lowest to highest frequency.
            val efficiency = clusters.first().cpuIndices
            val bigClusters = clusters.drop(1)
            // The fastest cluster is PRIME only when there is a distinct middle
            // (performance) cluster. On classic dual-cluster 4+4 SoCs the big
            // cluster is simply PERFORMANCE.
            val prime = if (bigClusters.size >= 2) bigClusters.last().cpuIndices else emptyList()
            val performance = if (bigClusters.size >= 2) {
                bigClusters.dropLast(1).flatMap { it.cpuIndices }
            } else {
                bigClusters.flatMap { it.cpuIndices }
            }
            val allCores = clusters.flatMap { it.cpuIndices }.sorted()
            val bigCount = prime.size + performance.size

            val topology = CpuTopology(
                totalCores = freqs.size,
                primeCores = prime.sorted(),
                performanceCores = performance.sorted(),
                efficiencyCores = efficiency.sorted(),
                recommendedDecodeThreads = bigCount.coerceIn(2, 4),
                recommendedPrefillThreads = bigCount.coerceIn(2, 6),
                bigCoreMask = maskOf(prime + performance),
                socName = socName,
            )

            val primeSet = prime.toSet()
            val performanceSet = performance.toSet()
            val efficiencySet = efficiency.toSet()
            val cores = allCores.map { cpu ->
                val tier = when (cpu) {
                    in primeSet -> CoreTier.PRIME
                    in performanceSet -> CoreTier.PERFORMANCE
                    in efficiencySet -> CoreTier.EFFICIENCY
                    else -> CoreTier.EFFICIENCY
                }
                CpuCoreInfo(cpu, freqs.getValue(cpu), tier)
            }
            return DetectionResult(topology, cores)
        }

        private fun homogeneousFallback(availableProcessors: Int, socName: String): DetectionResult {
            val cpuIndices = (0 until availableProcessors).toList()
            val topology = CpuTopology(
                totalCores = availableProcessors,
                primeCores = emptyList(),
                performanceCores = cpuIndices,
                efficiencyCores = emptyList(),
                recommendedDecodeThreads = availableProcessors.coerceIn(2, 4),
                recommendedPrefillThreads = (availableProcessors - 2).coerceIn(2, 6),
                bigCoreMask = maskOf(cpuIndices),
                socName = socName,
            )
            return DetectionResult(
                topology = topology,
                cores = cpuIndices.map { CpuCoreInfo(it, 0L, CoreTier.PERFORMANCE) },
            )
        }

        /** Reads `cpuinfo_max_freq` (fallback `scaling_max_freq`) for every CPU. */
        private fun readMaxFrequencies(): Map<Int, Long> {
            val result = LinkedHashMap<Int, Long>()
            for (cpuIndex in discoverCpuIndices()) {
                val freq = readMaxFreqKhz(cpuIndex) ?: continue
                result[cpuIndex] = freq
            }
            return result
        }

        private fun discoverCpuIndices(): List<Int> {
            val fromSysfs = runCatching {
                File(CPU_ROOT)
                    .listFiles { file -> file.isDirectory && CPU_DIR_REGEX.matches(file.name) }
                    ?.mapNotNull { it.name.removePrefix("cpu").toIntOrNull() }
                    ?.sorted()
                    .orEmpty()
            }.getOrDefault(emptyList())
            if (fromSysfs.isNotEmpty()) return fromSysfs

            // Sysfs directory listing can be denied by SELinux; fall back to the
            // processors the runtime can currently schedule on.
            val count = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            return (0 until count).toList()
        }

        private fun readMaxFreqKhz(cpuIndex: Int): Long? {
            val paths = arrayOf(
                "$CPU_ROOT/cpu$cpuIndex/cpufreq/cpuinfo_max_freq",
                "$CPU_ROOT/cpu$cpuIndex/cpufreq/scaling_max_freq",
            )
            for (path in paths) {
                val value = runCatching {
                    File(path).readText().trim().toLongOrNull()
                }.getOrNull()
                if (value != null && value > 0L) return value
            }
            return null
        }

        private fun buildClusters(freqs: Map<Int, Long>): List<Cluster> {
            val sorted = freqs.entries.sortedBy { it.value }
            val groups = ArrayList<MutableList<Int>>()
            var current = ArrayList<Int>()
            var clusterBaseFreq = -1L

            for ((cpuIndex, freq) in sorted) {
                if (current.isEmpty()) {
                    clusterBaseFreq = freq
                    current = ArrayList()
                } else if (freq - clusterBaseFreq > (clusterBaseFreq * CLUSTER_TOLERANCE).toLong()) {
                    groups.add(current)
                    current = ArrayList()
                    clusterBaseFreq = freq
                }
                current.add(cpuIndex)
            }
            if (current.isNotEmpty()) groups.add(current)

            return groups.map { Cluster(it.sorted()) }
        }

        private fun maskOf(cpuIndices: Collection<Int>): Long {
            var mask = 0L
            for (cpuIndex in cpuIndices) {
                // A Long has 63 usable bits for core indices 0..62.
                if (cpuIndex in 0..62) mask = mask or (1L shl cpuIndex)
            }
            return mask
        }

        private fun readSocName(): String {
            val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { Build.SOC_MODEL }.getOrNull()
            } else {
                null
            }
            val hardware = runCatching { Build.HARDWARE }.getOrNull()
            val candidates = listOfNotNull(socModel, hardware)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) && !it.equals("robolectric", ignoreCase = true) }
            return candidates.firstOrNull() ?: DEFAULT_SOC_NAME
        }
    }
}
