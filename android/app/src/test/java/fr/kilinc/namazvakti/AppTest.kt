package fr.kilinc.namazvakti

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Parcours de l'appli : première ouverture, réglages, widgets, notification, alarmes. Aux deux bouts des versions d'Android. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28, 31, 36], qualifiers = "fr-w400dp-h850dp-xhdpi", application = Application::class)
class AppTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val store get() = Store(context)
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    /** Réponse du site : le prochain horaire (Öğle) est dans `minutes`, les autres suivent toutes les deux heures. */
    private fun answer(minutes: Int, id: Int = 1): String {
        val first = System.currentTimeMillis() / 1000 + minutes * 60 - 4 * 3600
        val day = { d: Int -> """{"date":"2026-12-${28 + d}","hijri":"20 Recep 1448","hijri_short":"20 Recep","events":[],
            "times":{${PRAYERS.withIndex().joinToString { (i, p) -> "\"$p\":\"1$i:00\"" }}},
            "at":{${PRAYERS.withIndex().joinToString { (i, p) -> "\"$p\":${first + d * 86400 + i * 7200}" }}}}""" }
        return """{"city":{"id":$id,"name":"Châteaudun"},"lang":"fr","tz":"Europe/Paris",
            "names":{"fajr":"İmsak","sunrise":"Güneş","dhuhr":"Öğle","asr":"İkindi","maghrib":"Akşam","isha":"Yatsı"},"days":[${day(0)},${day(1)}]}"""
    }

    private fun ready(minutes: Int) {
        store.saveCities("""{"cities":[{"id":1,"name":"Châteaudun"},{"id":2,"name":"Vendôme"}]}""")
        store.city = 1
        store.saveTimes(1, answer(minutes))
    }

    private fun shot(activity: android.app.Activity, name: String) {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/rendu").mkdirs()
        File("build/rendu/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun firstOpening() {
        val start = Robolectric.buildActivity(StartActivity::class.java).create().get()
        assertEquals(SettingsActivity::class.java.name, shadowOf(start).nextStartedActivity.component!!.className)
        assertTrue(start.isFinishing)
        store.saveCities("""{"cities":[{"id":1,"name":"Châteaudun"},{"id":2,"name":"Vendôme"}]}""")
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        shot(settings, "reglages-debut")
        assertTrue(alarms.isEmpty())
    }

    @Test fun settings() {
        ready(68)
        store.available = 99
        shot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "reglages")
        val start = Robolectric.buildActivity(StartActivity::class.java).create().get()
        assertEquals(SiteActivity::class.java.name, shadowOf(start).nextStartedActivity.component!!.className)
    }

    @Test fun notificationAndAlarms() {
        ready(68)
        Refresh.all(context)
        assertEquals(0, notifications.size()); assertTrue(alarms.isEmpty())
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(1))
        store.notification = true
        Refresh.all(context)
        assertEquals("Öğle à 12:00", shadowOf(notifications.getNotification(1)).contentTitle)
        val next = store.times(1)!!.at(System.currentTimeMillis())!!.next.at
        assertEquals(listOf((next - 3599) * 1000), alarms.filter { it.type == AlarmManager.RTC_WAKEUP }.map { it.triggerAtMs })
        assertEquals(1, alarms.count { it.type == AlarmManager.RTC })
        // Balayée : absente jusqu'à l'horaire suivant.
        RefreshReceiver().onReceive(context, Intent(Notif.DISMISSED).putExtra(Notif.TARGET, next))
        context.getSystemService(NotificationManager::class.java).cancelAll()
        Refresh.all(context); assertEquals(0, notifications.size())
        store.saveTimes(1, answer(5)); Refresh.all(context); assertEquals(1, notifications.size())
        store.notification = false; Refresh.all(context); assertEquals(0, notifications.size()); assertTrue(alarms.isEmpty())
    }

    @Test fun widgets() {
        ready(30)
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val medium = manager.createWidget(MediumWidget::class.java, R.layout.widget_empty)
        val small = manager.createWidget(SmallWidget::class.java, R.layout.widget_empty)
        store.setWidgetCity(small, 2)                               // autre ville, pas encore reçue
        Refresh.all(context)
        assertEquals("Châteaudun", manager.getViewFor(medium).findViewById<android.widget.TextView>(R.id.city).text)
        assertNull(manager.getViewFor(small).findViewById(R.id.city))
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(2))
        store.saveTimes(2, answer(30, 2)); Refresh.all(context)
        assertEquals(0xFFFFB547.toInt(), manager.getViewFor(small).findViewById<android.widget.TextView>(R.id.countdown).currentTextColor)
        SmallWidget().onDeleted(context, intArrayOf(small))
        assertEquals(1, store.widgetCity(small))
    }

    @Test fun widgetCity() {
        ready(68)
        val c = Robolectric.buildActivity(WidgetCityActivity::class.java, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7)).setup().get()
        val dialog = shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
        dialog.clickOnItem(1)
        assertEquals(2, store.widgetCity(7)); assertTrue(c.isFinishing); assertEquals(android.app.Activity.RESULT_OK, shadowOf(c).resultCode)
    }

    @Test fun badAnswer() {
        store.city = 1; store.saveTimes(1, "<html>"); store.notification = true
        Refresh.all(context)
        assertEquals(0, notifications.size())
    }
}
