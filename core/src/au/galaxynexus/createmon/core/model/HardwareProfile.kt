/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core.model

import kotlinx.serialization.Serializable

@Serializable
data class JavaRuntimeInfo(
    val path: String,
    val version: String,
    val majorVersion: Int,
    val vendor: String,
    val architecture: String,
    val isManaged: Boolean = false,
) {
    val isCompatibleWithMinecraft121: Boolean
        get() = majorVersion == 21
}

@Serializable
data class HardwareProfile(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuModel: String,
    val logicalCores: Int,
    val osName: String,
    val osVersion: String,
    val osArch: String,
    val gpus: List<String>,
    val installVolumeFreeMb: Long,
    val installVolumeTotalMb: Long,
    val detectedJavaRuntimes: List<JavaRuntimeInfo>,
) {
    val totalRamGb: Double
        get() = totalRamMb / 1024.0

    val availableRamGb: Double
        get() = availableRamMb / 1024.0

    val installVolumeFreeGb: Double
        get() = installVolumeFreeMb / 1024.0
}

@Serializable
enum class MemoryAdviceLevel {
    OPTIMAL,
    WARNING,
    CRITICAL,
}

@Serializable
data class MemoryRecommendation(
    val recommendedMb: Int,
    val minSafeMb: Int,
    val maxSafeMb: Int,
    val tierLabel: String,
    val adviceLevel: MemoryAdviceLevel,
    val rationale: String,
    val suggestedJvmArgs: List<String>,
)

@Serializable
data class MemoryValidationFeedback(
    val level: MemoryAdviceLevel,
    val message: String,
)

object MemoryRecommendationEngine {
    /**
     * Conservative, measured Java 21 G1GC starting profile for 200-250 mod NeoForge 1.21.1 packs.
     * Avoids huge unmeasured flag collections while keeping GC pauses predictable.
     */
    val BASELINE_JAVA_21_JVM_ARGS: List<String> = listOf(
        "-XX:+UseG1GC",
        "-XX:+UnlockExperimentalVMOptions",
        "-XX:G1NewSizePercent=20",
        "-XX:G1ReservePercent=20",
        "-XX:MaxGCPauseMillis=50",
        "-XX:G1HeapRegionSize=32M",
    )

    private const val MIN_OS_HEADROOM_MB: Long = 2048L
    private const val ABSOLUTE_MIN_ALLOCATION_MB: Int = 2048
    private const val MODPACK_RECOMMENDED_FLOOR_MB: Int = 4096
    private const val MAX_RECOMMENDED_CEILING_MB: Int = 16384

    fun recommend(totalSystemRamMb: Long): MemoryRecommendation {
        val safeCapMb = (totalSystemRamMb - MIN_OS_HEADROOM_MB)
            .coerceAtLeast(ABSOLUTE_MIN_ALLOCATION_MB.toLong())
            .coerceAtMost(MAX_RECOMMENDED_CEILING_MB.toLong())
            .toInt()
            .roundDownToStep(512)

        return when {
            totalSystemRamMb < 9_216L -> {
                // ~8 GB or lower
                val rec = 4096.coerceAtMost(safeCapMb)
                MemoryRecommendation(
                    recommendedMb = rec,
                    minSafeMb = ABSOLUTE_MIN_ALLOCATION_MB,
                    maxSafeMb = safeCapMb,
                    tierLabel = "8 GB System Tier",
                    adviceLevel = MemoryAdviceLevel.WARNING,
                    rationale = "Low-memory system detected. Createmon Adventures includes 200+ mods; 4 GB is the starting target, and closing background applications is advised.",
                    suggestedJvmArgs = BASELINE_JAVA_21_JVM_ARGS,
                )
            }

            totalSystemRamMb < 14_336L -> {
                // ~12 GB tier
                val rec = 6144.coerceAtMost(safeCapMb)
                MemoryRecommendation(
                    recommendedMb = rec,
                    minSafeMb = MODPACK_RECOMMENDED_FLOOR_MB,
                    maxSafeMb = safeCapMb,
                    tierLabel = "12 GB System Tier",
                    adviceLevel = MemoryAdviceLevel.OPTIMAL,
                    rationale = "Balanced 5-6 GB allocation recommended for 12 GB systems, preserving ample headroom for the operating system.",
                    suggestedJvmArgs = BASELINE_JAVA_21_JVM_ARGS,
                )
            }

            totalSystemRamMb < 20_480L -> {
                // ~16 GB tier
                val rec = 8192.coerceAtMost(safeCapMb)
                MemoryRecommendation(
                    recommendedMb = rec,
                    minSafeMb = MODPACK_RECOMMENDED_FLOOR_MB,
                    maxSafeMb = safeCapMb,
                    tierLabel = "16 GB System Tier",
                    adviceLevel = MemoryAdviceLevel.OPTIMAL,
                    rationale = "6-8 GB is the sweet spot on 16 GB systems for smooth Cobblemon & Create world generation.",
                    suggestedJvmArgs = BASELINE_JAVA_21_JVM_ARGS,
                )
            }

            totalSystemRamMb < 28_672L -> {
                // ~24 GB tier
                val rec = 9216.coerceAtMost(safeCapMb)
                MemoryRecommendation(
                    recommendedMb = rec,
                    minSafeMb = MODPACK_RECOMMENDED_FLOOR_MB,
                    maxSafeMb = safeCapMb,
                    tierLabel = "24 GB System Tier",
                    adviceLevel = MemoryAdviceLevel.OPTIMAL,
                    rationale = "8-10 GB allocation gives generous chunk and shader headroom without triggering long GC pauses.",
                    suggestedJvmArgs = BASELINE_JAVA_21_JVM_ARGS,
                )
            }

            else -> {
                // 32 GB+ tier
                val rec = 10240.coerceAtMost(safeCapMb)
                MemoryRecommendation(
                    recommendedMb = rec,
                    minSafeMb = MODPACK_RECOMMENDED_FLOOR_MB,
                    maxSafeMb = safeCapMb,
                    tierLabel = "32 GB+ System Tier",
                    adviceLevel = MemoryAdviceLevel.OPTIMAL,
                    rationale = "8-12 GB is recommended on 32 GB+ systems. Allocating above 12 GB rarely improves FPS and can increase GC latency.",
                    suggestedJvmArgs = BASELINE_JAVA_21_JVM_ARGS,
                )
            }
        }
    }

    fun evaluateAllocation(allocatedMb: Int, totalSystemRamMb: Long): MemoryValidationFeedback {
        val remainingForOs = totalSystemRamMb - allocatedMb
        return when {
            allocatedMb < ABSOLUTE_MIN_ALLOCATION_MB -> MemoryValidationFeedback(
                level = MemoryAdviceLevel.CRITICAL,
                message = "Allocation below 2 GB cannot start a modded Minecraft 1.21.1 instance.",
            )

            totalSystemRamMb > 0 && remainingForOs < MIN_OS_HEADROOM_MB -> MemoryValidationFeedback(
                level = MemoryAdviceLevel.CRITICAL,
                message = "Leaves less than 2 GB for the operating system (${remainingForOs.coerceAtLeast(0)} MB remaining). Reduce allocation to avoid freezes.",
            )

            allocatedMb < MODPACK_RECOMMENDED_FLOOR_MB -> MemoryValidationFeedback(
                level = MemoryAdviceLevel.WARNING,
                message = "Below 4 GB recommended minimum for Createmon Adventures (200+ mods). Expect out-of-memory crashes.",
            )

            allocatedMb > 12_288 -> MemoryValidationFeedback(
                level = MemoryAdviceLevel.WARNING,
                message = "Allocating over 12 GB can increase garbage collection pause times without improving gameplay.",
            )

            else -> MemoryValidationFeedback(
                level = MemoryAdviceLevel.OPTIMAL,
                message = "Healthy allocation for Createmon Adventures with ${remainingForOs / 1024} GB left for your OS.",
            )
        }
    }

    private fun Int.roundDownToStep(step: Int): Int = (this / step) * step
}
