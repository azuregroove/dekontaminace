package cz.radek.dekontaminace.net

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cz.radek.dekontaminace.MainActivity
import cz.radek.dekontaminace.R
import cz.radek.dekontaminace.shizuku.ShizukuBridge
import cz.radek.dekontaminace.shizuku.ShizukuState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * „Sledovat N minut“: snímkuje spojení i se zhasnutou obrazovkou, s oznámením po celou dobu.
 * Služba na popředí typu specialUse (sledování síťových spojení na vyžádání uživatele).
 */
class ContactsMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val minutes = intent?.getIntExtra(EXTRA_MINUTES, 60) ?: 60
        val until = System.currentTimeMillis() + minutes * 60_000L
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(until), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        ContactsEngine.init(this)
        ContactsEngine.setMonitorUntil(until)
        job?.cancel()
        job = scope.launch {
            try {
                ShizukuBridge.init(applicationContext)
                if (ShizukuBridge.awaitReady(15_000L) != ShizukuState.READY) {
                    ContactsEngine.reportError("Sledování na pozadí: Shizuku neběží, nemám čím číst spojení.")
                    return@launch
                }
                var n = 0
                while (System.currentTimeMillis() < until) {
                    try {
                        ContactsEngine.snapshot()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ContactsEngine.reportError("Snímek spojení selhal: ${e.message}")
                    }
                    if (++n % 12 == 0) ContactsEngine.save()
                    delay(INTERVAL_MS)
                }
            } finally {
                withContext(NonCancellable) { ContactsEngine.save() }
                ContactsEngine.setMonitorUntil(0)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        ContactsEngine.setMonitorUntil(0)
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(until: Long): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Sledování spojení", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Běží, dokud Dekontaminace sleduje spojení na pozadí"
            },
        )
        val open = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SECTION, "NETWORK")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            NOTIFICATION_ID + 1,
            Intent(this, ContactsMonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val time = Instant.ofEpochMilli(until).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("H:mm"))
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_dekontaminace)
            .setContentTitle("Sledování spojení")
            .setContentText("Hlídám, kdo s kým mluví, do $time.")
            .setContentIntent(open)
            .addAction(0, "Zastavit", stop)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "net_monitor"
        private const val NOTIFICATION_ID = 3101
        private const val INTERVAL_MS = 5_000L
        const val EXTRA_MINUTES = "minutes"
        const val ACTION_STOP = "cz.radek.dekontaminace.STOP_MONITOR"

        fun start(context: Context, minutes: Int) {
            ContextCompat.startForegroundService(context, Intent(context, ContactsMonitorService::class.java).putExtra(EXTRA_MINUTES, minutes))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ContactsMonitorService::class.java))
        }
    }
}
