package app.mg4dash.pages

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.text.format.DateUtils
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Log
import app.mg4dash.ui.Dock
import app.mg4dash.ui.PageActivity

/**
 * Phone page: thin Activity wrapper around [PhonePage].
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
        @android.annotation.SuppressLint("MissingPermission")
        fun connectedPhone(): String? {
            if (BuildConfig.MOCK) return "Pixel 8"
            return connectedDevice()?.name
        }

        /** Call through the Bluetooth hands-free account (HFP), like the SAIC app. */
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

    private val controller by lazy { PhonePage(this) }

    internal var simpleView: SimplePhone?
        get() = controller.simpleView
        set(value) { controller.simpleView = value }

    override fun buildBody() = controller.buildBody()

    override fun render(s: VehicleState) = controller.render(s)

    override fun onResume() {
        super.onResume()
        controller.onResume()
    }

    override fun onPause() {
        super.onPause()
        controller.onPause()
    }

    override fun onDestroy() {
        controller.onDestroy()
        super.onDestroy()
    }

    internal fun load() = controller.load()
}
