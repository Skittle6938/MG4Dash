package app.mg4dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.widget.FrameLayout
import app.mg4dash.cards.CarCard
import app.mg4dash.cards.CardPrefs
import app.mg4dash.ui.HomeSlots
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** #224: the Car card's live power row with the instant consumption, its longest values, in a small place. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CarCardInstantShot {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    @After fun reset() { CarCard.debugLiveKw = 0f; CarCard.debugSpeed = null }

    @Test fun shots() {
        ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().clear().putBoolean("instant_cons", true).commit()
        CardPrefs(ctx, HomeSlots.Card.CAR).setBool(CarCard.LIVE_POWER, true)
        for ((kw, kmh) in listOf(12f to 80f, -20f to 20f, 25f to 10f)) {
            CarCard.debugLiveKw = kw; CarCard.debugSpeed = kmh
            val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
            val card = CarCard(act)
            // The "small" place's size, the narrowest the card takes
            act.setContentView(FrameLayout(act).apply { addView(card, FrameLayout.LayoutParams(594, 260)) })
            card.shown(true)
            repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); Thread.sleep(10) }
            val bmp = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
            Canvas(bmp).apply { drawColor(0xFF101418.toInt()); card.draw(this) }
            File(File("build/screenshots").apply { mkdirs() }, "instant_cons_car_card_${Math.round(kw / kmh * 100)}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
