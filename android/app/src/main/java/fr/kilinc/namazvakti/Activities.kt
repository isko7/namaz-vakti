package fr.kilinc.namazvakti

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.androidbrowserhelper.trusted.LauncherActivity
import kotlin.concurrent.thread

/** Icône de l'appli : le site en plein écran ; à la première ouverture, le choix de la ville. */
class StartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Refresh.all(this)
        startActivity(Intent(this, if (Store(this).city == 0) SettingsActivity::class.java else SiteActivity::class.java))
        finish()
    }
}

/** Le site, par Chrome : même session et mêmes pages gardées que dans le navigateur. */
class SiteActivity : LauncherActivity()

/** Réglages : ville, notification, widgets, mise à jour. Ouverts à la première ouverture, puis par un appui long sur l'icône. */
class SettingsActivity : Activity() {
    private val store by lazy { Store(this) }
    private lateinit var page: LinearLayout
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            clipToPadding = false
            addView(page)
            val p = dp(18)
            setPadding(p, p, p, p)
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                v.setPadding(p + bars.left, p + bars.top, p + bars.right, p + bars.bottom)
                insets
            }
        })
        load()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /** Villes, puis horaires de la ville choisie, puis dernière version. */
    private fun load() {
        thread {
            val ok = runCatching { Fetch.cities(store) }.isSuccess
            runCatching { Fetch.version(store) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (!ok && store.cities.isEmpty()) toast(R.string.no_network)
                if (store.city == 0 && store.cities.size == 1) choose(store.cities[0].id) else render()
            }
        }
    }

    private fun choose(city: Int) {
        store.city = city
        render()
        thread {
            runCatching { Fetch.times(this, store, city) }
            Refresh.all(this)
            runOnUiThread { if (!isDestroyed) render() }
        }
    }

    private fun render() {
        page.removeAllViews()
        page.addView(TextView(this).apply { text = getString(R.string.app_name); textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(getColor(R.color.text)) })

        if (Update.available(store)) card {
            title(R.string.update_available)
            button(if (busy) R.string.update_busy else R.string.update_install, enabled = !busy) { update() }
        }

        val cities = store.cities
        val city = cities.find { it.id == store.city }
        card {
            title(R.string.my_city)
            note(city?.name ?: getString(if (cities.isEmpty()) R.string.loading else R.string.choose_city))
            if (cities.isEmpty()) button(R.string.retry) { load() }
            else button(R.string.choose_city, primary = city == null) { pickCity(cities, store.city) { choose(it) } }
        }
        if (city == null) return

        card {
            addView(Switch(context).apply {
                text = getString(R.string.notification)
                textSize = 17f
                setTextColor(getColor(R.color.text))
                typeface = Typeface.DEFAULT_BOLD
                isChecked = store.notification && Notif.allowed(context)
                setOnCheckedChangeListener { _, on -> notification(on) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            note(getString(R.string.notification_note))
        }
        card {
            title(R.string.widgets)
            note(getString(R.string.widgets_note))
            if (getSystemService(AppWidgetManager::class.java).isRequestPinAppWidgetSupported) {
                button(R.string.widget_medium) { pin(MediumWidget::class.java) }
                button(R.string.widget_small) { pin(SmallWidget::class.java) }
            }
        }
        page.addView(button(R.string.open, primary = true) { startActivity(Intent(this, SiteActivity::class.java)); finish() }, space(16))
        page.addView(TextView(this).apply {
            text = getString(R.string.version, BuildConfig.VERSION_NAME)
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.muted))
        }, space(16))
    }

    private fun notification(on: Boolean) {
        store.notification = on
        store.dismissed = 0
        if (on && !Notif.allowed(this)) {
            // Déjà refusée deux fois : Android ne repose plus la question, seule la page des réglages reste.
            if (Build.VERSION.SDK_INT >= 33 && !asked) { asked = true; requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
            else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        Refresh.all(this)
    }

    private var asked = false

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        Refresh.all(this)
        render()
    }

    private fun pin(widget: Class<*>) {
        getSystemService(AppWidgetManager::class.java).requestPinAppWidget(ComponentName(this, widget), null, null)
    }

    private fun update() {
        if (!packageManager.canRequestPackageInstalls()) {
            toast(R.string.update_allow)
            return startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
        }
        busy = true
        render()
        thread {
            val ok = runCatching { Update.install(applicationContext) }.isSuccess
            runOnUiThread { busy = false; if (!ok) toast(R.string.update_failed); if (!isDestroyed) render() }
        }
    }

    // ---------------------------------------------------------------- éléments de la page
    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    private fun space(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun card(content: LinearLayout.() -> Unit) = page.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(16)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply { setColor(getColor(R.color.card)); cornerRadius = dp(14).toFloat(); setStroke(dp(1), getColor(R.color.line)) }
        content()
    }, space(14))

    private fun LinearLayout.title(text: Int) = addView(TextView(context).apply { setText(text); textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(getColor(R.color.text)) })
    private fun LinearLayout.note(text: String) = addView(TextView(context).apply { this.text = text; textSize = 15f; setTextColor(getColor(R.color.muted)) }, space(4))
    private fun LinearLayout.button(text: Int, primary: Boolean = false, enabled: Boolean = true, action: () -> Unit) =
        addView(this@SettingsActivity.button(text, primary, enabled, action), space(10))

    private fun button(text: Int, primary: Boolean = false, enabled: Boolean = true, action: () -> Unit): View = Button(this).apply {
        setText(text)
        isAllCaps = false
        textSize = 16f
        isEnabled = enabled
        stateListAnimator = null
        setTextColor(getColor(if (primary) R.color.accent_text else R.color.accent))
        background = GradientDrawable().apply { setColor(getColor(if (primary) R.color.accent else R.color.accent_soft)); cornerRadius = dp(10).toFloat() }
        setOnClickListener { action() }
    }
}

/** Posé à la main, un widget demande sa ville. Un appui long permet de la changer ensuite (Android 12 et plus). */
class WidgetCityActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widget = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
        setResult(RESULT_CANCELED, result)
        if (widget == 0) return finish()
        val store = Store(this)
        fun show() = pickCity(store.cities, store.widgetCity(widget), onCancel = { finish() }) { city ->
            store.setWidgetCity(widget, city)
            if (store.city == 0) store.city = city
            setResult(RESULT_OK, result)
            Refresh.all(this)     // sans horaires, FetchJob les demande tout de suite
            finish()
        }
        if (store.cities.isNotEmpty()) return show()
        thread {
            runCatching { Fetch.cities(store) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (store.cities.isNotEmpty()) show()
                else { Toast.makeText(this, R.string.no_network, Toast.LENGTH_LONG).show(); finish() }
            }
        }
    }
}

private fun Activity.dp(n: Int) = (n * resources.displayMetrics.density).toInt()

private fun Activity.pickCity(cities: List<City>, current: Int, onCancel: () -> Unit = {}, onPick: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(R.string.choose_city)
        .setSingleChoiceItems(cities.map { it.name }.toTypedArray(), cities.indexOfFirst { it.id == current }) { dialog, i -> dialog.dismiss(); onPick(cities[i].id) }
        .setOnCancelListener { onCancel() }
        .show()
}
