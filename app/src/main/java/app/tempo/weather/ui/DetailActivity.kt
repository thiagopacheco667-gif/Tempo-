package app.tempo.weather.ui

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import app.tempo.weather.data.LocationMode
import app.tempo.weather.data.WeatherStore
import app.tempo.weather.location.DeviceLocator
import kotlinx.coroutines.launch
import java.time.Instant

/** Seções da tela principal que o widget pode abrir diretamente. */
enum class DetailSection { TOP, ALERTS, HOURLY, DAILY, DETAILS }

/**
 * Tela principal do app (também aberta pelo widget). Lê o mesmo cache que o widget; a busca de
 * dados continua no WeatherRepository/WorkManager — nada é buscado em paralelo aqui.
 */
class DetailActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SECTION = "section"
    }

    private var section by mutableStateOf(DetailSection.TOP)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        section = sectionFrom(intent)
        app.tempo.weather.work.UpdateScheduler.schedulePeriodic(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8FC4FF))) {
                Screen(
                    section = section,
                    onRefresh = { lifecycleScope.launch { refreshWithForegroundLocation(this@DetailActivity) } },
                    onSettings = { startActivity(Intent(this, MainActivity::class.java)) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        section = sectionFrom(intent)
    }

    override fun onResume() {
        super.onResume()
        val store = WeatherStore(this)
        val age = store.snapshot?.let { System.currentTimeMillis() - it.fetchedAt } ?: Long.MAX_VALUE
        if (age > 10 * 60_000L && !store.isRefreshing()) {
            lifecycleScope.launch { refreshWithForegroundLocation(this@DetailActivity) }
        }
    }

    private fun sectionFrom(intent: Intent?) =
        runCatching { DetailSection.valueOf(intent?.getStringExtra(EXTRA_SECTION)!!) }.getOrDefault(DetailSection.TOP)
}

@Composable
private fun Screen(section: DetailSection, onRefresh: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val store = remember { WeatherStore(context) }
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version++ }
        store.registerListener(l)
        onDispose { store.unregisterListener(l) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (DeviceLocator(context).hasPermission()) {
            store.locationMode = LocationMode.AUTO
            onRefresh()
        }
    }
    val ui = remember(version) {
        val snap = store.snapshot
        WeatherUi(
            snapshot = snap,
            refreshing = store.isRefreshing(),
            offline = store.lastError != null && snap != null && store.lastAttemptAt > snap.fetchedAt,
            error = store.lastError,
            now = Instant.now(),
        )
    }
    WeatherScreen(
        ui = ui,
        section = section,
        onRefresh = onRefresh,
        onSettings = onSettings,
        onUseLocation = {
            if (DeviceLocator(context).hasPermission()) {
                store.locationMode = LocationMode.AUTO
                onRefresh()
            } else {
                permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
    )
}
