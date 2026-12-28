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

/** MG4Dash follows the car's language by default and supports an explicit override. */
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

    @Test fun portugueseUsesPortugalFormatsAndTranslatedResources() {
        prefs.appLanguage = "pt"
        val localized = AppLanguage.wrap(app)
        assertEquals("pt-PT", localized.resources.configuration.locales[0].toLanguageTag())
        assertEquals("Idioma", localized.getString(R.string.st_language))
        assertEquals("Carro 3D", localized.getString(R.string.wc_car_3d))
        assertEquals("Português (Portugal)", AppLanguage.shownName(app))
    }

    @Test fun tenLanguages() {
        assertEquals(10, AppLanguage.CODES.size)
        assertEquals(AppLanguage.CODES.size, AppLanguage.NAMES.size)
        assertTrue("fr" in AppLanguage.CODES)
    }
}
