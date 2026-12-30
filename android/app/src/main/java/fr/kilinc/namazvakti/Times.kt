package fr.kilinc.namazvakti

import org.json.JSONObject
import java.time.LocalDate

/** Horaires reçus du site (GET /api/times/<id>) et calcul du compte à rebours. Mêmes règles que public/static/hero.js. */
val PRAYERS = listOf("fajr", "sunrise", "dhuhr", "asr", "maghrib", "isha")
const val SOON = 45 * 60L      // s : orange
const val URGENT = 10 * 60L    // s : rouge
const val ONE_HOUR = 3600L

enum class Level { NORMAL, SOON, URGENT }

class Day(val date: LocalDate, val times: Map<String, String>, val at: Map<String, Long>, val hijri: String)

class Moment(val prayer: String, val at: Long, val day: Day) { val time get() = day.times.getValue(prayer) }

class CityTimes(val id: Int, val name: String, val lang: String, val names: Map<String, String>, val days: List<Day>) {
    private val moments = days.flatMap { d -> PRAYERS.map { Moment(it, d.at.getValue(it), d) } }.sortedBy { it.at }

    /** État à cet instant (millisecondes depuis 1970), ou null si les horaires connus sont dépassés. */
    fun at(millis: Long): Now? {
        val now = millis / 1000
        val i = moments.indexOfFirst { it.at > now }
        if (i < 0) return null
        val next = moments[i]
        return Now(this, millis, next, moments.getOrNull(i - 1)?.at ?: (next.at - 7200), moments.getOrNull(i + 1))
    }

    companion object {
        fun parse(json: String): CityTimes {
            val o = JSONObject(json)
            val city = o.getJSONObject("city")
            val names = o.getJSONObject("names")
            val days = o.getJSONArray("days")
            return CityTimes(city.getInt("id"), city.getString("name"), o.getString("lang"), PRAYERS.associateWith { names.getString(it) },
                List(days.length()) { i ->
                    val d = days.getJSONObject(i)
                    val times = d.getJSONObject("times")
                    val at = d.getJSONObject("at")
                    Day(LocalDate.parse(d.getString("date")), PRAYERS.associateWith { times.getString(it) }, PRAYERS.associateWith { at.getLong(it) },
                        if (d.isNull("hijri_short")) "" else d.getString("hijri_short"))
                })
        }
    }
}

class Now(val city: CityTimes, val millis: Long, val next: Moment, val previous: Long, val after: Moment?) {
    val now = millis / 1000
    val left = next.at - now
    val level = if (left <= URGENT) Level.URGENT else if (left <= SOON) Level.SOON else Level.NORMAL
    val progress = ((now - previous).toFloat() / (next.at - previous)).coerceIn(0f, 1f)

    /** Prochain moment où la couleur, l'horaire visé ou le nombre de chiffres du compte à rebours change. */
    val nextChange = listOf(next.at - 10 * ONE_HOUR + 1, next.at - ONE_HOUR + 1, next.at - SOON, next.at - URGENT, next.at).first { it > now }

    /** Hauteur du soleil, de -1 à 1 (sinus de l'angle) : même calcul que frames() et angleAt() de hero.js. */
    val sun: Double by lazy {
        val today = city.days.lastOrNull { it.at.getValue("fajr") <= now } ?: next.day
        val a = today.at
        val noon = a.getValue("dhuhr")
        val asr = 90.0 * (1 - (a.getValue("asr") - noon).toDouble() / (a.getValue("maghrib") - noon))
        val points = listOf(a.getValue("isha") - 86400 to 335.0, a.getValue("fajr") to 205.0, a.getValue("sunrise") to 180.0, noon to 90.0,
            a.getValue("asr") to asr, a.getValue("maghrib") to 0.0, a.getValue("isha") to -25.0, a.getValue("fajr") + 86400 to -155.0)
        val i = points.indexOfFirst { it.first > now }
        val angle = when {
            i < 0 -> -155.0
            i == 0 -> 335.0
            else -> {
                val (t0, a0) = points[i - 1]
                val (t1, a1) = points[i]
                a0 + (a1 - a0) * (now - t0) / (t1 - t0)
            }
        }
        Math.sin(Math.toRadians(angle))
    }
}
