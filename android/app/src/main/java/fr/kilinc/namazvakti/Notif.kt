package fr.kilinc.namazvakti

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.RemoteViews

/** Notification qui reste affichée, avec le compte à rebours. Balayée (possible depuis Android 14), elle revient à l'horaire suivant. */
object Notif {
    const val DISMISSED = "fr.kilinc.namazvakti.DISMISSED"
    const val TARGET = "target"
    private const val CHANNEL = "countdown"
    private const val ID = 1

    fun allowed(context: Context) = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun show(context: Context, store: Store, state: Now?) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!store.notification || state == null || !allowed(context)) return manager.cancel(ID)
        if (store.dismissed == state.next.at) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_countdown), NotificationManager.IMPORTANCE_LOW)
            .apply { setShowBadge(false) })
        manager.notify(ID, build(context, state))
    }

    fun build(context: Context, state: Now): Notification {
        val names = state.city.names
        val title = context.getString(R.string.prayer_at, names[state.next.prayer], state.next.time)
        val text = state.after?.let { context.getString(R.string.city_then, state.city.name, names[it.prayer], it.time) } ?: state.city.name
        val views = RemoteViews(context.packageName, R.layout.notification)
        views.setTextViewText(R.id.title, title)
        views.setTextViewText(R.id.text, text)
        Widgets.countdown(views, state)
        color(context, state.level)?.let { views.setTextColor(R.id.countdown, it) }
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_moon)
            .setColor(0xFF11665A.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setCustomContentView(views)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE))
            .setDeleteIntent(PendingIntent.getBroadcast(context, 2, Intent(context, RefreshReceiver::class.java).setAction(DISMISSED)
                .putExtra(TARGET, state.next.at), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
    }

    /** Orange et rouge, plus foncés si le volet est clair. Sinon la couleur normale du volet. */
    private fun color(context: Context, level: Level): Int? {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return when (level) {
            Level.NORMAL -> null
            Level.SOON -> if (night) Sky.COLORS[level] else 0xFFA85F00.toInt()
            Level.URGENT -> if (night) Sky.COLORS[level] else 0xFFC62828.toInt()
        }
    }
}
