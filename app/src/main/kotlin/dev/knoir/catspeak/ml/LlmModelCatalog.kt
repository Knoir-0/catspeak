package dev.knoir.catspeak.ml

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Specification for an opt-in downloadable LiteRT-LM (.litertlm) model hosted publicly
 * under Hugging Face's `litert-community` organization (no authentication required).
 */
data class LlmModelSpec(
    val id: String,
    val displayName: String,
    val tierLabel: String,
    val description: String,
    val fileName: String,
    val downloadUrl: String,
    val downloadSizeMb: Int,
    val estimatedRamMb: Int,
    val minDeviceTotalRamMb: Long,
    val recommended: Boolean = false,
    val preferGpu: Boolean = true,
    val disableThinking: Boolean = false,
)

data class DeviceRamInfo(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val isLowRamDevice: Boolean = false,
) {
    val totalRamGb: Double
        get() = totalRamMb / 1024.0
}

object DeviceMemoryEstimator {
    fun readDeviceRam(context: Context): DeviceRamInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return DeviceRamInfo(totalRamMb = 4096L, availableRamMb = 1536L, isLowRamDevice = false)
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(512L)
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(128L)
        return DeviceRamInfo(
            totalRamMb = totalMb,
            availableRamMb = availMb,
            isLowRamDevice = am.isLowRamDevice,
        )
    }
}

object LlmModelCatalog {
    const val MODELS_DIR_NAME = "llm_models"

    /**
     * Public, ungated `.litertlm` models from `huggingface.co/litert-community`,
     * ordered from smallest/fastest to highest quality.
     */
    val ALL_MODELS: List<LlmModelSpec> = listOf(
        LlmModelSpec(
            id = "smollm2_360m",
            displayName = "SmolLM2 360M",
            tierLabel = "Compact (360M)",
            description = "Fastest & lightest (~550 MB RAM). Cute, varied one-liners for most phones.",
            fileName = "SmolLM2_360M_instruct.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/SmolLM2-360M-Instruct/resolve/main/SmolLM2_360M_instruct.litertlm",
            downloadSizeMb = 356,
            estimatedRamMb = 550,
            minDeviceTotalRamMb = 2500L, // ~3 GB devices and up
            recommended = false,
            preferGpu = false,
            disableThinking = false,
        ),
        LlmModelSpec(
            id = "qwen3_0_6b_int4",
            displayName = "Qwen3 0.6B (INT4)",
            tierLabel = "Sweet Spot (0.6B · 4-bit)",
            description = "Best size-to-charm ratio (~750 MB RAM). Great persona & custom-intent humor.",
            fileName = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
            downloadSizeMb = 328,
            estimatedRamMb = 750,
            minDeviceTotalRamMb = 3500L, // ~4 GB devices and up
            recommended = true,
            preferGpu = true,
            disableThinking = true,
        ),
        LlmModelSpec(
            id = "qwen3_0_6b_int8",
            displayName = "Qwen3 0.6B (INT8)",
            tierLabel = "High Precision (0.6B · 8-bit)",
            description = "Higher-precision 0.6B (~1.0 GB RAM). Sharper phrasing on mid/high-RAM phones.",
            fileName = "Qwen3-0.6B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            downloadSizeMb = 585,
            estimatedRamMb = 1050,
            minDeviceTotalRamMb = 5500L, // ~6 GB devices and up
            recommended = false,
            preferGpu = true,
            disableThinking = true,
        ),
        LlmModelSpec(
            id = "qwen2_5_1_5b_int8",
            displayName = "Qwen2.5 1.5B (INT8)",
            tierLabel = "Polish Tier (1.5B · 8-bit)",
            description = "Wittiest & most consistent persona (~2.2 GB RAM). For 8 GB+ flagship devices.",
            fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            downloadSizeMb = 1524,
            estimatedRamMb = 2200,
            minDeviceTotalRamMb = 7500L, // ~8 GB devices and up
            recommended = false,
            preferGpu = true,
            disableThinking = false,
        ),
    )

    fun byId(id: String?): LlmModelSpec? = ALL_MODELS.firstOrNull { it.id == id }

    /**
     * Returns whether a model is safe to run on this device based on estimated total RAM
     * and Android's low-RAM flag.
     */
    fun fitsDevice(spec: LlmModelSpec, ram: DeviceRamInfo): Boolean {
        if (ram.isLowRamDevice && spec.estimatedRamMb > 600) return false
        return ram.totalRamMb >= spec.minDeviceTotalRamMb
    }

    /**
     * Filters the catalog to models that fit the current device's RAM.
     * Any model already downloaded on disk is kept visible so the user can manage/delete it.
     */
    fun visibleModels(
        ram: DeviceRamInfo,
        installedModelIds: Set<String> = emptySet(),
    ): List<LlmModelSpec> = ALL_MODELS.filter { spec ->
        fitsDevice(spec, ram) || spec.id in installedModelIds
    }

    fun hiddenModelCount(
        ram: DeviceRamInfo,
        installedModelIds: Set<String> = emptySet(),
    ): Int = ALL_MODELS.size - visibleModels(ram, installedModelIds).size

    fun modelsDir(context: Context): File = File(context.filesDir, MODELS_DIR_NAME).apply { mkdirs() }

    fun modelFile(context: Context, spec: LlmModelSpec): File = File(modelsDir(context), spec.fileName)

    fun isInstalled(context: Context, spec: LlmModelSpec): Boolean {
        val file = modelFile(context, spec)
        // Require non-trivial file size (> 1 MB) to avoid treating truncated remnants as valid
        return file.exists() && file.length() > 1_000_000L
    }

    fun installedModelIds(context: Context): Set<String> =
        ALL_MODELS.filter { isInstalled(context, it) }.map { it.id }.toSet()
}
