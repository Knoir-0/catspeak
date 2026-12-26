package dev.knoir.catspeak.ml

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

data class PhraseRequest(
    val intent: String,
    val analysis: AcousticAnalysis,
    val personality: CatPersonality,
    val catName: String,
    val hourOfDay: Int = 12,
    val seed: Int = (analysis.durationSec * 1000).toInt(),
)

data class PhraseResult(
    val text: String,
    val usedLlm: Boolean,
    val modelName: String? = null,
)

/**
 * Prompt construction and output guardrails for small on-device LiteRT-LM models.
 * Pure Kotlin so it is fast and straightforward to unit-test without Android runtime.
 */
object LlmPhrasePromptBuilder {
    fun buildSystemInstruction(personality: CatPersonality): String {
        val personaDesc = when (personality) {
            CatPersonality.DRAMATIC -> "over-the-top theatrical royalty, dramatic and indignant"
            CatPersonality.POLITE -> "extremely courteous, gentle, and distinguished"
            CatPersonality.GREMLIN -> "chaotic, hyperactive 3 AM gremlin energy with occasional ALL CAPS"
            CatPersonality.LITERAL -> "plain, concise acoustic description"
        }
        val examples = PhrasingEngine.styleExamplesFor(personality)
            .joinToString("\n") { "- $it" }

        return """
            You translate a cat's meow into a single cute first-person sentence spoken by the cat.
            Voice: ${personality.displayName} ($personaDesc).
            Style examples:
            $examples
            Rules:
            - Output ONLY one short sentence (6 to 20 words).
            - Speak in first person ("I", "me", "my").
            - No quotation marks, no emojis, no labels, no preamble, no explanation.
        """.trimIndent()
    }

    fun buildUserPrompt(request: PhraseRequest): String {
        val timeContext = when (request.hourOfDay) {
            in 22..23, in 0..4 -> "late night"
            in 5..9 -> "morning / breakfast time"
            in 10..15 -> "afternoon"
            in 16..19 -> "evening / dinner time"
            else -> "night"
        }
        val traits = buildList {
            add(request.analysis.urgencyLabel.lowercase())
            add(request.analysis.pitchLabel.lowercase())
            add(request.analysis.contourLabel.lowercase())
            if (request.analysis.burstCount >= 2) add("${request.analysis.burstCount} bursts")
        }.joinToString(", ")

        return "Cat: ${request.catName}. Intent: ${request.intent}. Time: $timeContext. Meow sound: $traits. Translate into one sentence:"
    }

    private val THINK_BLOCK_REGEX = Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val UNCLOSED_THINK_REGEX = Regex("<think>.*", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LEADING_LABEL_REGEX = Regex(
        "^(translation|cat|meow|response|output|answer|quote)\\s*[:\\-]\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val META_PREFIXES = listOf(
        "here is ",
        "here's ",
        "sure,",
        "sure!",
        "certainly",
        "of course",
        "as an ai",
        "i cannot",
        "i can't",
    )

    /**
     * Cleans raw LLM output into a single crisp sentence, or returns `null` if the
     * output is unusable (so the hybrid engine can seamlessly fall back to PhrasingEngine).
     */
    fun sanitizeOutput(raw: String): String? {
        var cleaned = raw
            .replace(THINK_BLOCK_REGEX, "")
            .replace(UNCLOSED_THINK_REGEX, "")
            .trim()

        if (cleaned.isEmpty()) return null

        // Take the first non-empty line
        cleaned = cleaned.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null

        cleaned = cleaned
            .removePrefix("- ")
            .removePrefix("• ")
            .replace(LEADING_LABEL_REGEX, "")
            .trim()
            .trim('"', '“', '”', '\'', '`')
            .trim()

        if (cleaned.length !in 8..220) return null

        val lower = cleaned.lowercase()
        if (META_PREFIXES.any { lower.startsWith(it) }) return null

        val wordCount = cleaned.split(Regex("\\s+")).count { it.isNotBlank() }
        if (wordCount < 2 || wordCount > 36) return null

        return cleaned
    }
}

/**
 * Hybrid phrasing engine: uses an opt-in on-device LiteRT-LM model when downloaded & enabled,
 * and falls back seamlessly to the instant offline [PhrasingEngine] for Literal mode,
 * disabled/uninstalled models, timeouts, or malformed generations.
 */
class HybridPhrasingEngine(private val context: Context) {
    private val engineMutex = Mutex()
    private var loadedModelId: String? = null
    private var engine: Engine? = null
    private var activeBackendName: String? = null

    val isModelLoaded: Boolean
        get() = engine != null

    val loadedSpecId: String?
        get() = loadedModelId

    val backendLabel: String?
        get() = activeBackendName

    /**
     * Generates a translated cat phrase. Never throws: always falls back to [PhrasingEngine].
     */
    suspend fun generatePhrase(
        request: PhraseRequest,
        llmEnabled: Boolean,
        selectedModel: LlmModelSpec?,
    ): PhraseResult {
        val fallback = {
            PhraseResult(
                text = PhrasingEngine.translate(
                    intent = request.intent,
                    analysis = request.analysis,
                    personality = request.personality,
                    catName = request.catName,
                    hourOfDay = request.hourOfDay,
                    seed = request.seed,
                ),
                usedLlm = false,
                modelName = null,
            )
        }

        // Literal mode is a precise acoustic readout — deterministic template is always better.
        if (!llmEnabled || selectedModel == null || request.personality == CatPersonality.LITERAL) {
            return fallback()
        }

        if (!LlmModelCatalog.isInstalled(context, selectedModel)) {
            return fallback()
        }

        return withContext(Dispatchers.IO) {
            try {
                val generated = engineMutex.withLock {
                    val activeEngine = ensureEngineLoadedLocked(selectedModel) ?: return@withLock null
                    runInferenceLocked(activeEngine, selectedModel, request)
                }
                val sanitized = generated?.let { LlmPhrasePromptBuilder.sanitizeOutput(it) }
                if (sanitized != null) {
                    PhraseResult(
                        text = sanitized,
                        usedLlm = true,
                        modelName = selectedModel.displayName,
                    )
                } else {
                    fallback()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "LiteRT-LM phrasing fell back to template: ${t.message}")
                fallback()
            }
        }
    }

    /**
     * Pre-warms a downloaded model in the background so the first meow translation is fast.
     */
    suspend fun preload(spec: LlmModelSpec): Result<String> = withContext(Dispatchers.IO) {
        if (!LlmModelCatalog.isInstalled(context, spec)) {
            return@withContext Result.failure(IllegalStateException("${spec.displayName} is not downloaded"))
        }
        runCatching {
            engineMutex.withLock {
                ensureEngineLoadedLocked(spec)
                    ?: throw IllegalStateException("Could not initialize ${spec.displayName}")
                activeBackendName ?: "CPU"
            }
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeEngineLocked()
        }
    }

    fun close() {
        runCatching {
            engine?.close()
            engine = null
            loadedModelId = null
            activeBackendName = null
        }
    }

    private fun ensureEngineLoadedLocked(spec: LlmModelSpec): Engine? {
        if (engine != null && loadedModelId == spec.id) {
            return engine
        }
        closeEngineLocked()

        val modelFile = LlmModelCatalog.modelFile(context, spec)
        if (!modelFile.exists()) return null

        val cacheDir = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }
        val backendsToTry: List<Pair<String, Backend>> = if (spec.preferGpu) {
            listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
        } else {
            listOf("CPU" to Backend.CPU())
        }

        for ((label, backend) in backendsToTry) {
            try {
                val config = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backend,
                    maxNumTokens = MAX_CONTEXT_TOKENS,
                    cacheDir = cacheDir.absolutePath,
                )
                val created = Engine(config)
                created.initialize()
                engine = created
                loadedModelId = spec.id
                activeBackendName = label
                Log.i(TAG, "Loaded ${spec.displayName} on $label backend")
                return created
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to init ${spec.displayName} on $label: ${t.message}")
            }
        }
        return null
    }

    private suspend fun runInferenceLocked(
        activeEngine: Engine,
        spec: LlmModelSpec,
        request: PhraseRequest,
    ): String? = withTimeout(INFERENCE_TIMEOUT_MS) {
        val systemInstruction = Contents.of(
            LlmPhrasePromptBuilder.buildSystemInstruction(request.personality),
        )
        val conversationConfig = ConversationConfig(
            systemInstruction = systemInstruction,
            samplerConfig = SamplerConfig(
                topK = 40,
                topP = 0.92,
                temperature = 0.85,
            ),
        )
        val userPrompt = LlmPhrasePromptBuilder.buildUserPrompt(request)
        val thinkingConfig = if (spec.disableThinking) {
            ThinkingConfig(enableThinking = false)
        } else {
            null
        }

        val sb = StringBuilder()
        activeEngine.createConversation(conversationConfig).use { conversation ->
            val flow = if (thinkingConfig != null) {
                conversation.sendMessageStream(
                    text = userPrompt,
                    maxOutputToken = MAX_OUTPUT_TOKENS,
                    thinkingConfig = thinkingConfig,
                )
            } else {
                conversation.sendMessageStream(
                    text = userPrompt,
                    maxOutputToken = MAX_OUTPUT_TOKENS,
                )
            }
            flow.collect { message ->
                for (content in message.contents.contents) {
                    if (content is Content.Text) {
                        sb.append(content.text)
                    }
                }
            }
        }
        sb.toString().takeIf { it.isNotBlank() }
    }

    private fun closeEngineLocked() {
        runCatching { engine?.close() }
        engine = null
        loadedModelId = null
        activeBackendName = null
    }

    companion object {
        private const val TAG = "HybridPhrasingEngine"
        private const val MAX_CONTEXT_TOKENS = 512
        private const val MAX_OUTPUT_TOKENS = 48
        private const val INFERENCE_TIMEOUT_MS = 10_000L
    }
}
