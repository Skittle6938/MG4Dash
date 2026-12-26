package app.mg4dash.pages

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.CallLog.Calls
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Chronometer
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toDrawable
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.pages.PhoneActivity.Entry
import app.mg4dash.shortcuts.PhoneFavorites
import app.mg4dash.system.PhoneNumbers
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.CarKeyboard
import app.mg4dash.ui.FitText
import app.mg4dash.ui.Kit
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phone book, call log and dialler share a single contact card and the home widget's slots. */
internal class SimplePhone(private val page: PhonePage) {
    private val a = page.host.activity
    private val k = Kit(a)
    private val b = SimpleBoard(page.host)
    private val prefs = Prefs(a)
    private val recent = People()
    private val contacts = People()
    private val favourites = People(favourites = true)
    private var book = emptyList<Entry>()
    private var device: String? = null
    private var loaded = false
    private var chosen: Entry? = null
    private var typed = ""
    private var live: CallBanner.LiveCall? = null
    private val handset = b.label(0, 31f)
    private val star = k.roundButton(R.drawable.ic_star, 68) { toggleFavourite() }.apply {
        contentDescription = a.getString(R.string.simple_fav)
    }
    private val avatar = initials(74f).apply { transformationMethod = null }
    private val name = b.label(0, 45f, lines = 2).apply { gravity = Gravity.CENTER; transformationMethod = null }
    private val number = b.label(0, 31f, R.color.text_sub).apply { gravity = Gravity.CENTER }
    private val timer = Chronometer(a).apply { textSize = 31f; gravity = Gravity.CENTER; setTextColor(k.color(R.color.text_sub)) }
    /** The button changes with the call: a tap meant for what it said just before does nothing. */
    private var changedAt = 0L
    private val settled get() = android.os.SystemClock.uptimeMillis() - changedAt >= 1000
    private val call = b.button(R.string.ph_call) {
        val current = live
        when {
            !settled -> {}
            current == null -> selected()?.let { dial(it) }
            current.ringing -> {
                CallBanner.answer(a)
                // Still ringing: Telecom did not answer, the hands-free profile's own command (never the car's screen)
                name.postDelayed({
                    if (live?.ringing == true && page.host.pageLifecycle.lifecycle.currentState == Lifecycle.State.RESUMED) CallBanner.answerAgain(a)
                }, 3000)
            }
            else -> CallBanner.hangUp(a)
        }
    }
    private val decline = b.button(R.string.call_decline) { if (settled) CallBanner.hangUp(a) }.apply { visibility = View.GONE }
    private val bt = b.label(0, 39f, lines = 2).apply { gravity = Gravity.CENTER }
    private val total = b.Line(R.string.ph_contacts, R.drawable.ic_sc_profile)
    private val log = b.Line(R.string.simple_recent, R.drawable.ic_chrono)
    private var hideKeyboard: () -> Unit = {}

    internal fun hideKeyboard() = hideKeyboard.invoke()
    private val find: EditText = EditText(a).apply {
        hint = a.getString(R.string.sc_search)
        setSingleLine()
        setTextColor(k.color(R.color.text_value)); setHintTextColor(k.color(R.color.text_title))
        textSize = 29f
        setBackgroundResource(R.drawable.bg_button)
        setPadding(k.dp(16), 0, k.dp(16), 0)
        doAfterTextChanged { filter() }
    }

    fun mount(body: LinearLayout) {
        val history = b.panel(R.string.simple_recent, R.drawable.ic_chrono)
        recent.mount(history)
        b.driver.add(R.drawable.ic_chrono, R.string.simple_recent, history)
        b.driver.addLazy(R.drawable.ic_sc_profile, R.string.ph_contacts) {
            val directory = b.panel(R.string.ph_contacts, R.drawable.ic_sc_profile)
            directory.addView(find, k.lp(-1, k.dp(68), b = 10))
            contacts.mount(directory)
            hideKeyboard = CarKeyboard.attach(find, span = { CarKeyboard.spanOf(b.driver.view, b.middle) }) { open ->
                contacts.list.setPadding(0, 0, 0, if (open) k.dp(CarKeyboard.HEIGHT_DP) else 0)
            }
            directory
        }
        b.driver.addLazy(R.drawable.ic_apps, R.string.ph_keypad) { keypad() }
        b.driver.changed = { if (it != 1) hideKeyboard(); update() }
        val edit = b.button(R.string.simple_edit) { pickSlot { PhoneFavorites.edit(a, it, ::refresh) } }.apply {
            layoutParams = k.lp(k.dp(166), -1)
        }
        val slots = b.panel(R.string.simple_fav, R.drawable.ic_star, passenger = true, end = edit)
        favourites.mount(slots)
        favourites.empty.setOnClickListener { PhoneFavorites.edit(a, 0, ::refresh) }
        b.other.add(R.drawable.ic_star, R.string.simple_fav, slots)
        b.other.addLazy(R.drawable.ic_bluetooth, R.string.conn_bt) {
            b.panel(R.string.conn_bt, R.drawable.ic_bluetooth, true).apply {
                addView(bt, k.lp(-1, 0, 1.4f))
                addView(total.view, k.lp(-1, 0, 1f, t = 10))
                addView(log.view, k.lp(-1, 0, 1f, t = 10))
                addView(b.button(R.string.ph_sync) { PhoneActivity.sync(a, manual = true) }, k.lp(-1, 0, 1f, t = 18))
            }
        }
        b.middle.apply {
            val head = k.row()
            head.addView(b.icon(R.drawable.ic_bluetooth), k.lp(k.dp(42), k.dp(42)))
            head.addView(handset, k.lp(0, -1, 1f, l = 12))
            head.addView(star)
            addView(head, k.lp(-1, k.dp(68)))
            addView(avatar, k.lp(k.dp(168), k.dp(168), t = 24).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(name, k.lp(-1, 0, 1f, t = 10))
            addView(number, k.lp(-1, k.dp(54)))
            addView(timer, k.lp(-1, k.dp(54)))
            addView(k.row().apply {
                isBaselineAligned = false
                addView(call, k.lp(0, -1, 1f))
                addView(decline, k.lp(0, -1, 1f, l = 12))
            }, k.lp(-1, k.dp(100), t = 22))
        }
        b.mount(body)
        refresh()
        if (!BuildConfig.MOCK) observe()
    }

    private fun keypad(): LinearLayout {
        val erase = k.roundButton(R.drawable.ic_backspace, 66) { enter(typed.dropLast(1)) }.apply {
            setOnLongClickListener { enter(""); true }
        }
        val pad = b.panel(R.string.ph_keypad, R.drawable.ic_apps, end = erase)
        for (digits in "123456789*0#".chunked(3)) {
            val row = k.row()
            digits.forEachIndexed { index, digit ->
                val key = b.button(0) { enter(typed + digit) }.apply {
                    text = digit.toString()
                    FitText.apply(this, 40f, 30f)
                    if (digit == '0') setOnLongClickListener { enter(typed + "+"); true }
                }
                row.addView(key, k.lp(0, -1, 1f, l = if (index == 0) 0 else 10))
            }
            pad.addView(row, k.lp(-1, 0, 1f, t = 10))
        }
        return pad
    }

    private fun enter(value: String) { typed = value; update() }
    private fun selected() = if (b.driver.index != 2) chosen else typed.takeIf { it.isNotBlank() }?.let { Entry(PhoneNumbers.show(a, it), it, "") }

    private fun choose(entry: Entry) {
        hideKeyboard()
        chosen = entry
        if (b.driver.index == 2) b.driver.select(0)
        update()
    }

    private fun dial(entry: Entry) {
        if (live != null) return
        hideKeyboard()
        PhoneActivity.placeCall(a, entry.number)
    }

    fun bind(phone: String?, calls: List<Entry>, entries: List<Entry>) {
        if (loaded && device != phone) { chosen = null; typed = ""; find.text.clear() }
        loaded = true
        device = phone
        book = entries
        if (chosen == null) chosen = calls.firstOrNull() ?: entries.firstOrNull()
        handset.text = phone ?: a.getString(R.string.ph_not_connected)
        bt.text = handset.text
        val counts = java.text.NumberFormat.getIntegerInstance()
        total.value.text = counts.format(book.size)
        log.value.text = counts.format(calls.size)
        recent.set(calls, if (phone == null) R.string.ph_no_phone else R.string.ph_no_calls)
        filter()
        refresh()
    }

    private fun filter() = contacts.set(PhoneActivity.search(book, find.text.toString()),
        when {
            book.isNotEmpty() -> R.string.simple_no_match
            device == null -> R.string.ph_no_phone
            else -> R.string.ph_no_contacts
        })

    private fun slots() = List(PhoneFavorites.count(prefs)) { PhoneFavorites.get(prefs, it) }

    private fun refresh() {
        favourites.set(slots().filterNotNull().map { Entry(PhoneNumbers.name(a, it.name, it.number), it.number, PhoneNumbers.show(a, it.number)) }, R.string.sw_fav_pick)
        update()
    }

    private fun pickSlot(pick: (Int) -> Unit) {
        val labels = slots().mapIndexed { i, f -> "${i + 1}    " + (f?.let { PhoneNumbers.name(a, it.name, it.number) } ?: "—") }
        Windows.pick(a, a.getString(R.string.simple_fav), labels, onPick = pick)
    }

    private fun slot(entry: Entry) = slots().indexOfFirst {
        it != null && android.telephony.PhoneNumberUtils.stripSeparators(it.number) ==
            android.telephony.PhoneNumberUtils.stripSeparators(entry.number)
    }

    private fun toggleFavourite() {
        val entry = selected() ?: return
        val index = slot(entry)
        if (index >= 0) {
            PhoneFavorites.set(prefs, index, null)
            refresh()
        } else {
            fun save(i: Int) {
                PhoneFavorites.set(prefs, i, PhoneFavorites.Fav(entry.name, entry.number))
                refresh()
            }
            val free = slots().indexOf(null)
            if (free >= 0) save(free) else pickSlot(::save)
        }
    }

    private fun initials(size: Float) = b.label(0, size).apply {
        gravity = Gravity.CENTER
        setTextColor(Soft.onLit(a, Themes.select(a)))
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(k.color(R.color.lit)) }
    }

    private fun letters(s: String) = s.split(' ').filter { it.firstOrNull()?.isLetter() == true }
        .take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "☎" }

    private fun update() {
        val entry = selected()
        val onCall = live != null
        star.visibility = if (onCall || entry == null) View.INVISIBLE else View.VISIBLE
        star.isSelected = entry != null && slot(entry) >= 0
        star.setBackgroundResource(R.drawable.bg_chip)
        star.setColorFilter(if (star.isSelected) Soft.onLit(a, Themes.select(a)) else k.color(R.color.text_title))
        val label = when {
            onCall -> live?.who ?: a.getString(R.string.call_banner)
            entry != null -> entry.name
            b.driver.index == 2 -> "—"
            else -> handset.text.toString()
        }
        avatar.text = letters(label)
        name.text = label
        number.text = if (live?.ringing == true) a.getString(R.string.call_incoming)
            else if (onCall && live?.who != null) a.getString(R.string.call_banner)
            else entry?.let { PhoneNumbers.show(a, it.number) }?.takeIf { !onCall && it != label }.orEmpty()
        val timed = live?.active == true
        number.visibility = if (timed) View.GONE else View.VISIBLE
        timer.visibility = if (timed) View.VISIBLE else View.GONE
        call.isEnabled = onCall || entry != null
        call.alpha = if (call.isEnabled) 1f else .4f
        paintCalls()
        recent.notifyDataSetChanged(); contacts.notifyDataSetChanged(); favourites.notifyDataSetChanged()
    }

    /** Call; Answer and Decline while it rings; Hang up for any other call. */
    private fun paintCalls() {
        val ringing = live?.ringing == true
        decline.visibility = if (ringing) View.VISIBLE else View.GONE
        val label = if (ringing) R.string.call_answer else if (live != null) R.string.call_hang_up else R.string.ph_call
        if (call.tag == label) return
        if (call.tag != null) changedAt = android.os.SystemClock.uptimeMillis()
        call.tag = label
        paint(call, label, danger = live != null && !ringing, half = ringing)
        if (ringing) {
            paint(decline, R.string.call_decline, danger = true, half = true)
            FitText.together(listOf(call, decline))
        } else call.setTag(R.id.fit_group, null)
    }

    private fun paint(key: TextView, label: Int, danger: Boolean, half: Boolean) {
        key.text = a.getString(label)
        val tint = if (danger) k.color(R.color.accent_danger) else Themes.energy(a)
        key.setBackgroundResource(R.drawable.bg_chip)
        if (Soft.on(a)) {
            key.backgroundTintList = android.content.res.ColorStateList.valueOf(tint)
            key.setTextColor(if (androidx.core.graphics.ColorUtils.calculateLuminance(tint) > .3) Color.BLACK else Color.WHITE)
        } else key.setTextColor(tint)
        val icon = AppCompatResources.getDrawable(a, if (danger) R.drawable.ic_call_end else R.drawable.ic_phone)?.mutate()
        icon?.setTint(key.currentTextColor)
        icon?.setBounds(0, 0, k.dp(38), k.dp(38))
        key.setCompoundDrawables(icon, null, null, null)
        key.setPadding(k.dp(if (half) 20 else 52), 0, k.dp(if (half) 20 else 90), 0)
        FitText.apply(key, 35f, 20f)
    }

    /** The call read by the last tick: its card, and its time since it was answered. */
    internal fun show(current: CallBanner.LiveCall?) {
        if (current == live) return
        current?.since?.let { timer.base = it }
        live = current
        update()
    }

    /** The car owns its call screen. Show the real HFP call here while Dash is in front. */
    private fun observe() {
        page.host.pageLifecycle.lifecycleScope.launch {
            page.host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var tick = 0
                try {
                    while (true) {
                        val current = withContext(Dispatchers.IO) { CallBanner.live(a) }
                        show(current)
                        if (current?.active == true) timer.start() else timer.stop()
                        if (++tick % 5 == 0 && withContext(Dispatchers.IO) { PhoneActivity.connectedPhone() } != device) page.load()
                        delay(1000)
                    }
                } finally { timer.stop() }
            }
        }
    }

    private inner class People(private val favourites: Boolean = false) : BaseAdapter() {
        private var items = emptyList<Entry>()
        val empty = b.label(0, 29f, R.color.text_sub, 4).apply { gravity = Gravity.CENTER }
        val list = ListView(a).apply {
            adapter = this@People
            divider = null; dividerHeight = k.dp(10)
            selector = Color.TRANSPARENT.toDrawable()
            clipToPadding = false
        }

        fun mount(panel: LinearLayout) {
            panel.addView(empty, k.lp(-1, 0, 1f))
            panel.addView(list, k.lp(-1, 0, 1f))
            list.emptyView = empty
        }

        fun set(entries: List<Entry>, message: Int) {
            items = entries
            empty.setText(message)
            notifyDataSetChanged()
        }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
            val row = convert?.tag as? PersonRow ?: PersonRow()
            row.bind(items[position])
            return row.view
        }

        private inner class PersonRow {
            val view = k.row().apply {
                tag = this@PersonRow
                setPadding(k.dp(16), k.dp(8), k.dp(12), k.dp(8))
                minimumHeight = k.dp(if (favourites && items.size <= 3) 141 else 105)
                setBackgroundResource(R.drawable.bg_chip)
            }
            private val idleBackground = view.background
            private val selectedBackground = AppCompatResources.getDrawable(a, R.drawable.bg_chip)!!.mutate().apply {
                state = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_selected)
            }.current
            val icon = b.icon(R.drawable.ic_phone)
            val badge = initials(29f)
            val title = b.label(0, 31f).apply { transformationMethod = null }
            val detail = b.label(0, 25f)
            val phone = k.roundButton(R.drawable.ic_phone, 72, R.color.accent_energy) {}

            init {
                view.addView(icon, k.lp(k.dp(38), k.dp(38), r = 13))
                view.addView(badge, k.lp(k.dp(72), k.dp(72), r = 13))
                view.addView(k.column().apply {
                    addView(title, k.lp(-1, k.dp(40)))
                    addView(detail, k.lp(-1, k.dp(34)))
                }, k.lp(0, -2, 1f, r = 8))
                view.addView(phone)
            }

            fun bind(e: Entry) {
                val on = selected() == e
                val (symbol, tint) = when (e.type) {
                    Calls.INCOMING_TYPE -> R.drawable.ic_call_in to R.color.accent_cold
                    Calls.OUTGOING_TYPE -> R.drawable.ic_call_out to R.color.accent_energy
                    Calls.MISSED_TYPE, Calls.REJECTED_TYPE -> R.drawable.ic_call_missed to R.color.accent_danger
                    else -> 0 to R.color.text_sub
                }
                val ink = Soft.onLit(a, Themes.select(a))
                // The ListView owns isSelected. Keep our contact selection independent of its focus.
                view.background = if (on) selectedBackground else idleBackground
                icon.visibility = if (symbol == 0) View.GONE else View.VISIBLE
                icon.setImageResource(symbol)
                icon.setColorFilter(if (on) ink else k.color(tint))
                badge.visibility = if (favourites) View.VISIBLE else View.GONE
                badge.text = letters(e.name)
                title.text = e.name
                detail.text = e.detail
                title.setTextColor(if (on) ink else k.color(if (tint == R.color.accent_danger) tint else R.color.text_value))
                detail.setTextColor(if (on) ink else k.color(R.color.text_sub))
                view.setOnClickListener { choose(e) }
                phone.setColorFilter(Themes.energy(a))
                phone.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (on) k.color(R.color.panel) else androidx.core.graphics.ColorUtils.setAlphaComponent(Themes.energy(a), 29))
                }
                phone.contentDescription = a.getString(R.string.ph_call) + " " + e.name
                phone.setOnClickListener { choose(e); dial(e) }
                phone.visibility = if (live == null) View.VISIBLE else View.GONE
            }
        }
    }
}
