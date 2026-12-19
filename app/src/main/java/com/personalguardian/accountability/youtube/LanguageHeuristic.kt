package com.personalguardian.accountability.youtube

/**
 * A cheap, local, offline first pass at "is this actually English?" — catches
 * the easy case (a title/description written in a non-Latin script such as
 * Hindi/Devanagari) before spending an AI call. It can NOT catch "Hinglish"
 * (Hindi spoken content with an English-script title) — see the honest
 * limitation noted in README and in VideoRanker.
 */
object LanguageHeuristic {

    // Unicode block ranges for scripts commonly used for Hindi and other
    // widely-spoken Indian languages, so a title in one of these is confidently
    // NOT English regardless of what YouTube's metadata says.
    private val nonLatinRanges = listOf(
        0x0900..0x097F, // Devanagari (Hindi, Marathi, Sanskrit)
        0x0980..0x09FF, // Bengali
        0x0A00..0x0A7F, // Gurmukhi (Punjabi)
        0x0A80..0x0AFF, // Gujarati
        0x0B00..0x0B7F, // Oriya
        0x0B80..0x0BFF, // Tamil
        0x0C00..0x0C7F, // Telugu
        0x0C80..0x0CFF, // Kannada
        0x0D00..0x0D7F  // Malayalam
    )

    fun looksNonLatinScript(text: String): Boolean =
        text.any { ch -> nonLatinRanges.any { range -> ch.code in range } }

    /** True only when there's a positive signal this is English — an explicit
     * audioLanguage/defaultLanguage of "en*" is the strongest signal available. */
    fun matchesEnglish(audioLanguage: String?): Boolean? =
        audioLanguage?.let { it.startsWith("en", ignoreCase = true) }
}
