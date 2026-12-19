package app.mg4dash

import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeSession
import app.mg4dash.energy.PlugActions
import app.mg4dash.pages.ChargeActivity
import app.mg4dash.pages.EnergyActivity
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

/** #240: the live charge page only once there is a charge to show, the Energy page until then. */
class PlugPagesTest {
    private val session = ChargeSession(id = 1, kind = ChargeKind.AC, start = 1, end = 1)
    private val energy = EnergyActivity::class.java; private val charge = ChargeActivity::class.java

    /** What opens, the recording starting meanwhile or not, the driver still on the Energy page or not. */
    private fun opened(history: Boolean = true, already: Boolean = false, starts: Boolean = true, onEnergy: Boolean = true): List<Class<*>> = runBlocking {
        val live = MutableStateFlow(if (already) session else null); val seen = ArrayList<Class<*>>()
        val job = async { PlugActions.openPages(history, live, { onEnergy }, waitMs = 200) { seen += it } }
        yield()
        if (!already) assertEquals("nothing recorded yet", listOf<Class<*>>(energy), seen.toList())
        if (starts) live.value = session
        job.await(); seen
    }

    @Test fun theLivePageOnceRecorded() { assertEquals(listOf(energy, charge), opened()) }
    @Test fun atOnceWhenAlreadyRecorded() { assertEquals(listOf(charge), opened(already = true)) }
    @Test fun theDriverWentElsewhere() { assertEquals(listOf(energy), opened(onEnergy = false)) }
    @Test fun noChargeComes() { assertEquals(listOf(energy), opened(starts = false)) }
    @Test fun noHistoryKept() { assertEquals(listOf(energy), opened(history = false)) }
}
