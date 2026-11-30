package cz.radek.dekontaminace.net

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat

/** Tlačítko „Důvěřovat aplikaci“ v oznámení výstrahy. */
class AlertActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TRUST) return
        val uid = intent.getIntExtra(EXTRA_UID, -1)
        if (uid < 0) return
        ContactsEngine.init(context)
        ContactsEngine.setTrusted(uid, true)
        val id = intent.getIntExtra(EXTRA_NOTIFICATION, -1)
        if (id >= 0) NotificationManagerCompat.from(context).cancel(id)
    }

    companion object {
        const val ACTION_TRUST = "cz.radek.dekontaminace.TRUST_APP"
        const val EXTRA_UID = "uid"
        const val EXTRA_NOTIFICATION = "notification"
    }
}
