package fr.kilinc.namazvakti

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Redessine les widgets et la notification, puis programme le prochain passage. Entre deux passages, le compte à rebours avance tout
 * seul (Chronometer) : le téléphone n'est réveillé qu'à -10 h, -1 h, -45 min, -10 min et à l'heure. Le contour, lui, avance toutes les 5 minutes
 * quand le téléphone est déjà réveillé.
 */
object Refresh {
    private const val STEP = 5 * 60_000L

    /** Villes affichées : celle de l'appli et celles des widgets. */
    fun cities(context: Context, store: Store = Store(context)) =
        (Widgets.ids(context).map { store.widgetCity(it) } + store.city).filter { it != 0 }.distinct()

    @Synchronized
    fun all(context: Context) {
        val store = Store(context)
        val now = System.currentTimeMillis()
        val states = cities(context, store).associateWith { store.times(it)?.at(now) }
        Widgets.draw(context, store, states)
        Notif.show(context, store, states[store.city])
        FetchJob.schedule(context)
        if (states.any { (city, state) -> state == null || now - store.fetchedAt(city) > 48 * 3600_000L }) FetchJob.now(context)

        val shown = states.values.filterNotNull()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val change = pending(context, 0)
        val step = pending(context, 1)
        if (shown.isEmpty() || (!store.notification && Widgets.ids(context).isEmpty())) {
            alarms.cancel(change)
            alarms.cancel(step)
            return
        }
        val at = shown.minOf { it.nextChange } * 1000
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, change)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, change)
        alarms.set(AlarmManager.RTC, now + STEP, step)
    }

    private fun pending(context: Context, code: Int) = PendingIntent.getBroadcast(context, code,
        Intent(context, RefreshReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/** Alarmes de Refresh, démarrage du téléphone, changement d'heure ou de langue, mise à jour de l'appli, notification balayée. */
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Notif.DISMISSED -> Store(context).dismissed = intent.getLongExtra(Notif.TARGET, 0)
            Intent.ACTION_LOCALE_CHANGED -> { FetchJob.now(context); Refresh.all(context) }
            else -> Refresh.all(context)
        }
    }
}
