package app.mg4dash.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.mg4dash.R
import app.mg4dash.system.Prefs

/**
 * MG4Dash's own keyboard (#93): full width, large keys, the theme's colours. Android's keyboard does not fill
 * this screen. It serves MG4Dash's text fields, through [attach], and the Web app card's page ([over]). Letter keys show and type lower case
 * letters, and capitals while shift is on; a long press on a letter offers its accents in the top row. In Greek (#237),
 * a key switches between the Greek and the Latin letters, and the tonos is a key of its own, pressed before its vowel.
 */
class CarKeyboard(
    context: Context,
    language: String,
    private val numeric: Boolean = false,
    private val onText: (String) -> Unit = {},
    private val onBackspace: () -> Unit = {},
    private val onClear: () -> Unit = {},
    private val onDone: () -> Unit = {},
    /** Opens on the numbers and symbols (a phone number in a web page: +, *, #). */
    startOnSymbols: Boolean = false,
    /** In Greek: opens on the Latin letters (an address, a token, a password, an e-mail). */
    startOnLatin: Boolean = false,
) : LinearLayout(context) {
    private enum class Shift { OFF, ONCE, LOCK }

    private val bothAlphabets = language == GREEK
    private var latin = !bothAlphabets || startOnLatin
    private val letters = lettersFor(language)
    private val latinLetters = if (bothAlphabets) lettersFor("en") else letters
    /** The tonos key was pressed: the next vowel carries it. */
    private var tonos = false
    private var symbols = startOnSymbols
    private var shift = Shift.OFF
    private var accentsOf: Char? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        orientation = VERTICAL
        // Opaque under the translucent panel: the page must not show through the keys
        background = LayerDrawable(arrayOf(
            GradientDrawable().apply { setColor(Themes.color(context, R.color.bg_bottom)); corners(context, resources.getDimension(R.dimen.radius_panel), Soft.PANEL) },
            ContextCompat.getDrawable(context, R.drawable.bg_panel)!!))
        setPadding(dp(12), dp(12), dp(12), dp(4))
        rebuild()
    }

    private fun rebuild() {
        removeAllViews()
        when {
            numeric -> {
                addRow { "1234567890".forEach { char(it) } }
                addRow { char('-'); char('.'); backspace(1f); done(1f) }
            }
            symbols -> {
                addRow { "1234567890".forEach { char(it) } }
                addRow { "-/:;()€&@\"".forEach { char(it) } }
                addRow { "%_+=?!*#'".forEach { char(it) }; backspace(1.5f) }
                bottomRow(if (latin) LATIN_LABEL else GREEK_LABEL, switch = false)
            }
            else -> {
                val rows = if (latin) latinLetters else letters
                addRow { accentsOf?.let { accentKeys(it) } ?: rows[0].forEach { letter(it) } }
                addRow { rows[1].forEach { letter(it) } }
                addRow { shiftKey(); rows[2].forEach { letter(it) }; backspace(1.5f) }
                bottomRow("123", switch = bothAlphabets)
            }
        }
    }

    private fun bottomRow(layerLabel: String, switch: Boolean) = addRow {
        key(layerLabel, 1.5f, sp = 22f) { symbols = !symbols; accentsOf = null; tonos = false; rebuild() }
        if (switch) key(if (latin) GREEK_LABEL else LATIN_LABEL, 1f, sp = 22f) {
            latin = !latin; shift = Shift.OFF; tonos = false; accentsOf = null; rebuild()
        }
        char(',')
        key("", if (switch) 5f else 6f) { onText(" "); disarm() }
        char('.')
        done(1.5f)
    }

    private fun addRow(fill: LinearLayout.() -> Unit) {
        addView(LinearLayout(context).apply { orientation = HORIZONTAL; fill() }, LayoutParams(-1, dp(KEY_DP)).apply { bottomMargin = dp(GAP_DP) })
    }

    private fun LinearLayout.char(c: Char) = key(c.toString(), 1f) { onText(c.toString()); disarm() }

    /** The tonos waits for a vowel only: any other key is typed as it is and forgets it. */
    private fun disarm() { if (tonos) { tonos = false; rebuild() } }

    private fun LinearLayout.letter(key: Char) {
        if (key == TONOS) { tonosKey(); return }
        val c = if (tonos) withTonos(key) else key
        val v = key(cased(c), 1f) { type(c) }
        if (accents(key).isNotEmpty()) v.setOnLongClickListener { accentsOf = key; rebuild(); true }
    }

    /** The sign alone is small and high in its line: larger than the letters, and brought down in its key. */
    private fun LinearLayout.tonosKey() {
        key(TONOS.toString(), 1f, sp = 44f, accent = tonos) { tonos = !tonos; rebuild() }.apply { includeFontPadding = false; gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; setPadding(0, dp(12), 0, 0) }
    }

    /** The row of a long pressed letter: its accents, then a key to go back to the letters. */
    private fun LinearLayout.accentKeys(c: Char) {
        // "ΐ" and "ΰ" have no capital
        val choices = accents(c).filter { shift == Shift.OFF || it !in "ΐΰ" }
        choices.forEach { a -> key(cased(a), 1f) { accentsOf = null; type(a); rebuild() } }
        repeat(ROW_KEYS - 1 - choices.length) { addKey(View(context).apply { isClickable = true }, 1f).background = null }
        key("✕", 1f) { accentsOf = null; rebuild() }
    }

    /** What a letter key shows and types: the letter as shift makes it. */
    private fun cased(c: Char) = if (shift == Shift.OFF) c.toString() else c.uppercase()

    private fun type(c: Char) {
        onText(cased(c))
        if (shift == Shift.ONCE || tonos) { if (shift == Shift.ONCE) shift = Shift.OFF; tonos = false; rebuild() }
    }

    private fun LinearLayout.shiftKey() {
        val on = shift != Shift.OFF
        key(if (shift == Shift.LOCK) "⇪" else "⇧", 1.5f, sp = 32f, accent = on) {
            shift = if (shift == Shift.OFF) Shift.ONCE else Shift.OFF
            rebuild()
        }.setOnLongClickListener { shift = Shift.LOCK; rebuild(); true }
    }

    private fun LinearLayout.backspace(weight: Float) {
        addKey(ImageView(context).apply {
            setImageResource(R.drawable.ic_backspace); scaleType = ImageView.ScaleType.CENTER
            setColorFilter(Themes.color(context, R.color.text_value))
            contentDescription = "⌫"
            setOnClickListener { onBackspace(); disarm() }
            // As on the phone page's keypad
            setOnLongClickListener { onClear(); true }
        }, weight)
    }

    private fun LinearLayout.done(weight: Float) = key("OK", weight, sp = 22f, accent = true) { onDone() }

    private fun LinearLayout.key(label: String, weight: Float, sp: Float = 26f, accent: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label; gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * TEXT_SCALE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Themes.color(context, if (accent) R.color.accent_action else R.color.text_value))
            setOnClickListener { onClick() }
        }.also { addKey(it, weight) }

    private fun <T : View> LinearLayout.addKey(v: T, weight: Float): T {
        v.setBackgroundResource(R.drawable.bg_button)
        addView(v, LayoutParams(0, -1, weight).apply { if (childCount > 0) leftMargin = dp(GAP_DP) })
        return v
    }

    companion object {
        private const val KEY_DP = 66
        private const val GAP_DP = 8
        private const val ROW_KEYS = 10
        /** Labels 22 % larger than first drawn, in the same keys (#97). */
        private const val TEXT_SCALE = 1.22f
        /** Height of the letters layer: four rows and the padding. */
        const val HEIGHT_DP = 4 * (KEY_DP + GAP_DP) + 16

        private const val GREEK = "el"
        private const val LATIN_LABEL = "ABC"
        private const val GREEK_LABEL = "ΑΒΓ"
        internal const val TONOS = '΄'

        /** A Greek vowel with its tonos, any other letter as it is. */
        internal fun withTonos(c: Char): Char = "αεηιουω".indexOf(c).let { if (it < 0) c else "άέήίόύώ"[it] }

        internal fun lettersFor(language: String): List<String> = when (language) {
            // The Greek PC keyboard's: the question mark ";" and the tonos have their keys
            GREEK -> listOf(";ςερτυθιοπ", "ασδφγηξκλ$TONOS", "ζχψωβνμ")
            "fr" -> listOf("azertyuiop", "qsdfghjklm", "wxcvbn'")
            // Czech keyboards are QWERTZ too (#121)
            "de", "cs" -> listOf("qwertzuiop", "asdfghjkl", "yxcvbnm")
            else -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        }

        internal fun accents(c: Char): String = when (c) {
            'a' -> "àâäáãæ"
            'c' -> "çćč"
            'd' -> "ď"
            'e' -> "éèêëęě"
            'g' -> "ğ"
            'i' -> "îïíìı"
            'n' -> "ñň"
            'o' -> "ôöóòõœ"
            'r' -> "ř"
            's' -> "ßşš"
            't' -> "ť"
            'u' -> "ùûüúů"
            'y' -> "ÿý"
            'z' -> "ž"
            'ι' -> "ίϊΐ"
            'υ' -> "ύϋΰ"
            else -> withTonos(c).let { if (it == c) "" else it.toString() }
        }

        /**
         * Replaces Android's keyboard on a page's field, if the option is on (the default). [onVisible] lets the page make room.
         * [span] gives the keyboard's left and right edges on screen, e.g. those of two cards (#93); without it, or if it
         * returns null, the keyboard takes two thirds of the screen on the driver's side.
         */
        fun attach(field: EditText, span: (() -> IntArray?)? = null, onVisible: (Boolean) -> Unit = {}): () -> Unit {
            if (!Prefs(field.context).ownKeyboard) return {
                val imm = field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(field.windowToken, 0)
            }
            field.showSoftInputOnFocus = false
            val popup = Popup(field, span, onVisible) { hide -> forField(field, hide) }
            field.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) field.post { popup.show() }; false }
            return { popup.hide() }
        }

        /**
         * The keyboard for a field MG4Dash does not own: a page of the Web app card, in MG4Dash Web (#98). Over
         * [anchor]'s window, placed as by [attach]; [numeric]: digits only, [symbols]: on the numbers and symbols
         * first (a phone number), [latin]: on the Latin letters first, in Greek (an address, a password). Each key goes to [onText], [onBackspace], [onClear], and OK to
         * [onDone], which closes it. A touch outside it closes it too, unless [keepOn] says the touch is on the page.
         * [onClosed]: closed, by OK, a touch or the returned function.
         */
        fun over(anchor: View, numeric: Boolean, symbols: Boolean, span: (() -> IntArray?)?, keepOn: (Float, Float) -> Boolean,
                 onText: (String) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit, onDone: () -> Unit,
                 onClosed: () -> Unit, latin: Boolean = false): () -> Unit {
            val context = anchor.context
            val popup = Popup(anchor, span, onVisible = { if (!it) onClosed() }, keepOn = keepOn) { hide ->
                CarKeyboard(context, context.resources.configuration.locales[0].language, numeric,
                    onText, onBackspace, onClear, onDone = { onDone(); hide() }, startOnSymbols = symbols, startOnLatin = latin)
            }
            popup.show()
            return { popup.hide() }
        }

        /**
         * Same for a dialog's field. A popup does not sit where asked over a dialog, so the keyboard goes inside
         * the dialog, which takes the screen's width: two thirds of [box] on the driver's side, its content in the rest.
         * Call it once the dialog is shown. OK runs [onDone], or only closes the keyboard without it.
         */
        fun attachInDialog(field: EditText, dialog: Dialog, box: LinearLayout, onDone: (() -> Unit)? = null) {
            val context = field.context
            // The field's text follows MG4Dash's theme: the app's own text colour stayed white on the light dialog (#97)
            field.setTextColor(Themes.color(context, R.color.text_title))
            field.setHintTextColor(Themes.color(context, R.color.text_sub))
            if (!Prefs(context).ownKeyboard) return
            field.showSoftInputOnFocus = false
            var keyboard: CarKeyboard? = null
            fun visible(on: Boolean) { keyboard?.visibility = if (on) View.VISIBLE else View.GONE }
            keyboard = forField(field) { if (onDone != null) onDone() else visible(false) }
            val content = LinearLayout(context).apply { orientation = VERTICAL }
            (0 until box.childCount).map { box.getChildAt(it) }.also { box.removeAllViews() }.forEach { content.addView(it) }
            box.orientation = HORIZONTAL
            val gap = (16 * context.resources.displayMetrics.density).toInt()
            val keyboardParams = LayoutParams(0, -2, 2f).apply { gravity = Gravity.BOTTOM }
            if (Dock.rightSide(context)) {
                box.addView(content, LayoutParams(0, -2, 1f).apply { rightMargin = gap })
                box.addView(keyboard, keyboardParams)
            } else {
                box.addView(keyboard, keyboardParams)
                box.addView(content, LayoutParams(0, -2, 1f).apply { leftMargin = gap })
            }
            field.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) visible(true); false }
            dialog.window?.let { it.setLayout(LayoutParams.MATCH_PARENT, it.attributes.height) }
            // The keyboard needs the height
            Dialogs.hideBars(dialog)
            field.requestFocus()
            visible(true)
        }

        /** Left edge of [first] and right edge of [last] on screen, for [attach]'s span; null before they are laid out. */
        fun spanOf(first: View, last: View): IntArray? {
            if (first.width == 0 || last.width == 0) return null
            val a = IntArray(2).also { first.getLocationOnScreen(it) }
            val b = IntArray(2).also { last.getLocationOnScreen(it) }
            return intArrayOf(minOf(a[0], b[0]), maxOf(a[0] + first.width, b[0] + last.width))
        }

        /** An address, a password or an e-mail: never in Greek letters. */
        internal fun wantsLatin(inputType: Int) = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            inputType and InputType.TYPE_MASK_VARIATION in setOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)

        internal fun forField(field: EditText, onDone: () -> Unit) = CarKeyboard(
            field.context, field.context.resources.configuration.locales[0].language,
            numeric = field.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER,
            onText = { s ->
                val start = maxOf(field.selectionStart, 0); val end = maxOf(field.selectionEnd, 0)
                field.text.replace(minOf(start, end), maxOf(start, end), s)
            },
            onBackspace = {
                val start = maxOf(field.selectionStart, 0); val end = maxOf(field.selectionEnd, 0)
                if (start != end) field.text.delete(minOf(start, end), maxOf(start, end))
                else if (start > 0) field.text.delete(start - 1, start)
            },
            onClear = { field.text.clear() },
            onDone = onDone,
            startOnLatin = wantsLatin(field.inputType),
        )
    }

    /**
     * [keepOn]: a field of another window (Web app): the focus goes there, so it is not watched, and a touch outside
     * the keyboard closes it, unless [keepOn] is true for its place on screen. Otherwise [anchor] is MG4Dash's field.
     */
    private class Popup(private val anchor: View, private val span: (() -> IntArray?)?, private val onVisible: (Boolean) -> Unit,
                        private val keepOn: ((Float, Float) -> Boolean)? = null, private val make: (hide: () -> Unit) -> CarKeyboard) {
        private val context = anchor.context
        private var window: PopupWindow? = null
        private val focusWatch = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (!focused) hide() }
        private val detachWatch = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { hide() }
        }

        fun show() {
            if (window != null || !anchor.isAttachedToWindow || !anchor.isShown) return
            val density = context.resources.displayMetrics.density
            // The real width: the one Android gives apps is narrower than this screen
            val real = android.util.DisplayMetrics()
            (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(real)
            val end = real.widthPixels * 2 / 3
            // Two thirds of the screen on the driver's side, along the vertical bar or from the screen's margin
            val side = (Dock.keyboardMarginDp(context) * density).toInt()
            val right = Dock.rightSide(context)
            val edges = span?.invoke()?.takeIf { it.size == 2 && it[1] - it[0] > 0 }
            val left = edges?.get(0) ?: if (right) real.widthPixels - end else side
            val width = edges?.let { it[1] - it[0] } ?: (end - side)
            val keyboard = make { hide() }
            window = PopupWindow(keyboard, width, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                isFocusable = false; isClippingEnabled = false
                setBackgroundDrawable(ColorDrawable(0))
                isOutsideTouchable = keepOn != null
                keepOn?.let { keep ->
                    setTouchInterceptor { _, e ->
                        if (e.action != MotionEvent.ACTION_OUTSIDE) return@setTouchInterceptor false
                        if (!keep(e.rawX, e.rawY)) hide()
                        true
                    }
                }
                showAtLocation(anchor, Gravity.BOTTOM or Gravity.LEFT, left, (10 * density).toInt())
            }
            if (keepOn == null) anchor.viewTreeObserver.addOnWindowFocusChangeListener(focusWatch)
            anchor.addOnAttachStateChangeListener(detachWatch)
            if (keepOn == null) anchor.requestFocus()
            onVisible(true)
        }

        fun hide() {
            val w = window ?: return
            window = null
            if (anchor.viewTreeObserver.isAlive) anchor.viewTreeObserver.removeOnWindowFocusChangeListener(focusWatch)
            anchor.removeOnAttachStateChangeListener(detachWatch)
            w.dismiss()
            onVisible(false)
        }
    }
}
