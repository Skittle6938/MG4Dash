package app.mg4dash.props

import app.mg4dash.car.StateCell
import app.mg4dash.car.VehicleState
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** B4: a reading of the car started before a driver's write never erases that write when it ends. */
class MergeProps {
    private val fields: List<Field> = VehicleState::class.java.declaredFields
        .filter { !Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }

    /** A value of [f]'s type, picked by [k]. */
    private fun value(f: Field, k: Int): Any? = when (f.type) {
        java.lang.Boolean.TYPE -> k % 2 == 0
        java.lang.Boolean::class.java -> listOf(null, true, false)[Math.floorMod(k, 3)]
        java.lang.Integer::class.java -> if (k % 5 == 0) null else Math.floorMod(k, 50)
        java.lang.Float::class.java -> if (k % 5 == 0) null else Math.floorMod(k, 50) / 2f
        java.util.Map::class.java -> if (k % 3 == 0) emptyMap<Any, Int>() else mapOf(app.mg4dash.car.DriveSettings.Assist.entries[Math.floorMod(k, app.mg4dash.car.DriveSettings.Assist.entries.size)] to k % 4)
        java.util.Set::class.java -> if (k % 3 == 0) emptySet<Any>() else setOf(app.mg4dash.car.DriveSettings.Assist.entries[Math.floorMod(k, app.mg4dash.car.DriveSettings.Assist.entries.size)])
        else -> error("${f.name}: ${f.type}")
    }

    /** [s] with the writes [w] (field, value pick) applied. */
    private fun with(s: VehicleState, w: List<Pair<Int, Int>>): VehicleState {
        val r = s.copy()
        for ((i, k) in w) fields[Math.floorMod(i, fields.size)].let { it.set(r, value(it, k)) }
        return r
    }

    private val writes = Arb.list(Arb.bind(Arb.int(0, 1000), Arb.int(0, 1000)) { i, k -> i to k }, 0..12)

    /** Every field of the state is one the cell stamps and merges (a field added later without them fails here). */
    @Test fun everyFieldIsMerged() = runBlocking<Unit> {
        assertEquals(StateCell.FIELDS, fields.size)
        checkAll(Props.config(), writes, writes) { start, car ->
            val a = with(VehicleState(), start)
            val b = with(a, car)
            val diff = mutableSetOf<Int>().also { d -> StateCell.changed(a, b) { d += it } }
            assertEquals(fields.indices.filter { fields[it].get(a) != fields[it].get(b) }.map { fields[it].name }.toSet(), diff.map { fields[it].name }.toSet())
            val kept = diff.filter { it % 2 == 0 }.toSet()
            val m = StateCell.merge(a, b) { it in kept }
            for (i in fields.indices) assertEquals(fields[i].name, fields[i].get(if (i in kept) a else b), fields[i].get(m))
        }
    }

    /** Any write and reading in any order, through the real cell: a field written since a reading began keeps its value. */
    @Test fun aWriteMadeDuringAReadingIsKept() = runBlocking<Unit> {
        // Each step: 0 a write, 1 a reading starts, 2 the oldest reading ends with the car's values
        checkAll(Props.config(), Arb.list(Arb.bind(Arb.int(0, 2), Arb.int(0, 1000), Arb.int(0, 1000)) { k, f, v -> Triple(k, f, v) }, 1..40)) { steps ->
            val cell = StateCell(VehicleState())
            val open = ArrayDeque<Pair<Int, StateCell.Reading>>()
            val lastWrite = HashMap<Int, Int>()   // field → step of its last write
            steps.forEachIndexed { t, (k, f, v) ->
                val field = Math.floorMod(f, fields.size)
                when (k) {
                    0 -> { val before = cell.value; val after = cell.write { with(it, listOf(field to v)) }; if (before != after) lastWrite[field] = t }
                    1 -> open.addLast(t to cell.begin())
                    else -> open.removeFirstOrNull()?.let { (started, r) ->
                        val shown = cell.value
                        val read = with(r.before, listOf(field to v, (field + 7) to v))
                        val out = cell.commit(r, read)
                        for (i in fields.indices) {
                            val written = (lastWrite[i] ?: -1) > started
                            val expected = if (written) fields[i].get(shown) else fields[i].get(read)
                            assertEquals("${fields[i].name} after $steps", expected, fields[i].get(out))
                        }
                        StateCell.changed(shown, out) { lastWrite[it] = t }
                    }
                }
            }
        }
    }

    /** The case value comparison missed: a seat heat tapped round back to the value read before (2 → 0 → 1 → 2). */
    @Test fun aTapBackToTheSameValueIsKept() {
        val cell = StateCell(VehicleState(seatHeatL = 2))
        val r = cell.begin()
        for (v in listOf(0, 1, 2)) cell.write { it.copy(seatHeatL = v) }
        assertEquals(2, cell.commit(r, r.before.copy(seatHeatL = 1)).seatHeatL)
    }
}
