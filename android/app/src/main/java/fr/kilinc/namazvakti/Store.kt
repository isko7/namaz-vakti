package fr.kilinc.namazvakti

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONObject

class City(val id: Int, val name: String)

/** Ce que l'appli garde sur le téléphone : réglages, villes et horaires de la semaine. */
class Store(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("namaz", Context.MODE_PRIVATE)

    var city: Int
        get() = p.getInt("city", 0)
        set(v) = p.edit { putInt("city", v) }
    var notification: Boolean
        get() = p.getBoolean("notification", false)
        set(v) = p.edit { putBoolean("notification", v) }

    /** Horaire dont la notification a été balayée : elle revient au suivant. */
    var dismissed: Long
        get() = p.getLong("dismissed", 0)
        set(v) = p.edit { putLong("dismissed", v) }

    /** Dernière version publiée (0 : inconnue), et celle déjà annoncée par une notification. */
    var available: Int
        get() = p.getInt("available", 0)
        set(v) = p.edit { putInt("available", v) }
    var announced: Int
        get() = p.getInt("announced", 0)
        set(v) = p.edit { putInt("announced", v) }

    val cities: List<City>
        get() = p.getString("cities", null)?.let { json ->
            val a = JSONObject(json).getJSONArray("cities")
            List(a.length()) { a.getJSONObject(it).run { City(getInt("id"), getString("name")) } }
        } ?: emptyList()

    fun saveCities(json: String) = p.edit { putString("cities", json) }

    fun widgetCity(widget: Int) = p.getInt("widget:$widget", 0).takeIf { it != 0 } ?: city
    fun setWidgetCity(widget: Int, city: Int) = p.edit { putInt("widget:$widget", city) }
    fun removeWidgets(widgets: IntArray) = p.edit { widgets.forEach { remove("widget:$it") } }

    fun times(city: Int): CityTimes? = p.getString("times:$city", null)?.let { runCatching { CityTimes.parse(it) }.getOrNull() }
    fun fetchedAt(city: Int) = p.getLong("fetched:$city", 0)
    fun saveTimes(city: Int, json: String) = p.edit { putString("times:$city", json).putLong("fetched:$city", System.currentTimeMillis()) }
}
