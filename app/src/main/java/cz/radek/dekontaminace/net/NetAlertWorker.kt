package cz.radek.dekontaminace.net

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cz.radek.dekontaminace.shizuku.ShizukuBridge
import cz.radek.dekontaminace.shizuku.ShizukuState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Hodinová kontrola výstrah: statistiky přenosů a, když běží Shizuku, i jeden snímek spojení. */
class NetAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        ContactsEngine.init(app)
        if (!ContactsEngine.state.value.alertsEnabled) return Result.success()
        runCatching { ContactsEngine.usageCheck() }
        withContext(Dispatchers.Main) { ShizukuBridge.init(app) }
        if (ShizukuBridge.awaitReady(10_000L) == ShizukuState.READY) {
            runCatching { ContactsEngine.snapshot() }
        }
        ContactsEngine.save()
        // Chybu vracíme jako úspěch: opakování by nic nespravilo, příští hodina to zkusí znovu.
        return Result.success()
    }

    companion object {
        private const val WORK = "net-alerts"

        fun apply(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                wm.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<NetAlertWorker>(1, TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
