package app.mg4dash

import app.mg4dash.system.AppLanguage
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** MG4Dash's own language (29/11): the car's by default, one of the eight when chosen, whatever the car's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
class AppLanguageTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = Prefs(app).apply { appLanguage = "" }

    @After fun back() { prefs.appLanguage = "" }

    @Test fun followsTheCarByDefault() {
        assertSame(app, AppLanguage.wrap(app))
        assertEquals("Langue", AppLanguage.wrap(app).getString(R.string.st_language))
    }

    @Test fun chosenLanguageWins() {
        prefs.appLanguage = "de"
        assertEquals("Sprache", AppLanguage.wrap(app).getString(R.string.st_language))
        assertEquals("Deutsch", AppLanguage.shownName(app))
        prefs.appLanguage = "cs"
        assertEquals("Jazyk", AppLanguage.wrap(app).getString(R.string.st_language))
    }

    @Test fun unknownCodeIsTheCars() {
        prefs.appLanguage = "xx"
        assertEquals("", AppLanguage.chosen(app))
        assertSame(app, AppLanguage.wrap(app))
    }

    @Test fun eightLanguages() {
        assertEquals(8, AppLanguage.CODES.size)
        assertEquals(AppLanguage.CODES.size, AppLanguage.NAMES.size)
        assertTrue("fr" in AppLanguage.CODES)
    }
}
