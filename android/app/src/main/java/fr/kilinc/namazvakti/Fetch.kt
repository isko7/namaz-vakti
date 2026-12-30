package fr.kilinc.namazvakti

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

const val SITE = "https://namaz-vakti.kilinc.fr"
const val RELEASE = "https://github.com/isko7/namaz-vakti/releases/latest/download"
private const val HOUR = 3600_000L

/** Récupération des villes, des horaires et du numéro de la dernière version. Jamais sur le fil principal. */
object Fetch {
    fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        if (responseCode != 200) {
            disconnect()
            throw IOException("HTTP $responseCode")
        }
    }

    private fun text(url: String) = open(url).run { try { inputStream.bufferedReader().readText() } finally { disconnect() } }

    fun cities(store: Store) {
        val json = text("$SITE/api/times")
        JSONObject(json).getJSONArray("cities")   // une réponse inattendue ne remplace pas la liste gardée
        store.saveCities(json)
    }

    fun times(context: Context, store: Store, city: Int) {
        val json = text("$SITE/api/times/$city?lang=${context.getString(R.string.lang)}")
        if (CityTimes.parse(json).days.isNotEmpty()) store.saveTimes(city, json)
    }

    fun version(store: Store) {
        store.available = JSONObject(text("$RELEASE/version.json")).getInt("code")
    }

    /** Tout ce qui date de plus de 20 h, ou qui est dans une autre langue. Vrai si tout est à jour. */
    fun stale(context: Context): Boolean {
        val store = Store(context)
        val old = Refresh.cities(context, store).filter {
            System.currentTimeMillis() - store.fetchedAt(it) > 20 * HOUR || store.times(it)?.lang != context.getString(R.string.lang)
        }
        var ok = true
        for (city in old) ok = runCatching { times(context, store, city) }.isSuccess && ok
        if (old.isNotEmpty()) runCatching { cities(store) }
        return ok
    }
}

/** Une fois par jour, dès qu'il y a du réseau, au moment qui arrange le téléphone. */
class FetchJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val ok = Fetch.stale(this)
            if (params.jobId == DAILY) runCatching { Fetch.version(Store(this)) }
            Refresh.all(this)
            Update.announce(this)
            jobFinished(params, !ok && params.jobId == NOW)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private const val DAILY = 1
        private const val NOW = 2

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(DAILY) == null) jobs.schedule(job(context, DAILY).setPeriodic(24 * HOUR).setPersisted(true).build())
        }

        /** Horaires manquants ou trop vieux : dès que possible. */
        fun now(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(NOW) == null) jobs.schedule(job(context, NOW).build())
        }

        private fun job(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, FetchJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
    }
}
