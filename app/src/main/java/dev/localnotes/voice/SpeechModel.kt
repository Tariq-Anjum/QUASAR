package dev.localnotes.voice

enum class SpeechModel(val fileName: String, val bytes: Long, val sha256: String, val label: String) {
    TINY("ggml-tiny.bin", 77_691_713, "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21", "Basic · 78 MB"),
    SMALL("ggml-small-q5_1.bin", 190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", "Better · 190 MB"),
    TURBO("ggml-large-v3-turbo-q5_0.bin", 574_041_195, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2", "Best · 574 MB"),
}

internal val speechLanguages = listOf(
    "auto" to "Detect automatically", "en" to "English", "hi" to "Hindi", "ur" to "Urdu", "bn" to "Bengali",
    "ta" to "Tamil", "te" to "Telugu", "ml" to "Malayalam", "kn" to "Kannada", "mr" to "Marathi",
    "gu" to "Gujarati", "pa" to "Punjabi", "sa" to "Sanskrit", "ar" to "Arabic", "zh" to "Chinese",
    "nl" to "Dutch", "fr" to "French", "de" to "German", "id" to "Indonesian", "it" to "Italian",
    "ja" to "Japanese", "ko" to "Korean", "pt" to "Portuguese", "ru" to "Russian", "es" to "Spanish",
    "th" to "Thai", "tr" to "Turkish", "vi" to "Vietnamese",
)
