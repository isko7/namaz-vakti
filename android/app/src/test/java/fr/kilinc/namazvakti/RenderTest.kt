package fr.kilinc.namazvakti

import android.app.Application
import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Règles du compte à rebours, et rendu réel des widgets : images dans app/build/rendu. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "fr-xxhdpi", application = Application::class)
class RenderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val paris = ZoneId.of("Europe/Paris")
    private val hours = mapOf("fajr" to "06:59", "sunrise" to "08:41", "dhuhr" to "13:00", "asr" to "14:55", "maghrib" to "17:15", "isha" to "18:47")
    private val names = mapOf(
        "fr" to listOf("İmsak", "Güneş", "Öğle", "İkindi", "Akşam", "Yatsı"), "es" to listOf("Fajr", "Amanecer", "Dhuhr", "Asr", "Maghrib", "Isha"),
        "de" to listOf("Fadschr", "Schuruk", "Dhuhr", "Asr", "Maghrib", "Ischa"), "ar" to listOf("الفجر", "الشروق", "الظهر", "العصر", "المغرب", "العشاء"))

    private fun city(lang: String = "fr") = CityTimes(1, "Châteaudun", lang, PRAYERS.zip(names.getValue(lang)).toMap(), (28..31).map { d ->
        val day = LocalDate.of(2026, 12, d)
        Day(day, hours, hours.mapValues { LocalDateTime.parse("${day}T${it.value}").atZone(paris).toEpochSecond() }, "${d - 9} Recep")
    })
    private fun time(hms: String, day: Int = 29) = LocalDateTime.parse("2026-12-${day}T$hms").atZone(paris).toEpochSecond()

    private fun ms(hms: String, day: Int = 29) = time(hms, day) * 1000

    @Test fun rules() {
        val c = city()
        val n = c.at(ms("11:51:05"))!!
        assertEquals("dhuhr", n.next.prayer); assertEquals(4135, n.left); assertEquals(Level.NORMAL, n.level); assertEquals(time("12:00:01"), n.nextChange)
        assertEquals(time("12:15:00"), c.at(ms("12:00:01"))!!.nextChange)
        assertEquals(.7338f, n.progress, .001f)
        assertEquals(Level.SOON, c.at(ms("12:15:00"))!!.level); assertEquals(time("12:50:00"), c.at(ms("12:15:00"))!!.nextChange)
        assertEquals(Level.URGENT, c.at(ms("12:50:00"))!!.level); assertEquals(time("13:00:00"), c.at(ms("12:50:00"))!!.nextChange)
        assertEquals("asr", c.at(ms("13:00:00"))!!.next.prayer)
        assertEquals("sunrise", c.at(ms("07:30:00"))!!.next.prayer)
        val evening = c.at(ms("20:00:00"))!!
        assertEquals("fajr", evening.next.prayer); assertEquals(30, evening.next.day.date.dayOfMonth)
        assertNull(c.at(ms("19:00:00", 31)))
        assertTrue(c.at(ms("13:00:00"))!!.sun > .99); assertTrue(c.at(ms("01:00:00"))!!.sun < -.9); assertTrue(evening.sun < -.4)
        assertEquals(0.0, c.at(ms("17:15:00"))!!.sun, .001)
    }

    @Test fun format() {
        for ((hms, shown) in listOf("20:59:00" to "10:00:00", "20:59:01" to "09:59:59", "11:51:05" to "01:08:55", "12:00:00" to "01:00:00", "12:00:01" to "00:59:59", "12:52:48" to "00:07:12", "12:59:50" to "00:00:10")) {
            val text = Widgets.views(context, city().at(ms(hms))!!, true, 340f, 158f).apply(context, FrameLayout(context))
                .findViewById<android.widget.TextView>(R.id.countdown).text.toString()
            assertEquals(shown, text)
        }
    }

    private fun save(name: String, views: RemoteViews, w: Int, h: Int): Bitmap {
        val parent = FrameLayout(context)
        val view = views.apply(context, parent)
        val d = context.resources.displayMetrics.density
        view.measure(View.MeasureSpec.makeMeasureSpec((w * d).toInt(), View.MeasureSpec.EXACTLY),
            if (h == 0) View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED) else View.MeasureSpec.makeMeasureSpec((h * d).toInt(), View.MeasureSpec.EXACTLY))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/rendu").mkdirs()
        File("build/rendu/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun at(hms: String, lang: String) = city(lang).at(ms(hms))!!

    private fun day(lang: String) {
        for ((name, hms) in listOf("matin" to "07:20:00", "jour" to "11:51:05", "soir" to "16:36:40", "rouge" to "18:39:48", "nuit" to "22:10:00")) {
            val state = at(hms, lang)
            save("$lang-petit-$name", Widgets.views(context, state, false, 155f, 155f), 155, 155)
            save("$lang-moyen-$name", Widgets.views(context, state, true, 330f, 155f), 330, 155)
            save("$lang-notif-$name", Notif.build(context, state).contentView(), 330, 0)
        }
        save("$lang-moyen-serre", Widgets.views(context, at("22:10:00", lang), true, 270f, 132f), 270, 132)
        save("$lang-petit-serre", Widgets.views(context, at("22:10:00", lang), false, 110f, 110f), 110, 110)
        save("$lang-moyen-haut", Widgets.views(context, at("22:10:00", lang), true, 380f, 220f), 380, 220)
        save("$lang-vide", RemoteViews(context.packageName, R.layout.widget_empty), 155, 155)
    }

    private fun Notification.contentView(): RemoteViews = extras.let { @Suppress("DEPRECATION") contentView }

    @Test fun french() = day("fr")
    @Test @Config(qualifiers = "es-xxhdpi") fun spanish() = day("es")
    @Test @Config(qualifiers = "ar-ldrtl-xxhdpi") fun arabic() = day("ar")
}
