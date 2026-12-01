package app.tempo.weather.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.tempo.weather.data.RefreshResult
import app.tempo.weather.data.WeatherRepository
import app.tempo.weather.data.WeatherStore
import app.tempo.weather.widget.WeatherWidgetProvider
import java.util.concurrent.TimeUnit

const val KEY_MANUAL = "manual"

class WeatherUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = WeatherStore(applicationContext)
        store.refreshingSince = System.currentTimeMillis()
        WeatherWidgetProvider.renderAll(applicationContext)
        val result = try {
            WeatherRepository(applicationContext).refresh(manual = inputData.getBoolean(KEY_MANUAL, false))
        } finally {
            store.refreshingSince = 0L
        }
        WeatherWidgetProvider.renderAll(applicationContext)
        return when (result) {
            is RefreshResult.Success -> Result.success()
            is RefreshResult.Failure ->
                if (result.recoverable && runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}

object UpdateScheduler {
    private const val PERIODIC = "tempo-periodic"
    private const val NOW = "tempo-now"

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private const val TICK = "tempo-tick"

    /**
     * Atualização automática:
     * - alarme encadeado no intervalo escolhido (10 min por padrão). setAndAllowWhileIdle dispara
     *   mesmo em Doze (o sistema permite ~1 a cada 9 min), sem permissão de alarme exato;
     * - WorkManager periódico (mínimo do sistema: 15 min) como rede de segurança.
     */
    fun schedulePeriodic(context: Context, replace: Boolean = false) {
        scheduleTick(context)
        val minutes = WeatherStore(context).updateIntervalMinutes.coerceAtLeast(15).toLong()
        val req = PeriodicWorkRequestBuilder<WeatherUpdateWorker>(minutes, TimeUnit.MINUTES, 10, TimeUnit.MINUTES)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC,
            if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            req,
        )
    }

    /** Atualização manual imediata. Sem restrição de rede para que a falha seja exibida na hora. */
    fun refreshNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<WeatherUpdateWorker>()
            .setInputData(androidx.work.workDataOf(KEY_MANUAL to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /** Arma o próximo disparo do alarme. */
    fun scheduleTick(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
        val minutes = WeatherStore(context).updateIntervalMinutes.coerceAtLeast(10)
        val at = System.currentTimeMillis() + minutes * 60_000L
        runCatching { am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, tickIntent(context)) }
    }

    /** Chamado pelo alarme: atualiza (só com rede) e arma o próximo. */
    fun onTick(context: Context) {
        scheduleTick(context)
        val req = OneTimeWorkRequestBuilder<WeatherUpdateWorker>().setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniqueWork(TICK, ExistingWorkPolicy.KEEP, req)
    }

    private fun tickIntent(context: Context) = android.app.PendingIntent.getBroadcast(
        context, 3,
        android.content.Intent(context, WeatherWidgetProvider::class.java).setAction(WeatherWidgetProvider.ACTION_TICK),
        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
    )

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        (context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager)?.cancel(tickIntent(context))
    }
}
