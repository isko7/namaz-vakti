package fr.kilinc.namazvakti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.format.DateTimeFormatter
import java.util.Locale

abstract class NamazWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Refresh.all(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = Refresh.all(context)
    override fun onDeleted(context: Context, ids: IntArray) {
        Store(context).removeWidgets(ids)
        Refresh.all(context)
    }
}

class SmallWidget : NamazWidget()
class MediumWidget : NamazWidget()

object Widgets {
    private val CELLS = listOf(R.id.cell1, R.id.cell2, R.id.cell3, R.id.cell4, R.id.cell5, R.id.cell6)
    private val CELL_NAMES = listOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4, R.id.name5, R.id.name6)
    private val CELL_TIMES = listOf(R.id.time1, R.id.time2, R.id.time3, R.id.time4, R.id.time5, R.id.time6)

    fun ids(context: Context) = ids(context, SmallWidget::class.java) + ids(context, MediumWidget::class.java)
    private fun ids(context: Context, type: Class<*>) =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, type)).toList()

    fun draw(context: Context, store: Store, states: Map<Int, Now?>) {
        val manager = AppWidgetManager.getInstance(context)
        for ((type, medium) in listOf(SmallWidget::class.java to false, MediumWidget::class.java to true)) for (id in ids(context, type)) {
            val state = states[store.widgetCity(id)]
            val views = if (state == null) empty(context) else {
                val options = manager.getAppWidgetOptions(id)   // en portrait : la plus petite largeur et la plus grande hauteur
                val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: if (medium) 320 else 155
                val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 155
                views(context, state, medium, w.toFloat(), h.toFloat())
            }
            views.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0,
                Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(id, views)
        }
    }

    /** Horaires pas encore reçus, ou dépassés après une semaine sans réseau. */
    private fun empty(context: Context) = RemoteViews(context.packageName, R.layout.widget_empty)

    /** w et h : taille du widget en dp. */
    fun views(context: Context, state: Now, medium: Boolean, w: Float, h: Float): RemoteViews {
        val views = RemoteViews(context.packageName, if (medium) R.layout.widget_medium else R.layout.widget_small)
        val density = context.resources.displayMetrics.density
        val sharp = density.coerceAtMost(2.5f)   // au-delà, l'image pèse sans que cela se voie
        val city = state.city
        views.setTextViewText(R.id.city, city.name)
        views.setTextViewText(R.id.prayer, city.names[state.next.prayer])
        views.setTextViewText(R.id.time, state.next.time)
        countdown(views, state)
        views.setTextColor(R.id.countdown, Sky.COLORS.getValue(state.level))
        if (medium) {
            views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, w - 224, h - 62, 64f))   // entre l'heure et le bloc
            views.setImageViewBitmap(R.id.box, Sky.box(state, 136f, 58f, density))
            views.setViewVisibility(R.id.header, if (h < 138) View.GONE else View.VISIBLE)
            val narrow = w < 300
            views.setTextViewTextSize(R.id.time, TypedValue.COMPLEX_UNIT_DIP, if (narrow) 27f else 34f)
            CELL_TIMES.forEach { views.setTextViewTextSize(it, TypedValue.COMPLEX_UNIT_DIP, if (narrow) 12f else 13.5f) }
            val locale = Locale.forLanguageTag(context.getString(R.string.lang))
            val day = state.next.day
            val date = day.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)).replaceFirstChar { it.titlecase(locale) }
            views.setTextViewText(R.id.date, if (day.hijri.isEmpty()) date else "$date · ${day.hijri}")
            views.setTextViewText(R.id.label, context.getString(if (state.next.prayer == "sunrise") R.string.before_sunrise else R.string.before_ezan))
            PRAYERS.forEachIndexed { i, p ->
                val next = p == state.next.prayer
                val color = if (next) 0xFF1F4F8C.toInt() else if (day.at.getValue(p) <= state.now) 0x9EFFFFFF.toInt() else -1
                views.setTextViewText(CELL_NAMES[i], city.names[p])
                views.setTextViewText(CELL_TIMES[i], day.times[p])
                views.setTextColor(CELL_NAMES[i], color)
                views.setTextColor(CELL_TIMES[i], color)
                views.setInt(CELLS[i], "setBackgroundResource", if (next) R.drawable.cell_next else 0)
            }
        } else {
            views.setImageViewBitmap(R.id.sky, Sky.background(state.sun, w, h, sharp, w - 66, h - 50, 52f))
            views.setImageViewBitmap(R.id.box, Sky.box(state, w - 20, 36f, density))
            views.setTextViewTextSize(R.id.countdown, TypedValue.COMPLEX_UNIT_DIP, if (w < 130) 18f else 21f)
            views.setViewVisibility(R.id.city, if (h < 124) View.GONE else View.VISIBLE)
        }
        return views
    }

    /** Compte à rebours qui avance tout seul, chaque seconde, toujours en hh:mm:ss : Android n'écrit que 07:12 ou 1:08:55, on complète devant. */
    fun countdown(views: RemoteViews, state: Now) {
        views.setChronometer(R.id.countdown, SystemClock.elapsedRealtime() + state.next.at * 1000 - state.millis, format(state), true)
        views.setChronometerCountDown(R.id.countdown, true)
    }

    private fun format(state: Now): String {
        val left = (state.next.at * 1000 - state.millis + 500) / 1000   // Chronometer arrondit à la seconde
        val zero = String.format("%d", 0)   // chiffres de la langue du téléphone, comme Chronometer
        return if (left >= 10 * ONE_HOUR) "%s" else if (left >= ONE_HOUR) "$zero%s" else "$zero$zero:%s"
    }
}
