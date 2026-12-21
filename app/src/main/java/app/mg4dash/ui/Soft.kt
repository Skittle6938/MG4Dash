package app.mg4dash.ui

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.Spanned
import android.text.method.TransformationMethod
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.R
import java.util.Locale

/**
 * The Soft style ([app.mg4dash.system.Prefs.softStyle]) for what is drawn in code; the shared backgrounds, colours and
 * corners come from the theme (MgSoftShape, themes_soft.xml). No outline, large corners, what is on shown by its full
 * background, no spaced capitals. Everything here gives the Classic value back with the Classic style.
 */
object Soft {
    /** Corners drawn in code, in dp: a panel or a window, a button, a tile or a chip. */
    const val PANEL = 36
    const val BUTTON = 30
    const val TILE = 28

    /** [c]'s theme is the Soft one (a screen's own, or [Themes.themed]). */
    fun on(c: Context): Boolean {
        val tv = TypedValue()
        return c.theme.resolveAttribute(R.attr.mgSoft, tv, true) && tv.data != 0
    }

    /** What is on: Soft's full background, or [classic]. */
    fun lit(c: Context, classic: Int): Int = if (on(c)) Themes.color(c, R.color.lit) else classic

    /** What is written on [lit], or [classic]. */
    fun onLit(c: Context, classic: Int): Int = if (on(c)) Themes.color(c, R.color.on_lit) else classic

    /**
     * A button straight on the page: the light Soft one is nearly the page's own colour, so it takes the panels' there.
     * [res] is its background.
     */
    fun onPage(v: View, res: Int = R.drawable.bg_chip) {
        if (whiteOnPage(v.context)) v.background = android.view.ContextThemeWrapper(v.context, R.style.MgSoftOnPage).getDrawable(res)
    }

    /** The same for a background drawn in code: its colour when off. */
    fun idleOnPage(c: Context): Int = Themes.color(c, if (whiteOnPage(c)) R.color.panel else R.color.button_idle)

    private fun whiteOnPage(c: Context) = on(c) && Themes.isLight(c)

    /** Every text of [v] on the lit background (nothing in Classic). */
    fun ink(v: View) {
        if (!on(v.context)) return
        val c = Themes.color(v.context, R.color.on_lit)
        fun walk(x: View) { if (x is TextView) x.setTextColor(c) else if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i)) }
        walk(v)
    }

    /** A title or a button's word: no spaced capitals in Soft (nothing in Classic). */
    fun words(v: TextView) {
        if (!on(v.context)) return
        v.letterSpacing = 0f; v.transformationMethod = Sentence(v.context)
    }

    /** The spaced texts of an inflated screen, as [words]. */
    fun wordsIn(root: View) {
        if (!on(root.context)) return
        fun walk(x: View) { if (x is TextView) { if (x.letterSpacing != 0f) words(x) } else if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i)) }
        walk(root)
    }

    /** A button made of a word: as large as its place allows, up to 30 (nothing in Classic). Its width must be set by its parent. */
    fun button(v: TextView, lines: Int = 1, min: Float = 15f) {
        if (!on(v.context)) return
        words(v)
        FitText.apply(v, BUTTON_SP, min, lines)
    }
    const val BUTTON_SP = 30f

    /** Shows capitals as a sentence, whatever is written later; a text with styles is left as it is. */
    private class Sentence(c: Context) : TransformationMethod {
        private val locale = c.resources.configuration.locales[0]
        override fun getTransformation(source: CharSequence?, view: View?): CharSequence {
            if (source == null) return ""
            if (source is Spanned && source.getSpans(0, source.length, android.text.style.CharacterStyle::class.java).isNotEmpty()) return source
            // The same length always: the layout counts on it
            return sentence(source.toString(), locale).takeIf { it.length == source.length } ?: source
        }
        override fun onFocusChanged(view: View?, text: CharSequence?, focused: Boolean, direction: Int, previous: Rect?) {}
    }

    private val WORD = Regex("[\\p{L}\\p{N}]+(?:/[\\p{L}\\p{N}]+)*")
    private val KEPT = setOf("A/C", "AC", "DC", "V2L", "USB", "BT", "KERS", "ECO", "SAIC", "GPS", "SOC", "MG", "AA", "CPU", "DAB", "FM", "AM",
        "WLAN", "RDKS", "TPMS")
    /** German nouns keep their capital inside a text. */
    private val GERMAN = setOf("LADESTROM", "LIMIT", "STECKDOSE", "KABEL", "ANRUFE", "LEISTUNG", "SCHNITT", "FAHRT", "VERSION", "AUTO", "AUTOS",
        "SCHLÜSSEL", "SIE", "APPS", "TAG", "MONAT", "REKORD", "AKKU", "BATTERIE", "KLIMA")

    /** Greek capitals carry no accent, its small letters must: the titles' words as they are written small. */
    private val GREEK = ("κλιματισμός ενέργεια καιρός πολυμέσα όχημα θέση ανακύκλ φρέσκος αέρας ξεθάμπ ανενεργό ραδιόφωνο " +
        "λειτουργία φόρτιση διακοπή έναρξη όριο φόρτισης ρεύμα προγραμματισμένη πρόγραμμα ολοκλήρωση έως εξωτερική " +
        "πρίζα κατανάλωση πρόσφατη κατάν καλώδιο αποσυνδεδεμένο τώρα οδήγηση σύστημα υποβοήθηση οδηγού κατάσταση " +
        "οχήματος αρχική οθόνη εκκίνηση συντομεύσεις διαγνωστικά τηλέφωνο πρόσφατες κλήσεις επαφές πληκτρολόγιο μπαταρία " +
        "διάταξη αρχικής θέρμανση μπαταρίας θέμα ενημέρωση διαδρομής αξεσουάρ ισχύς ανάκτηση στιγμιαία μέσος " +
        "όρος συμβατότητα διαθέσιμη νέα έκδοση ελαστικά ξεκλείδωμα κλείδωμα καλωδίου διατήρηση κλιματισμού ενεργός " +
        "ανενεργός ολοκληρώθηκε αυτοκίνητο σβήστηκε κάτω από πάρτε κλειδί μαζί διαδρομές ήχος κατανομή " +
        "ήχου εμπρός πίσω αριστερά δεξιά ισοσταθμιστής γραμμή μορφές πληκτρολόγηση ανοιχτές όλες εφαρμογές " +
        "ήχοι ανά μήνα αυτοκινήτου ημέρα ειδοποίηση αντίγραφο ασφαλείας ρυθμίσεων χρονόμετρο όπλιση έτοιμο " +
        "ξανά νέο ρεκόρ ταχύτητα σημειώσεις εγγραφή κινητήρα έξω όχι " +
        "πακέτο ελάχ αιχμή ανάκτ πτώση τόξο καντράν χιόνι κανονική ισορροπία ιδανική ζώνη έντονη ")
        .trim().split(' ').associateBy { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").uppercase(Locale.ROOT) }

    /** "CHARGE LIMIT" → "Charge limit": only a text in capitals; the initials (AUTO, A/C, V2L…) stay. */
    internal fun sentence(s: String, locale: Locale): String {
        val letters = s.count { it.isLetter() }
        if (letters < 3 || s.count { it.isUpperCase() } * 2 <= letters) return s
        val words = WORD.findAll(s).toList()
        val android = s.startsWith("ANDROID")
        var first = true; var end = 0
        val out = StringBuilder()
        for (m in words) {
            val between = s.substring(end, m.range.first)
            if ('·' in between) first = true
            out.append(between); end = m.range.last + 1
            val w = m.value
            val kept = w in KEPT || w.length == 1 && between.endsWith("-") || w.any { it.isDigit() || it.isLowerCase() } ||
                w == "AUTO" && words.size <= 2 && !android
            if (kept) out.append(w) else {
                val low = GREEK.takeIf { locale.language == "el" }?.get(w) ?: w.lowercase(locale)
                out.append(if (first || android || locale.language == "de" && w in GERMAN) low.substring(0, 1).uppercase(locale) + low.substring(1) else low)
            }
            first = false
        }
        return out.append(s.substring(end)).toString()
    }
}

/** A title's letter spacing, none in Soft. */
var TextView.titleSpacing: Float
    get() = letterSpacing
    set(v) { letterSpacing = if (Soft.on(context)) 0f else v }

/** A title in capitals, a sentence in Soft. */
fun String.caps(c: Context, locale: Locale = Locale.getDefault()): String = if (Soft.on(c)) Soft.sentence(this, locale) else uppercase(locale)

/** An outline of [width] px, none in Soft. */
fun GradientDrawable.edge(c: Context, width: Int, color: Int) { if (!Soft.on(c)) setStroke(width, color) }

/** Corners of [classic] px, or [soft] dp in Soft (rounded ends at most, on a lower view). */
fun GradientDrawable.corners(c: Context, classic: Float, soft: Int = Soft.TILE) {
    cornerRadius = if (Soft.on(c)) soft * c.resources.displayMetrics.density else classic
}
