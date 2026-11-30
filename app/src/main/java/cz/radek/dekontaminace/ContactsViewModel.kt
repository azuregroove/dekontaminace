package cz.radek.dekontaminace

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.radek.dekontaminace.net.ContactsEngine
import cz.radek.dekontaminace.net.ContactsMonitorService
import cz.radek.dekontaminace.net.ContactsState
import cz.radek.dekontaminace.net.NetAlertWorker
import cz.radek.dekontaminace.shizuku.ShizukuBridge
import cz.radek.dekontaminace.shizuku.ShizukuState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Obrazovka Kontakty; samotná práce je v [ContactsEngine], sdíleném se sledováním na pozadí. */
class ContactsViewModel(app: Application) : AndroidViewModel(app) {

    val state: StateFlow<ContactsState>

    init {
        ContactsEngine.init(app)
        state = ContactsEngine.state
        viewModelScope.launch {
            ShizukuBridge.state.collect { s -> ContactsEngine.setShizukuReady(s == ShizukuState.READY) }
        }
        NetAlertWorker.apply(app, ContactsEngine.state.value.alertsEnabled)
        viewModelScope.launch { ContactsEngine.ensureLoaded() }
    }

    /** Snímkuje, dokud je záložka Kontakty vidět. Když běží sledování na pozadí, snímkuje to. */
    suspend fun runLive() {
        ContactsEngine.setRunning(true)
        try {
            ContactsEngine.ensureLoaded()
            var n = 0
            while (true) {
                val monitoring = state.value.monitorUntil > System.currentTimeMillis()
                if (!monitoring && ShizukuBridge.state.value == ShizukuState.READY) {
                    try {
                        ContactsEngine.snapshot()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ContactsEngine.reportError("Snímek spojení selhal: ${e.message}")
                    }
                }
                if (++n % 12 == 0) ContactsEngine.save()
                delay(2_500)
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { ContactsEngine.save() }
            ContactsEngine.setRunning(false)
        }
    }

    fun clearLog() = viewModelScope.launch { ContactsEngine.clearLog() }

    fun clearAlerts() = viewModelScope.launch { ContactsEngine.clearAlerts() }

    fun markSeen() = ContactsEngine.markSeen()

    fun setAlertsEnabled(enabled: Boolean) {
        ContactsEngine.setAlertsEnabled(enabled)
        NetAlertWorker.apply(getApplication(), enabled)
    }

    fun toggleQuiet(uid: Int) = ContactsEngine.setQuiet(uid, uid !in state.value.quiet)

    fun toggleTrusted(uid: Int) = ContactsEngine.setTrusted(uid, uid !in state.value.trusted)

    fun startMonitor(minutes: Int) = ContactsMonitorService.start(getApplication(), minutes)

    fun stopMonitor() = ContactsMonitorService.stop(getApplication())

    fun dismissMessage() = ContactsEngine.dismissMessage()
}
