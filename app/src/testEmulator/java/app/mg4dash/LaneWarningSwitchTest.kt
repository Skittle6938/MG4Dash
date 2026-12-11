package app.mg4dash

import app.mg4dash.car.DriveSettings.Assist.LANE_SOUND
import app.mg4dash.car.DriveSettings.Assist.LANE_VIBRATION
import app.mg4dash.car.DriveSettings.Route
import app.mg4dash.car.LaneWarningSwitch
import org.junit.Assert.*
import org.junit.Test

class LaneWarningSwitchTest {
    class A9 {
        var sound = 0
        var vibration = 1
        val writes = mutableListOf<Int>()
        fun getLasWarningSound() = sound
        fun setLasWarningSound(value: Int) { writes += value; sound = value }
        fun getLasWarningVibration() = vibration
        fun setLasWarningVibration(value: Int) { writes += value; vibration = value }
    }

    class Legacy {
        var sound = 1
        var vibration = 2
        fun getLaneKeepingWarningSound() = sound
        fun setLaneKeepingWarningSound(value: Int) { sound = value }
        fun getLaneKeepingVibration() = vibration
        fun setLaneKeepingVibration(value: Int) { vibration = value }
    }

    class Snapshot {
        fun getLaneKeepingWarningSound() = 2
        fun getLaneKeepingVibration() = 1
    }
    class SoundOnly {
        fun getVehicleSettingStatus() = Snapshot()
        var written = -1
        fun setLaneKeepingWarningSound(value: Int) { written = value }
    }

    @Test fun a9ReadsAndSetsEachSwitchIndependently() {
        val car = A9()
        fun sound() = LaneWarningSwitch.read(car, LANE_SOUND, Route.A9)
        fun vibration() = LaneWarningSwitch.read(car, LANE_VIBRATION, Route.A9)
        assertEquals(0, sound()!!.value)
        assertEquals(1, vibration()!!.value)
        assertTrue(car.writes.isEmpty())
        assertTrue(sound()!!.set(1))
        assertTrue(sound()!!.set(1))
        assertFalse(vibration()!!.set(2))
        assertEquals(1, car.vibration)
        assertTrue(vibration()!!.set(0))
        assertEquals(listOf(1, 0), car.writes)
        assertEquals(1, car.sound)
        for (invalid in listOf(-1, 2)) {
            car.sound = invalid
            assertNull(sound())
            assertEquals(0, vibration()!!.value)
        }
        car.sound = 0
        assertEquals(0, sound()!!.value)
    }

    /** #209: the SWI69 answers 100 until the car is told: a switch whose value is unknown, which writes. */
    @Test fun a9UnknownIsNotUnreadable() {
        val car = A9()
        car.sound = LaneWarningSwitch.UNKNOWN
        val unknown = LaneWarningSwitch.read(car, LANE_SOUND, Route.A9)!!
        assertTrue(unknown.unknown)
        assertNull(unknown.value)
        assertTrue(unknown.set(1))
        assertEquals(listOf(1), car.writes)
        car.vibration = -1
        assertNull(LaneWarningSwitch.read(car, LANE_VIBRATION, Route.A9))
        // Only the SWI69 means "unknown" by 100
        val legacy = Legacy().apply { sound = LaneWarningSwitch.UNKNOWN }
        assertNull(LaneWarningSwitch.read(legacy, LANE_SOUND, Route.VSM_68))
    }

    @Test fun sdkNormalizesOneAndTwoAndRejectsReservedReadings() {
        for (route in listOf(Route.VSM_68, Route.VPM_133)) {
            val car = Legacy()
            fun sound() = LaneWarningSwitch.read(car, LANE_SOUND, route)
            fun vibration() = LaneWarningSwitch.read(car, LANE_VIBRATION, route)
            assertEquals(0, sound()!!.value)
            assertEquals(1, vibration()!!.value)
            assertTrue(sound()!!.set(1))
            assertEquals(2, car.sound)
            assertTrue(vibration()!!.set(0))
            assertEquals(1, car.vibration)
            for (invalid in listOf(-1, 0, 3)) {
                car.vibration = invalid
                assertNull(vibration())
                assertEquals(1, sound()!!.value)
            }
        }
    }

    @Test fun snapshotNeedsAMatchingWriterForEachIndividualOption() {
        val car = SoundOnly()
        assertNull(LaneWarningSwitch.read(null, LANE_SOUND, Route.VSM_68))
        assertNull(LaneWarningSwitch.read(car, LANE_VIBRATION, Route.VSM_68))
        assertNull(LaneWarningSwitch.read(car, LANE_SOUND, Route.A9))
        val sound = LaneWarningSwitch.read(car, LANE_SOUND, Route.VSM_68)!!
        assertEquals(1, sound.value)
        assertEquals(-1, car.written)
        assertTrue(sound.set(0))
        assertEquals(1, car.written)
    }
}
