package app.mg4dash.pages

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import app.mg4dash.ui.Soft
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Apps
import app.mg4dash.system.Log
import app.mg4dash.ui.Dock
import app.mg4dash.ui.PageActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phone page: recent calls, contacts with search, keypad.
 * Data comes from the phone connected over Bluetooth (PBAP → ContactsProvider and call
 * log, like the SAIC app); calls go through Telecom's HFP account. The car's own call screen never covers it
 * ([app.mg4dash.system.CallScreenGuard]): SAIC's small card or MG4Dash's red banner shows the call.
 */
class PhoneActivity : PageActivity() {
    /** Its lists scroll on their own (Grand affichage). */
    override val scrollsWhenBig = false
    override fun simpleLayout(prefs: app.mg4dash.system.Prefs) = prefs.simpleLayout(prefs.phoneLayout)
    override val pageTitle get() = getString(R.string.title_phone)
    override val page = Dock.Page.PHONE

    data class Entry(val name: String, val number: String, val detail: String, val type: Int = 0)

    companion object {
        internal fun search(contacts: List<Entry>, q: String): List<Entry> {
            fun norm(t: String) = app.mg4dash.system.SearchText.key(t)
            val digits = q.filter { it.isDigit() }
            if (digits.isNotEmpty() && q.none { it.isLetter() }) {
                // A number typed as it is written ("06 12"), or digits that belong to a name ("Garage 24")
                return contacts.filter { digits in it.number.filter(Char::isDigit) || norm(q).trim() in norm(it.name) }
            }
            val words = norm(q).split(' ').filter { it.isNotBlank() }
            return if (words.isEmpty()) contacts else contacts.filter { e ->
                val key = norm(e.name) + " " + e.number.filter { it.isDigit() }
                words.all { it in key }
            }
        }

        /** Recent calls of the connected phone (log synced by PBAP), newest to oldest. */
        fun recentCalls(ctx: Context, max: Int = 100): List<Entry> {
            if (BuildConfig.MOCK) return mockCalls()
            return try {
                ctx.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE),
                    null, null, CallLog.Calls.DATE + " DESC",
                )?.use { c ->
                    val out = ArrayList<Entry>()
                    while (c.moveToNext() && out.size < max) {
                        val number = c.getString(1) ?: continue
                        val name = app.mg4dash.system.PhoneNumbers.name(ctx, c.getString(0)?.takeIf { it.isNotBlank() } ?: number, number)
                        val ago = DateUtils.getRelativeTimeSpanString(c.getLong(3), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                        out.add(Entry(name, number, ago, c.getInt(2)))
                    }
                    out
                } ?: emptyList()
            } catch (e: Exception) {
                Log.w("Phone", "call log: ${e.message}"); emptyList()
            }
        }

        /** First bonded phone currently connected over Bluetooth, or null. */
        @android.annotation.SuppressLint("MissingPermission")
        internal fun connectedDevice(adapter: BluetoothAdapter? = null): android.bluetooth.BluetoothDevice? = try {
            val a = adapter ?: BluetoothAdapter.getDefaultAdapter()
            a?.bondedDevices?.firstOrNull { d ->
                try { d.javaClass.getMethod("isConnected").invoke(d) as Boolean } catch (_: Throwable) { false }
            }
        } catch (_: Throwable) { null }

        /** Name of the phone connected hands-free (HFP), or null. */
        // System app: the runtime permissions are granted at install (privileged, platform-signed)
        @android.annotation.SuppressLint("MissingPermission")
        fun connectedPhone(): String? {
            if (BuildConfig.MOCK) return "Pixel 8"
            return connectedDevice()?.name
        }

        /** Call through the Bluetooth hands-free account (HFP), like the SAIC app. */
        // System app: the runtime permissions are granted at install (privileged, platform-signed)
        @android.annotation.SuppressLint("MissingPermission")
        fun placeCall(ctx: Context, number: String) {
            val n = number.trim()
            if (n.isEmpty()) return
            if (BuildConfig.MOCK) { app.mg4dash.ui.Toasts.show(ctx, "☎ $n"); return }
            try {
                val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                val hfp = tm.callCapablePhoneAccounts.firstOrNull { it.componentName.flattenToShortString().contains("HfpClientConnectionService") }
                if (hfp == null) { app.mg4dash.ui.Toasts.show(ctx, R.string.ph_no_phone, long = true); return }
                val extras = Bundle().apply { putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, hfp) }
                app.mg4dash.system.CallScreenGuard.placedHere(ctx)
                tm.placeCall(Uri.fromParts("tel", n, null), extras)
                app.mg4dash.system.SaicPhone.keepBehind(ctx)
                Log.i("Phone", "call started")
            } catch (e: Exception) {
                Log.w("Phone", "call: ${e.message}")
                app.mg4dash.ui.Toasts.show(ctx, R.string.ph_call_failed, long = true)
            }
        }

        private fun mockCalls() = listOf(
            Entry("Claire Martin", "+33 6 12 34 56 78", "12 min", CallLog.Calls.INCOMING_TYPE),
            Entry("Garage MG", "+33 1 23 45 67 89", "1 h", CallLog.Calls.OUTGOING_TYPE),
            Entry("+33 7 98 76 54 32", "+33 7 98 76 54 32", "3 h", CallLog.Calls.MISSED_TYPE),
            Entry("Paul Durand", "+33 6 55 44 33 22", "Yesterday", CallLog.Calls.OUTGOING_TYPE),
            Entry("Claire Martin", "+33 6 12 34 56 78", "Yesterday", CallLog.Calls.INCOMING_TYPE),
            Entry("Sophie Leroy", "+33 6 11 22 33 44", "2 days", CallLog.Calls.MISSED_TYPE),
        )

        /** Phone book of the connected phone (ContactsProvider, filled by PBAP), sorted by name. */
        fun contacts(ctx: Context): List<Entry> {
            if (BuildConfig.MOCK) return mockContacts()
            return try {
                ctx.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL),
                    null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC",
                )?.use { c ->
                    val out = ArrayList<Entry>()
                    val seen = HashSet<String>()
                    while (c.moveToNext()) {
                        val name = c.getString(0) ?: continue
                        val number = c.getString(1) ?: continue
                        if (!seen.add(name + "|" + number.filter { it.isDigit() })) continue
                        val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(ctx.resources, c.getInt(2), c.getString(3)).toString()
                        out.add(Entry(app.mg4dash.system.PhoneNumbers.name(ctx, name, number), number, "$label · ${app.mg4dash.system.PhoneNumbers.show(ctx, number)}"))
                    }
                    out
                } ?: emptyList()
            } catch (e: Exception) {
                Log.w("Phone", "contacts: ${e.message}"); emptyList()
            }
        }

        /** Triggers PBAP sync on [proxy], or attempts `connect(device)` when no PBAP device is connected yet. */
        internal fun syncWithProxy(
            ctx: Context,
            proxy: android.bluetooth.BluetoothProfile,
            pbapState: Int,
            fallbackDevice: () -> android.bluetooth.BluetoothDevice?,
            manual: Boolean,
        ): Boolean {
            var started = 0
            val devices = try { proxy.connectedDevices.orEmpty() } catch (_: Throwable) { emptyList() }
            if (devices.isNotEmpty()) {
                for (d in devices) {
                    for (m in listOf("downloadPhoneBook", "downloadCallLog")) {
                        try {
                            val res = proxy.javaClass.getMethod(m, android.bluetooth.BluetoothDevice::class.java).invoke(proxy, d)
                            Log.i("Phone", "$m → $res"); started++
                        } catch (e: Throwable) {
                            Log.w("Phone", "$m unavailable: ${(e.cause ?: e).message}")
                        }
                    }
                }
            } else {
                val dev = fallbackDevice()
                Log.w("Phone", "PBAP connectedDevices empty (pbapState=$pbapState, btConnected=${dev != null})")
                if (dev != null) {
                    try {
                        val res = proxy.javaClass.getMethod("connect", android.bluetooth.BluetoothDevice::class.java).invoke(proxy, dev)
                        Log.i("Phone", "PBAP connect → $res")
                        if (res == true) started++
                    } catch (e: Throwable) {
                        Log.w("Phone", "PBAP connect unavailable: ${(e.cause ?: e).message}")
                    }
                }
            }
            if (manual) app.mg4dash.ui.Toasts.show(ctx, if (started > 0) R.string.ph_sync_started else R.string.ph_no_phone)
            return started > 0
        }

        /** Asks the connected phone (PBAP) to send its phone book and call log again. */
        @android.annotation.SuppressLint("MissingPermission")
        fun sync(ctx: Context, manual: Boolean) {
            if (BuildConfig.MOCK) return
            val appCtx = ctx.applicationContext
            val adapter = try { BluetoothAdapter.getDefaultAdapter() } catch (e: Throwable) { Log.w("Phone", "BT adapter unavailable: ${e.message}"); null } ?: return
            val ok = try {
                adapter.getProfileProxy(appCtx, object : android.bluetooth.BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile) {
                        try {
                            val pbapState = try { adapter.getProfileConnectionState(17) } catch (_: Throwable) { -1 }
                            syncWithProxy(appCtx, proxy, pbapState, { connectedDevice(adapter) }, manual)
                        } finally {
                            adapter.closeProfileProxy(profile, proxy)
                        }
                    }
                    override fun onServiceDisconnected(profile: Int) {}
                }, 17 /* BluetoothProfile.PBAP_CLIENT */)
            } catch (e: Throwable) {
                Log.w("Phone", "PBAP getProfileProxy failed: ${e.message}")
                false
            }
            if (!ok) Log.w("Phone", "PBAP profile unavailable")
        }

        private fun mockContacts() = listOf(
            Entry("Alice Bernard", "+33 6 01 02 03 04", "Mobile · +33 6 01 02 03 04"),
            Entry("Claire Martin", "+33 6 12 34 56 78", "Mobile · +33 6 12 34 56 78"),
            Entry("Garage MG", "+33 1 23 45 67 89", "Work · +33 1 23 45 67 89"),
            Entry("Paul Durand", "+33 6 55 44 33 22", "Mobile · +33 6 55 44 33 22"),
            Entry("Sophie Leroy", "+33 6 11 22 33 44", "Mobile · +33 6 11 22 33 44"),
            Entry("Thomas Petit", "+33 6 99 88 77 66", "Home · +33 6 99 88 77 66"),
        )
    }

    private lateinit var deviceLabel: TextView
    private lateinit var recentAdapter: EntryAdapter
    private lateinit var contactAdapter: EntryAdapter
    private lateinit var recentEmpty: TextView
    private lateinit var contactEmpty: TextView
    private lateinit var dialed: TextView
    /** What the keypad typed; [dialed] shows it as the country writes it. */
    private var typed = ""
    private fun enter(value: String) { typed = value; dialed.text = app.mg4dash.system.PhoneNumbers.show(this, value) }
    private var contacts: List<Entry> = emptyList()
    private lateinit var recentCard: View
    private lateinit var padCard: View

    internal var simpleView: SimplePhone? = null

    override fun buildBody() {
        if (simple) {
            simpleView = SimplePhone(this).also { it.mount(body) }
            return
        }
        deviceLabel = kit.text("", 18f, R.color.text_sub)
        header.addView(deviceLabel, kit.lp(-2, -2, r = 16))
        header.addView(kit.text(getString(R.string.ph_sync), 19f, R.color.text_value).apply {
            setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
            setBackgroundResource(R.drawable.bg_button); Soft.onPage(this, R.drawable.bg_button)
            setOnClickListener { sync(this@PhoneActivity, manual = true) }
        }, kit.lp(-2, -2, r = 12))
        header.addView(kit.text(getString(R.string.ph_stock), 19f, R.color.text_sub).apply {
            setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
            setBackgroundResource(R.drawable.bg_button); Soft.onPage(this, R.drawable.bg_button)
            setOnClickListener { Apps.open(this@PhoneActivity, if (Apps.available(this@PhoneActivity, Apps.BT_PHONE)) Apps.BT_PHONE else Apps.BT_CALL, "SAIC") }
        })

        // ── Recent ──
        val recent = kit.panel(getString(R.string.ph_recent))
        recentCard = recent
        recentAdapter = EntryAdapter(showType = true)
        recentEmpty = kit.text(getString(R.string.ph_no_phone), 18f, R.color.text_title).apply { maxLines = 3 }
        recent.addView(recentEmpty, kit.lp(-1, -2, t = 14))
        recent.addView(list(recentAdapter), kit.lp(-1, 0, 1f, t = 8))

        // ── Contacts ──
        val book = kit.panel(getString(R.string.ph_contacts))
        val search = EditText(this).apply {
            hint = getString(R.string.sc_search); setSingleLine()
            setTextColor(kit.color(R.color.text_value)); setHintTextColor(kit.color(R.color.text_title))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setBackgroundResource(R.drawable.bg_button)
            setPadding(kit.dp(16), 0, kit.dp(16), 0)
        }
        book.addView(search, kit.lp(-1, kit.dp(52), t = 12))
        contactAdapter = EntryAdapter(showType = false)
        contactEmpty = kit.text("", 18f, R.color.text_title).apply { maxLines = 3 }
        book.addView(contactEmpty, kit.lp(-1, -2, t = 10))
        val contactList = list(contactAdapter).apply { clipToPadding = false }
        book.addView(contactList, kit.lp(-1, 0, 1f, t = 6))
        // The keyboard covers the two cards on the driver's side, edge to edge (#93),
        // and the list's end stays reachable above it
        app.mg4dash.ui.CarKeyboard.attach(search, span = {
            if (app.mg4dash.ui.Dock.rightSide(this)) app.mg4dash.ui.CarKeyboard.spanOf(book, padCard)
            else app.mg4dash.ui.CarKeyboard.spanOf(recentCard, book)
        }) { open ->
            contactList.setPadding(0, 0, 0, if (open) kit.dp(app.mg4dash.ui.CarKeyboard.HEIGHT_DP) else 0)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { filterContacts(e?.toString() ?: "") }
        })

        // ── Clavier ──
        val pad = kit.panel(getString(R.string.ph_keypad))
        padCard = pad
        dialed = kit.text("", 40f, light = true).apply { gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.START }
        val dRow = kit.row()
        dRow.addView(dialed, kit.lp(0, kit.dp(64), 1f))
        dRow.addView(kit.roundButton(R.drawable.ic_backspace, 56) { enter(typed.dropLast(1)) }.apply {
            setOnLongClickListener { enter(""); true }
        })
        pad.addView(dRow, kit.lp(-1, -2, t = 4))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
        keys.chunked(3).forEach { rowKeys ->
            val r = kit.row()
            rowKeys.forEachIndexed { i, k ->
                r.addView(kit.toggleTile(k) { enter(typed + k) }.apply {
                    textSize = 28f
                    if (k == "0") setOnLongClickListener { enter("$typed+"); true }
                }, kit.lp(0, -1, 1f, l = if (i > 0) 10 else 0))
            }
            pad.addView(r, kit.lp(-1, 0, 1f, t = 10))
        }
        pad.addView(kit.text(getString(R.string.ph_call), 22f).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_call)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_phone, 0, 0, 0)
            compoundDrawablePadding = kit.dp(12)
            setPadding(kit.dp(24), 0, kit.dp(24), 0)
            setOnClickListener { call(typed) }
        }, kit.lp(-1, kit.dp(64), t = 12))

        body.addView(recent, kit.lp(0, -1, 1f, r = 6))
        body.addView(book, kit.lp(0, -1, 1f, l = 6, r = 6))
        body.addView(pad, kit.lp(0, -1, 1f, l = 6))
    }

    override fun onResume() {
        super.onResume()
        if (closedForMaintenance) return
        // Back from the 360° view or another screen: SAIC's phone opens its full window again
        if (!BuildConfig.MOCK) app.mg4dash.system.SaicPhone.onHome(this)
        load()
        contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer)
        contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer)
    }

    override fun onPause() {
        super.onPause()
        if (closedForMaintenance) return
        body.removeCallbacks(reload)
        contentResolver.unregisterContentObserver(observer)
    }

    /** The phone book or log changes (sync running): grouped reload. */
    private val reload = Runnable { load() }
    private val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            body.removeCallbacks(reload); body.postDelayed(reload, 1500)
        }
    }

    private var autoSyncDone = false

    /**
     * Asks the phone for its phone book and call log (PBAP), as the SAIC phone
     * app does (BluetoothPbapClient.downloadPhoneBook / downloadCallLog, SAIC methods).
     */
    override fun render(s: VehicleState) {}

    private fun list(adapter: EntryAdapter) = ListView(this).apply {
        this.adapter = adapter
        divider = null; dividerHeight = kit.dp(6)
        selector = android.graphics.drawable.ColorDrawable(0)
        setOnItemClickListener { _, _, pos, _ -> call(adapter.items[pos].number) }
    }

    // ── Data ──

    private var loading: kotlinx.coroutines.Job? = null
    internal fun load() {
        loading?.cancel()
        loading = lifecycleScope.launch {
            val (device, calls, book) = withContext(Dispatchers.IO) {
                val d = connectedPhone()
                val c = readCalls()
                val b = contacts(this@PhoneActivity)
                app.mg4dash.shortcuts.PhoneFavorites.remember(app.mg4dash.system.Prefs(this@PhoneActivity), b, this@PhoneActivity)
                Triple(d, c, b)
            }
            if (simple) {
                simpleView?.bind(device, calls, book)
            } else {
                deviceLabel.text = device ?: getString(R.string.ph_not_connected)
                contacts = book
                recentAdapter.items = calls
                recentEmpty.visibility = if (calls.isEmpty()) View.VISIBLE else View.GONE
                recentEmpty.text = getString(if (device == null) R.string.ph_no_phone else R.string.ph_no_calls)
                contactEmpty.text = getString(if (device == null) R.string.ph_no_phone else R.string.ph_no_contacts)
                filterContacts("")
            }
            // Phone connected but nothing received: start the sync once
            if (device == null) autoSyncDone = false
            else if (book.isEmpty() && calls.isEmpty() && !autoSyncDone) { autoSyncDone = true; sync(this@PhoneActivity, manual = false) }
        }
    }

    private fun filterContacts(q: String) {
        contactAdapter.items = search(contacts, q)
        contactEmpty.visibility = if (contactAdapter.items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun readCalls(): List<Entry> = recentCalls(this)

    // ── Appel ──

    private fun call(number: String) = placeCall(this, number)

    // ── Liste ──

    private inner class EntryAdapter(val showType: Boolean) : BaseAdapter() {
        var items: List<Entry> = emptyList()
            set(v) { field = v; notifyDataSetChanged() }
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val e = items[p]
            val row = kit.row().apply {
                setBackgroundResource(R.drawable.bg_button)
                setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(10))
                minimumHeight = kit.dp(72)
            }
            if (showType) {
                val (icon, color) = when (e.type) {
                    CallLog.Calls.INCOMING_TYPE -> R.drawable.ic_call_in to R.color.accent_cold
                    CallLog.Calls.OUTGOING_TYPE -> R.drawable.ic_call_out to R.color.accent_energy
                    CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> R.drawable.ic_call_missed to R.color.accent_danger
                    else -> R.drawable.ic_phone to R.color.text_sub
                }
                row.addView(ImageView(this@PhoneActivity).apply { setImageResource(icon); setColorFilter(kit.color(color)) },
                    LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)))
            }
            val col = kit.column()
            col.addView(kit.text(e.name, 20f).apply {
                if (showType && (e.type == CallLog.Calls.MISSED_TYPE || e.type == CallLog.Calls.REJECTED_TYPE)) setTextColor(kit.color(R.color.accent_danger))
            })
            col.addView(kit.text(e.detail, 16f, R.color.text_sub), kit.lp(-1, -2, t = 4))
            row.addView(col, kit.lp(0, -2, 1f, l = if (showType) 16 else 0))
            row.addView(ImageView(this@PhoneActivity).apply { setImageResource(R.drawable.ic_phone); setColorFilter(kit.color(R.color.accent_energy)) },
                LinearLayout.LayoutParams(kit.dp(26), kit.dp(26)))
            return row
        }
    }
}
