package dev.knoir.catspeak.ml

import kotlin.math.abs

enum class CatPersonality(val displayName: String, val tagline: String) {
    DRAMATIC("Dramatic", "Oscar-worthy feline theatrics"),
    POLITE("Polite", "Distinguished & courteous"),
    GREMLIN("Gremlin", "Chaotic 3 AM energy"),
    LITERAL("Literal", "Plain acoustic interpretation"),
}

/**
 * 100% offline expressive phrasing engine combining intent, acoustic urgency/contour,
 * time of day, and chosen cat personality.
 */
object PhrasingEngine {
    fun translate(
        intent: String,
        analysis: AcousticAnalysis,
        personality: CatPersonality,
        catName: String,
        hourOfDay: Int = 12,
        seed: Int = (analysis.durationSec * 1000).toInt(),
    ): String {
        val urgent = analysis.urgencyLabel == "Urgent"
        val isMealWindow = hourOfDay in 6..9 || hourOfDay in 16..19
        val isLateNight = hourOfDay >= 22 || hourOfDay <= 5

        val pool = when (intent) {
            "Hungry" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    if (isMealWindow) "It is officially mealtime and I am wasting away before your eyes." else "I can see the bottom of the bowl. This is a humanitarian crisis.",
                    if (urgent) "FEED ME IMMEDIATELY. I have not eaten in literally minutes." else "A tragic, hollow stomach echoes through this house.",
                    "My ancestors were apex predators and yet here I am, begging for kibble.",
                )
                CatPersonality.POLITE -> listOf(
                    "Excuse me, would you terribly mind refilling my bowl at your earliest convenience?",
                    "Pardon the interruption—it seems dinner may be slightly behind schedule.",
                    "A modest portion of wet food would be deeply appreciated.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "SNACKS. NOW. NO THOUGHTS ONLY CRONCH.",
                    "Open the shiny can or I knock the mug off the counter.",
                    "Bowl empty. Chaos imminent. Choose wisely.",
                )
                CatPersonality.LITERAL -> listOf(
                    "Requesting food (${analysis.urgencyLabel.lowercase()}, ${"%.1f".format(analysis.activeDurationSec)}s vocalization).",
                    "Likely food-seeking meow (${analysis.pitchLabel}, ${analysis.contourLabel.lowercase()}).",
                )
            }

            "Door" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "A closed door is a personal insult. Open it at once.",
                    "I demand passage! (I may not actually walk through, that is my right.)",
                    "How dare you seal me off from the forbidden room.",
                )
                CatPersonality.POLITE -> listOf(
                    "Could you kindly open this door? I need to inspect the other side.",
                    "Pardon me, doorman—I'd like to pass through, please.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "LET ME IN. ACTUALLY LET ME OUT. ACTUALLY JUST HOLD IT OPEN.",
                    "Closed door detected. Initiating maximum vocal protest.",
                )
                CatPersonality.LITERAL -> listOf(
                    "Requesting door access or room transition (${analysis.burstCount} burst(s), ${analysis.urgencyLabel.lowercase()}).",
                )
            }

            "Attention" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "You are looking at a glowing rectangle instead of admiring me.",
                    "Drop everything. Chin scratches are overdue.",
                    "I have graciously made myself available for pets. Do not waste this opportunity.",
                )
                CatPersonality.POLITE -> listOf(
                    "Hello there—might you spare a moment for some gentle head scratches?",
                    "I'd love a bit of company whenever you have a free hand.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "PET ME. Look at me. I am the main character.",
                    "Keyboard looks warm. Moving directly onto your hands unless petted.",
                )
                CatPersonality.LITERAL -> listOf(
                    "Seeking social interaction or petting (${analysis.pitchLabel}, ${analysis.urgencyLabel.lowercase()}).",
                )
            }

            "Play" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "The hunt calls to me! Summon the feather wand at once!",
                    if (isLateNight) "Midnight has struck. Time for the sacred zoomies." else "My reflexes are wasted on this quiet living room. Entertain me!",
                )
                CatPersonality.POLITE -> listOf(
                    "Care for a brief game of chase? I'm feeling quite sprightly.",
                    "Would you mind tossing that toy? I promise to pounce with grace.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "EKEKEK. Target acquired. Unleash the string!",
                    "ZOOMIES ACTIVATED. Parkour off the couch in 3… 2… 1…",
                )
                CatPersonality.LITERAL -> listOf(
                    "Playful or predatory chatter/vocalization (${analysis.burstCount} burst(s), ${analysis.pitchLabel}).",
                )
            }

            "Annoyed" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "Unhand me immediately. You have crossed a sacred boundary.",
                    "I am deeply offended and shall remember this betrayal for at least ten minutes.",
                    "Cease whatever you are doing before the murder mittens deploy.",
                )
                CatPersonality.POLITE -> listOf(
                    "I would really prefer you stop that, if you don't mind.",
                    "Respectfully, I need a bit of personal space right now.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "NO. ABSOLUTELY NOT. Bap incoming.",
                    "Touch the belly one more time and see what happens.",
                )
                CatPersonality.LITERAL -> listOf(
                    "Irritation or boundary warning (${analysis.pitchLabel}, ${analysis.urgencyLabel.lowercase()}).",
                )
            }

            "Greeting" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "Ah, my loyal subject has returned! You may approach.",
                    "Mrrrp! Welcome back to my kingdom.",
                )
                CatPersonality.POLITE -> listOf(
                    "Oh, hello! Lovely to see you.",
                    "Good day! Just checking in with a friendly trill.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "MRRRP! Oh hey you're alive!!",
                    "You're back!! Did you bring anything good?!",
                )
                CatPersonality.LITERAL -> listOf(
                    "Friendly greeting vocalization (${analysis.contourLabel.lowercase()}, ${"%.1f".format(analysis.activeDurationSec)}s).",
                )
            }

            "Curious" -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "Hold everything—what is that mysterious noise? I must investigate!",
                    "Mrrp? Explain this new object immediately.",
                    "Something moved over there and I require a full briefing.",
                )
                CatPersonality.POLITE -> listOf(
                    "Pardon me, what are you up to over there? May I take a look?",
                    "How intriguing—what might that be?",
                )
                CatPersonality.GREMLIN -> listOf(
                    "Brrrp?! What's in the bag?? Let me stick my whole face in it.",
                    "WAIT A SECOND. What is THAT?!",
                )
                CatPersonality.LITERAL -> listOf(
                    "Inquisitive vocalization (${analysis.contourLabel}, ${analysis.pitchLabel}) — investigating something nearby.",
                )
            }

            else -> when (personality) {
                CatPersonality.DRAMATIC -> listOf(
                    "$catName has issued an official decree regarding: $intent.",
                    "Hear me now! This is unmistakably about $intent!",
                )
                CatPersonality.POLITE -> listOf(
                    "If I may, I believe I'm trying to mention: $intent.",
                )
                CatPersonality.GREMLIN -> listOf(
                    "$intent!! RIGHT NOW!!",
                )
                CatPersonality.LITERAL -> listOf(
                    "Matched custom intent '$intent' (${analysis.pitchLabel}, ${analysis.contourLabel}).",
                )
            }
        }

        val idx = abs(seed) % pool.size
        return pool[idx]
    }

    /**
     * Short few-shot voice anchors used to steer small on-device LLMs into the right persona.
     */
    fun styleExamplesFor(personality: CatPersonality): List<String> = when (personality) {
        CatPersonality.DRAMATIC -> listOf(
            "I can see the bottom of the bowl. This is a humanitarian crisis.",
            "A closed door is a personal insult. Open it at once.",
            "Drop everything. Chin scratches are overdue.",
        )
        CatPersonality.POLITE -> listOf(
            "Excuse me, would you terribly mind refilling my bowl at your earliest convenience?",
            "Pardon me, doorman—I'd like to pass through, please.",
            "Hello there—might you spare a moment for some gentle head scratches?",
        )
        CatPersonality.GREMLIN -> listOf(
            "SNACKS. NOW. NO THOUGHTS ONLY CRONCH.",
            "LET ME IN. ACTUALLY LET ME OUT. ACTUALLY JUST HOLD IT OPEN.",
            "ZOOMIES ACTIVATED. Parkour off the couch in 3… 2… 1…",
        )
        CatPersonality.LITERAL -> listOf(
            "Requesting food (urgent, 0.8s vocalization).",
            "Seeking social interaction or petting (mid pitch, rising contour).",
        )
    }
}
