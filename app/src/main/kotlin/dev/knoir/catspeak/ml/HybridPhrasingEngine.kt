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
    val recentPhrases: List<String> = emptyList(),
)

data class PhraseResult(
    val text: String,
    val usedLlm: Boolean,
    val modelName: String? = null,
)

private data class PairedStyleExample(
    val situation: String,
    val tone: String,
    val time: String,
    val line: String,
)

/**
 * Prompt construction and output guardrails for small on-device LiteRT-LM models.
 * Pure Kotlin so it is fast and straightforward to unit-test without Android runtime.
 */
object LlmPhrasePromptBuilder {
    fun describeIntent(intent: String): String = when (intent.trim().lowercase()) {
        "hungry" -> "The cat is hungry and wants food right now."
        "door" -> "The cat wants you to open a closed door."
        "attention" -> "The cat wants petting, affection, and your attention."
        "play" -> "The cat wants to play and chase a toy."
        "annoyed" -> "The cat is annoyed and wants you to stop bothering it."
        "greeting" -> "The cat is happily greeting you."
        "curious" -> "The cat is curious about something interesting nearby."
        else -> "The cat is meowing about ${intent.trim()} and wants you to do something about it."
    }

    fun describeTone(analysis: AcousticAnalysis): String {
        val loudness = when (analysis.urgencyLabel) {
            "Urgent" -> "loud and demanding"
            "Clear" -> "clear and insistent"
            else -> "soft and gentle"
        }
        val delivery = when {
            analysis.isTrill -> "friendly trill"
            analysis.burstCount >= 3 -> "rapid chattering chirps"
            analysis.burstCount == 2 -> "repeated double meow"
            analysis.pitchSlopeHzPerSec > 90f -> "questioning, rising meow"
            analysis.pitchSlopeHzPerSec < -90f -> "grumpy, falling yowl"
            analysis.activeDurationSec >= 1.1f -> "long drawn-out wail"
            analysis.activeDurationSec <= 0.35f -> "short quick chirp"
            else -> "steady meow"
        }
        return "$loudness, $delivery"
    }

    fun describeTime(hourOfDay: Int): String = when (hourOfDay) {
        in 22..23, in 0..4 -> "late night"
        in 5..9 -> "morning"
        in 10..15 -> "afternoon"
        in 16..19 -> "evening"
        else -> "night"
    }

    private fun pairedExamplesFor(personality: CatPersonality): List<PairedStyleExample> = when (personality) {
        CatPersonality.DRAMATIC -> listOf(
            PairedStyleExample(
                situation = "The cat is hungry and wants food right now.",
                tone = "loud and demanding, long drawn-out wail",
                time = "morning",
                line = "I can see the bottom of the bowl. This is a humanitarian crisis.",
            ),
            PairedStyleExample(
                situation = "The cat wants you to open a closed door.",
                tone = "clear and insistent, repeated double meow",
                time = "afternoon",
                line = "A closed door is a personal insult. Open it at once.",
            ),
            PairedStyleExample(
                situation = "The cat wants petting, affection, and your attention.",
                tone = "soft and gentle, steady meow",
                time = "evening",
                line = "Drop everything. Chin scratches are overdue.",
            ),
            PairedStyleExample(
                situation = "The cat wants to play and chase a toy.",
                tone = "clear and insistent, rapid chattering chirps",
                time = "late night",
                line = "Midnight has struck. Summon the feather wand at once!",
            ),
        )
        CatPersonality.POLITE -> listOf(
            PairedStyleExample(
                situation = "The cat is hungry and wants food right now.",
                tone = "clear and insistent, steady meow",
                time = "morning",
                line = "Excuse me, would you terribly mind refilling my bowl at your earliest convenience?",
            ),
            PairedStyleExample(
                situation = "The cat wants you to open a closed door.",
                tone = "soft and gentle, repeated double meow",
                time = "afternoon",
                line = "Pardon me, doorman—could you kindly open this door so I may pass?",
            ),
            PairedStyleExample(
                situation = "The cat wants petting, affection, and your attention.",
                tone = "soft and gentle, friendly trill",
                time = "evening",
                line = "Hello there—might you spare a moment for some gentle head scratches?",
            ),
            PairedStyleExample(
                situation = "The cat is annoyed and wants you to stop bothering it.",
                tone = "clear and insistent, grumpy, falling yowl",
                time = "night",
                line = "Respectfully, I would prefer a bit of personal space right now.",
            ),
        )
        CatPersonality.GREMLIN -> listOf(
            PairedStyleExample(
                situation = "The cat is hungry and wants food right now.",
                tone = "loud and demanding, long drawn-out wail",
                time = "morning",
                line = "SNACKS. NOW. Open the shiny can or the mug hits the floor.",
            ),
            PairedStyleExample(
                situation = "The cat wants you to open a closed door.",
                tone = "loud and demanding, repeated double meow",
                time = "afternoon",
                line = "LET ME IN. Actually let me out. Actually just hold the door open.",
            ),
            PairedStyleExample(
                situation = "The cat wants to play and chase a toy.",
                tone = "clear and insistent, rapid chattering chirps",
                time = "late night",
                line = "ZOOMIES ACTIVATED. Unleash the string before I parkour off the couch!",
            ),
            PairedStyleExample(
                situation = "The cat is curious about something interesting nearby.",
                tone = "soft and gentle, questioning, rising meow",
                time = "evening",
                line = "WAIT A SECOND. What is in that bag and why isn't my face in it?",
            ),
        )
        CatPersonality.LITERAL -> listOf(
            PairedStyleExample(
                situation = "The cat is hungry and wants food right now.",
                tone = "loud and demanding, steady meow",
                time = "morning",
                line = "I am hungry and would like food.",
            ),
            PairedStyleExample(
                situation = "The cat wants you to open a closed door.",
                tone = "clear and insistent, repeated double meow",
                time = "afternoon",
                line = "Please open this closed door for me.",
            ),
        )
    }

    fun buildSystemInstruction(personality: CatPersonality): String {
        val personaDesc = when (personality) {
            CatPersonality.DRAMATIC -> "over-the-top theatrical royalty, dramatic, indignant, and witty"
            CatPersonality.POLITE -> "extremely courteous, gentle, refined, and charmingly formal"
            CatPersonality.GREMLIN -> "chaotic, hyperactive 3 AM gremlin energy with occasional ALL CAPS"
            CatPersonality.LITERAL -> "plain, direct, and concise"
        }
        val examplesBlock = pairedExamplesFor(personality).joinToString("\n") { ex ->
            "Situation: ${ex.situation} | Tone: ${ex.tone} | Time: ${ex.time}\nCat says: ${ex.line}"
        }

        return """
            You are a house cat talking directly to your human in English.
            Personality: ${personality.displayName} — $personaDesc.
            Write ONE short, natural first-person line spoken by the cat (5 to 18 words) that matches the situation and personality.
            Rules:
            - Speak as the cat directly to your human ("I", "me", "my", "you").
            - Output ONLY the cat's line. No quotes, no emojis, no labels, no preamble, no stage directions.
            - Never say "I am <object>" or repeat metadata words like "Situation" or "Tone".

            Examples:
            $examplesBlock
        """.trimIndent()
    }

    fun buildUserPrompt(request: PhraseRequest): String {
        val situation = describeIntent(request.intent)
        val tone = describeTone(request.analysis)
        val time = describeTime(request.hourOfDay)
        val avoid = request.recentPhrases
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .takeLast(2)

        return buildString {
            append("Situation: ").append(situation)
            append(" | Tone: ").append(tone)
            append(" | Time: ").append(time)
            if (avoid.isNotEmpty()) {
                append("\nSay something fresh and different from: ")
                append(avoid.joinToString(" / ") { "\"$it\"" })
            }
            append("\nCat says:")
        }
    }

    private val THINK_BLOCK_REGEX = Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val UNCLOSED_THINK_REGEX = Regex("<think>.*", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LEADING_LABEL_REGEX = Regex(
        "^(cat\\s+says|translation|cat|meow|response|output|answer|quote|line)\\s*[:\\-]\\s*",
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
        "the cat ",
        "situation:",
        "tone:",
    )
    private val PROMPT_LEAK_REGEX = Regex(
        "\\b(situation\\s*:|tone\\s*:|cat\\s+says\\s*:|\\d+\\s*hz)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val ADJECTIVE_INTENTS = setOf("hungry", "annoyed", "curious")

    /**
     * Cleans raw LLM output into a single crisp sentence, or returns `null` if the
     * output is unusable (so the hybrid engine can seamlessly fall back to PhrasingEngine).
     */
    fun sanitizeOutput(raw: String, intent: String? = null): String? {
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

        if (cleaned.length !in 14..220) return null

        val lower = cleaned.lowercase()
        if (META_PREFIXES.any { lower.startsWith(it) }) return null
        if (PROMPT_LEAK_REGEX.containsMatchIn(cleaned)) return null

        val wordCount = cleaned.split(Regex("\\s+")).count { it.isNotBlank() }
        if (wordCount < 4 || wordCount > 32) return null

        // Catch degenerate "I am door" / "I'm balcony" echoes for non-adjective intents
        val normalizedIntent = intent?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normalizedIntent != null && normalizedIntent !in ADJECTIVE_INTENTS) {
            val literalEcho = Regex(
                "^i(?:'m| am)\\s+(?:a\\s+|the\\s+)?${Regex.escape(normalizedIntent)}[.!?]*$",
                RegexOption.IGNORE_CASE,
            )
            if (literalEcho.matches(cleaned)) return null
        }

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
    private val recentByPersonality = mutableMapOf<CatPersonality, ArrayDeque<String>>()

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
                    val recent = request.recentPhrases.ifEmpty {
                        recentByPersonality[request.personality]?.toList().orEmpty()
                    }
                    val enrichedRequest = if (recent.isNotEmpty() && request.recentPhrases.isEmpty()) {
                        request.copy(recentPhrases = recent)
                    } else {
                        request
                    }
                    val raw = runInferenceLocked(activeEngine, selectedModel, enrichedRequest)
                    val sanitized = raw?.let { LlmPhrasePromptBuilder.sanitizeOutput(it, request.intent) }
                    if (sanitized != null) {
                        val history = recentByPersonality.getOrPut(request.personality) { ArrayDeque() }
                        history.addLast(sanitized)
                        while (history.size > MAX_RECENT_PHRASES) history.removeFirst()
                    }
                    sanitized
                }
                if (generated != null) {
                    PhraseResult(
                        text = generated,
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
                topK = 35,
                topP = 0.90,
                temperature = 0.72,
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
        private const val MAX_CONTEXT_TOKENS = 768
        private const val MAX_OUTPUT_TOKENS = 48
        private const val MAX_RECENT_PHRASES = 3
        private const val INFERENCE_TIMEOUT_MS = 10_000L
    }
}
