package app.mg4dash.system

import java.text.Normalizer

/** A text as the searches compare it: no accents, no capitals, and the Greek final "ς" as any "σ" (#237). */
object SearchText {
    private val MARKS = Regex("\\p{M}+")
    fun key(t: String): String = Normalizer.normalize(t, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace('ς', 'σ')
}
