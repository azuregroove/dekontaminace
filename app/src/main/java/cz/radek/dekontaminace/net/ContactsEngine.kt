package cz.radek.dekontaminace.net

import android.content.Context
import android.content.SharedPreferences
import cz.radek.dekontaminace.history.History
import cz.radek.dekontaminace.history.HistoryKind
import cz.radek.dekontaminace.shizuku.ShizukuBridge
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LiveTarget(
    val ip: String,
    val port: Int,
    val proto: Proto,
    val asn: Int,
    val owner: String,
    val meaning: String?,
    val state: String?,
)

data class LiveApp(val uid: Int, val label: String, val detail: String?, val targets: List<LiveTarget>)

data class LogApp(val uid: Int, val label: String, val summary: ContactLog.AppSummary)

data class AlertView(val alert: NetAlert, val label: String)

data class ContactsState(
    val shizukuReady: Boolean = false,
    val running: Boolean = false,
    /** null = ještě se načítá, false = nepodařilo se. */
    val dbReady: Boolean? = null,
    val live: List<LiveApp> = emptyList(),
    val log: List<LogApp> = emptyList(),
    val logSize: Int = 0,
    val lastSnapshot: Long = 0,
    val message: String? = null,
    val alerts: List<AlertView> = emptyList(),
    val unseenAlerts: Int = 0,
    val alertsEnabled: Boolean = true,
    val quiet: Set<Int> = emptySet(),
    val trusted: Set<Int> = emptySet(),
    /** Do kdy běží sledování na pozadí, 0 = neběží. */
    val monitorUntil: Long = 0,
)

/**
 * Společné jádro Kontaktů a Výstrah pro obrazovku, sledování na pozadí i hodinovou kontrolu:
 * deník kontaktů, známé sítě aplikací a výstrahy. Jeden stav v procesu, zápisy chrání Mutex.
 */
object ContactsEngine {

    private const val LOG_FILE = "kontakty.tsv"
    private const val KNOWN_FILE = "kontakty_site.tsv"
    private const val ALERTS_FILE = "vystrahy.tsv"
    private const val ALERT_RETENTION_MS = 7L * 24 * 60 * 60 * 1000
    private const val SLEEPERS_TTL_MS = 30L * 60 * 1000

    private val _state = MutableStateFlow(ContactsState())
    val state: StateFlow<ContactsState> = _state.asStateFlow()

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var reader: NetUsageReader
    private val mutex = Mutex()
    private val owners = ConcurrentHashMap<Ip, Pair<Int, String>>()
    private val labels = ConcurrentHashMap<Int, Pair<String, String?>>()
    private var loaded = false
    private var log: Map<String, ContactEntry> = emptyMap()
    private var known: Map<Int, KnownApp> = emptyMap()
    private var alerts: List<NetAlert> = emptyList()
    private var lastAt: Map<String, Long> = emptyMap()
    private var sleepers: Set<Int> = emptySet()
    private var sleepersAt = 0L
    private val settings = AlertSettings()

    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("spojeni", Context.MODE_PRIVATE)
        reader = NetUsageReader(app)
        _state.update {
            it.copy(
                alertsEnabled = prefs.getBoolean("alerts", true),
                quiet = readSet("quiet"),
                trusted = readSet("trusted"),
                unseenAlerts = prefs.getInt("unseen", 0),
            )
        }
    }

    private fun readSet(key: String): Set<Int> = prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    private fun writeSet(key: String, set: Set<Int>) = prefs.edit().putStringSet(key, set.map { it.toString() }.toSet()).apply()

    private fun file(name: String) = File(app.filesDir, name)

    private fun label(uid: Int): Pair<String, String?> = labels.getOrPut(uid) { reader.label(uid) }

    suspend fun ensureLoaded() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (!loaded) {
                    val now = System.currentTimeMillis()
                    log = ContactLog.prune(runCatching { ContactLog.decode(file(LOG_FILE).readText()) }.getOrDefault(emptyMap()), now)
                    known = runCatching { NetAlertsCore.decodeKnown(file(KNOWN_FILE).readText()) }.getOrDefault(emptyMap())
                    alerts = runCatching { NetAlertsCore.decodeAlerts(file(ALERTS_FILE).readText()) }.getOrDefault(emptyList())
                        .filter { now - it.at <= ALERT_RETENTION_MS }
                    val db = AsnStore.get(app)
                    _state.update { it.copy(dbReady = db != null) }
                    if (db != null) log = ContactLog.reresolve(log) { ip -> db.lookup(ip) }
                    loaded = true
                }
                publish()
            }
        }
    }

    private fun publish() {
        val apps = ContactLog.summarize(log.values).map { LogApp(it.uid, label(it.uid).first, it) }
        val views = alerts.map { AlertView(it, label(it.uid).first) }
        _state.update { it.copy(log = apps, logSize = log.size, alerts = views) }
    }

    private fun refreshSleepers(now: Long) {
        if (now - sleepersAt < SLEEPERS_TTL_MS) return
        sleepers = runCatching { reader.sleeperUids(settings.sleeperDays, now) }.getOrDefault(emptySet())
        sleepersAt = now
    }

    /** Jeden snímek tabulky spojení přes Shizuku: deník, živý přehled, výstrahy. */
    suspend fun snapshot() {
        ensureLoaded()
        val r = ShizukuBridge.exec(ContactsCore.SNAPSHOT_COMMAND)
        if (!r.ok) {
            _state.update { it.copy(message = "Tabulku spojení se nepodařilo přečíst (kód ${r.exitCode}).") }
            return
        }
        val now = System.currentTimeMillis()
        val fresh = mutex.withLock {
            withContext(Dispatchers.Default) {
                val conns = ContactsCore.parseSnapshot(r.output)
                val db = AsnStore.get(app)
                val lookup: (Ip) -> AsnInfo? = { ip -> db?.lookup(ip) }
                log = ContactLog.merge(log, conns, now, lookup)
                val seen = conns.map { c ->
                    val (asn, owner) = owners.getOrPut(c.remote) { ContactLog.owner(c.remote, lookup) }
                    Seen(c.uid, c.remote.toString(), c.remotePort, c.proto, asn, owner, c.remote.isLocal) to c
                }
                val live = seen.groupBy { it.first.uid }.map { (uid, list) ->
                    val (lbl, detail) = label(uid)
                    val targets = list.distinctBy { Triple(it.first.ip, it.first.port, it.first.proto) }.map { (s, c) ->
                        LiveTarget(
                            ip = s.ip,
                            port = s.port,
                            proto = s.proto,
                            asn = s.asn,
                            owner = s.owner,
                            meaning = ContactsCore.portMeaning(s.port, s.proto),
                            state = if (s.proto == Proto.TCP) ContactsCore.tcpState(c.state) else null,
                        )
                    }.sortedWith(compareBy({ it.owner }, { it.port }))
                    LiveApp(uid, lbl, detail, targets)
                }.sortedByDescending { it.targets.size }
                val st = _state.value
                if (st.alertsEnabled) refreshSleepers(now)
                val (found, newKnown) = NetAlertsCore.evaluateSnapshot(
                    seen.map { it.first }, known, st.quiet, st.trusted, if (st.alertsEnabled) sleepers else emptySet(), now, settings,
                )
                known = newKnown
                val accepted = if (st.alertsEnabled) accept(found, now) else emptyList()
                _state.update { it.copy(live = live, lastSnapshot = now) }
                publish()
                accepted
            }
        }
        deliver(fresh)
    }

    /** Hodinová kontrola ze statistik přenosů, bez Shizuku. */
    suspend fun usageCheck() {
        ensureLoaded()
        if (!_state.value.alertsEnabled) return
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val (bg, todayMap, history) = withContext(Dispatchers.IO) {
            val bg = reader.perAppBytes(now - 60 * 60 * 1000L, now, backgroundOnly = true)
            val todayMap = reader.perAppBytes(NetUsageCore.startMillis(today, zone), now)
            val history = (1..14).map { d ->
                reader.perAppBytes(NetUsageCore.startMillis(today.minusDays(d.toLong()), zone), NetUsageCore.startMillis(today.minusDays(d - 1L), zone))
            }
            refreshSleepers(now)
            Triple(bg, todayMap, history)
        }
        val fresh = mutex.withLock {
            val found = NetAlertsCore.evaluateUsage(bg, todayMap, history, sleepers, _state.value.trusted, now, settings)
            val accepted = accept(found, now)
            withContext(Dispatchers.IO) { publish() }
            accepted
        }
        deliver(fresh)
    }

    private fun accept(found: List<NetAlert>, now: Long): List<NetAlert> {
        val (accepted, last) = NetAlertsCore.throttle(found, lastAt, now, settings)
        lastAt = last
        if (accepted.isNotEmpty()) alerts = (accepted + alerts).take(100)
        return accepted
    }

    private suspend fun deliver(fresh: List<NetAlert>) {
        if (fresh.isEmpty()) return
        withContext(Dispatchers.IO) {
            fresh.forEach { a ->
                val lbl = label(a.uid).first
                NetAlertNotifier.notify(app, a, lbl)
                History.record(app, HistoryKind.NET_ALERT, count = 1, bytes = 0, ok = true, auto = true, note = "$lbl ${a.text}")
            }
            val unseen = _state.value.unseenAlerts + fresh.size
            prefs.edit().putInt("unseen", unseen).apply()
            _state.update { it.copy(unseenAlerts = unseen) }
            save()
        }
    }

    suspend fun save() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (!loaded) return@withContext
                runCatching {
                    log = ContactLog.prune(log, System.currentTimeMillis())
                    writeAtomic(LOG_FILE, ContactLog.encode(log.values))
                    writeAtomic(KNOWN_FILE, NetAlertsCore.encodeKnown(known))
                    writeAtomic(ALERTS_FILE, NetAlertsCore.encodeAlerts(alerts))
                }
            }
        }
    }

    private fun writeAtomic(name: String, text: String) {
        val tmp = file("$name.tmp")
        tmp.writeText(text)
        tmp.renameTo(file(name))
    }

    suspend fun clearLog() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                log = emptyMap()
                file(LOG_FILE).delete()
                publish()
            }
        }
    }

    suspend fun clearAlerts() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                alerts = emptyList()
                file(ALERTS_FILE).delete()
                publish()
            }
        }
        markSeen()
    }

    fun markSeen() {
        prefs.edit().putInt("unseen", 0).apply()
        _state.update { it.copy(unseenAlerts = 0) }
    }

    fun setAlertsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("alerts", enabled).apply()
        _state.update { it.copy(alertsEnabled = enabled) }
    }

    fun setQuiet(uid: Int, on: Boolean) {
        val set = if (on) _state.value.quiet + uid else _state.value.quiet - uid
        writeSet("quiet", set)
        _state.update { it.copy(quiet = set) }
    }

    fun setTrusted(uid: Int, on: Boolean) {
        val set = if (on) _state.value.trusted + uid else _state.value.trusted - uid
        writeSet("trusted", set)
        _state.update { it.copy(trusted = set) }
    }

    fun setShizukuReady(ready: Boolean) = _state.update { it.copy(shizukuReady = ready) }

    fun setRunning(running: Boolean) = _state.update { it.copy(running = running) }

    fun setMonitorUntil(until: Long) = _state.update { it.copy(monitorUntil = until) }

    fun reportError(text: String) = _state.update { it.copy(message = text) }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
