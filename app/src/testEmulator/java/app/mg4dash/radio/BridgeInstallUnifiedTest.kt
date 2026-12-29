package app.mg4dash.radio

import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.radio.bridge.BridgeTable
import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeInstallUnifiedTest {

    @Test fun detectsA9WhenFactoryCodeIs2AndSameKey() {
        val car = BridgeInstall.carOf(
            hasA9Factory = true,
            a9FactoryCode = 2L,
            a9SameKey = true,
            hasPScreen = false,
            pFunctions = 0,
            pDiff = null,
            pSharedUid = null,
        )
        assertEquals(BridgeInstall.CAR_A9, car)
    }

    @Test fun rejectsA9WithDifferentKeyOrNewerVersion() {
        assertEquals(
            BridgeInstall.CAR_UNKNOWN,
            BridgeInstall.carOf(true, 2L, false, false, 0, null, null)
        )
        assertEquals(
            BridgeInstall.CAR_UNKNOWN,
            BridgeInstall.carOf(true, 3L, true, false, 0, null, null)
        )
    }

    @Test fun detectsSwi68AndSwi133() {
        assertEquals(
            BridgeInstall.CAR_SWI68,
            BridgeInstall.carOf(false, 0L, false, true, BridgeTable.SWI68_FUNCTIONS, null, null)
        )
        assertEquals(
            BridgeInstall.CAR_SWI133,
            BridgeInstall.carOf(false, 0L, false, true, BridgeTable.SWI133_FUNCTIONS, null, "android.uid.system")
        )
        // SWI133 R22: _P screen present but mismatched IRadioAppService table -> CAR_UNKNOWN (distinct from CAR_NONE)
        assertEquals(
            BridgeInstall.CAR_UNKNOWN,
            BridgeInstall.carOf(false, 0L, false, true, 25, "mismatch at 12", "android.uid.system")
        )
        assertEquals(
            BridgeInstall.CAR_NONE,
            BridgeInstall.carOf(false, 0L, false, false, 0, null, null)
        )
    }

    @Test fun decideHandlesInstallUpdateRemoveAndFailures() {
        // A9 fresh install
        assertEquals(BridgeInstall.DO_INSTALL, BridgeInstall.decide(BridgeInstall.CAR_A9, true, false, -1, -1, 1, 0))
        // A9 already up to date
        assertEquals(BridgeInstall.DO_NOTHING, BridgeInstall.decide(BridgeInstall.CAR_A9, true, false, 1, -1, 1, 0))
        // A9 disabled -> remove
        assertEquals(BridgeInstall.DO_REMOVE, BridgeInstall.decide(BridgeInstall.CAR_A9, false, false, 1, -1, 1, 0))
        // SWI68 neutral -> remove
        assertEquals(BridgeInstall.DO_REMOVE, BridgeInstall.decide(BridgeInstall.CAR_SWI68, true, true, 3, 3, 3, 0))
        // Max failures stops retries
        assertEquals(BridgeInstall.DO_NOTHING, BridgeInstall.decide(BridgeInstall.CAR_SWI133, true, false, -1, -1, 3, 3))
        // Unreadable table does nothing
        assertEquals(BridgeInstall.DO_NOTHING, BridgeInstall.decide(BridgeInstall.CAR_UNREADABLE, true, false, 3, 3, 3, 0))
    }

    @Test fun parsesVersionNumbers() {
        assertEquals(1, BridgeInstall.number("mg4dash-radio-bridge-1", BridgeInstall.A9_PREFIX))
        assertEquals(2, BridgeInstall.number("mg4dash-radio-bridge-2", BridgeInstall.A9_PREFIX))
        assertEquals(3, BridgeInstall.number("mg4dash-radio-bridge-3", BridgeInstall.A9_PREFIX))
        assertEquals(4, BridgeInstall.number("mg4dash-radio-bridge-4", BridgeInstall.A9_PREFIX))
        assertEquals(4, BridgeInstall.BUNDLED_A9_VERSION)
        assertEquals(3, BridgeInstall.number("radiodash-bridge-3", BridgeInstall.P_BRIDGE_PREFIX))
        assertEquals(-1, BridgeInstall.number("A9_Radio_V1.0.0.115", BridgeInstall.A9_PREFIX))
    }

    @Test fun cleanCharsCutsAtEmbeddedNul() {
        val raw = charArrayOf('F', 'I', 'P', '\u0000', 'X', 'Y', 'Z')
        assertEquals("FIP", app.mg4dash.radio.tuner.CarRadioTunerBackend.cleanChars(raw))
    }
}
