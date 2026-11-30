package cz.radek.dekontaminace.net

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import cz.radek.dekontaminace.MainActivity
import cz.radek.dekontaminace.R
import cz.radek.dekontaminace.rules.RuleNotifications

object NetAlertNotifier {

    private const val CHANNEL = "net_alerts"

    fun notificationId(alert: NetAlert): Int = 40_000 + (alert.uid % 1000) * 10 + alert.kind.ordinal

    fun notify(context: Context, alert: NetAlert, label: String) {
        if (!RuleNotifications.canNotify(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Výstrahy spojení", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Aplikace komunikuje podezřele: nová síť, tichá aplikace, spáč, velký přenos, podezřelý port"
            },
        )
        val id = notificationId(alert)
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SECTION, "NETWORK")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val trust = PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, AlertActionReceiver::class.java)
                .setAction(AlertActionReceiver.ACTION_TRUST)
                .putExtra(AlertActionReceiver.EXTRA_UID, alert.uid)
                .putExtra(AlertActionReceiver.EXTRA_NOTIFICATION, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = "$label ${alert.text}"
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_dekontaminace)
            .setContentTitle("${alert.kind.title}: $label")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, "Důvěřovat aplikaci", trust)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            // Oprávnění mohlo zmizet mezi kontrolou a odesláním; výstraha zůstává v aplikaci.
        }
    }
}
