package dev.balaji.moonrose.trainfree.insights.llm

/** ISO 639-1 code ("en", "sv", "de", "fr", "es", "it", "pt") of the device's current UI language. */
internal expect fun currentLanguageTag(): String

private val LANGUAGE_NAMES = mapOf(
    "sv" to "Swedish",
    "de" to "German",
    "fr" to "French",
    "es" to "Spanish",
    "it" to "Italian",
    "pt" to "Portuguese",
)

/** English name of the app language for LLM prompts; unsupported tags fall back to English. */
internal fun languageNameForTag(tag: String = currentLanguageTag()): String =
    LANGUAGE_NAMES[tag] ?: "English"
