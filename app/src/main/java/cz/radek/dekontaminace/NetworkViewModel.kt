package cz.radek.dekontaminace

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.radek.dekontaminace.data.StorageRepository
import cz.radek.dekontaminace.net.AppUsage
import cz.radek.dekontaminace.net.DayTraffic
import cz.radek.dekontaminace.net.NetFilter
import cz.radek.dekontaminace.net.NetPeriod
import cz.radek.dekontaminace.net.NetPrefs
import cz.radek.dekontaminace.net.NetUsageCore
import cz.radek.dekontaminace.net.NetUsageReader
import cz.radek.dekontaminace.net.Traffic
import cz.radek.dekontaminace.shizuku.ShizukuBridge
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NetState(
    val usageAccess: Boolean = true,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val period: NetPeriod = NetPeriod.CYCLE,
    val filter: NetFilter = NetFilter.ALL,
    val apps: List<AppUsage> = emptyList(),
    val wifi: Traffic = Traffic(),
    val mobile: Traffic = Traffic(),
    val days: List<DayTraffic> = emptyList(),
    val periodFrom: LocalDate? = null,
    val cycleDay: Int = 1,
    val cycleFrom: LocalDate? = null,
    val cycleEnd: LocalDate? = null,
    /** Mobilní data za celé fakturační období, ať je zvolené období jakékoli (kvůli limitu). */
    val cycleMobile: Long = 0,
    val limitBytes: Long = 0,
    val liveRx: Long? = null,
    val liveTx: Long? = null,
    val message: String? = null,
)

private data class Loaded(
    val apps: List<AppUsage>,
    val wifi: Traffic,
    val mobile: Traffic,
    val days: List<DayTraffic>,
    val from: LocalDate,
    val cycleFrom: LocalDate,
    val cycleEnd: LocalDate,
    val cycleMobile: Long,
)

class NetworkViewModel(app: Application) : AndroidViewModel(app) {

    private val reader = NetUsageReader(app)
    private val prefs = NetPrefs(app)
    private val storage = StorageRepository(app)
    private val labels = ConcurrentHashMap<Int, Pair<String, String?>>()
    private var loadJob: Job? = null

    private val _state = MutableStateFlow(
        NetState(period = prefs.period, filter = prefs.filter, cycleDay = prefs.cycleDay, limitBytes = prefs.limitBytes),
    )
    val state: StateFlow<NetState> = _state.asStateFlow()

    /** Po návratu z Nastavení: když přibyl přístup, rovnou načteme. */
    fun onResume() {
        val st = _state.value
        val has = storage.hasUsageAccess()
        if (has && !st.usageAccess) refresh() else _state.update { it.copy(usageAccess = has) }
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val has = withContext(Dispatchers.IO) { storage.hasUsageAccess() }
            _state.update { it.copy(usageAccess = has) }
            if (!has) return@launch
            _state.update { it.copy(loading = true) }
            val st = _state.value
            try {
                val r = withContext(Dispatchers.IO) { load(st.period, st.cycleDay) }
                _state.update {
                    it.copy(
                        loading = false,
                        loaded = true,
                        apps = r.apps,
                        wifi = r.wifi,
                        mobile = r.mobile,
                        days = r.days,
                        periodFrom = r.from,
                        cycleFrom = r.cycleFrom,
                        cycleEnd = r.cycleEnd,
                        cycleMobile = r.cycleMobile,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, message = "Senzory spojení selhaly: ${e.message}") }
            }
        }
    }

    private fun load(period: NetPeriod, cycleDay: Int): Loaded {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val now = System.currentTimeMillis()
        val from = NetUsageCore.periodStart(period, today, cycleDay)
        val fromMs = NetUsageCore.startMillis(from, zone)

        val apps = reader.perApp(fromMs, now).map { u ->
            val (label, detail) = labels.getOrPut(u.uid) { reader.label(u.uid) }
            AppUsage(u.uid, label, detail, u)
        }
        val (wifi, mobile) = reader.device(fromMs, now)
        val days = NetUsageCore.chartDays(period, today, cycleDay).map { d ->
            val s = NetUsageCore.startMillis(d, zone)
            val e = minOf(NetUsageCore.startMillis(d.plusDays(1), zone), now)
            val (w, m) = reader.device(s, e)
            DayTraffic(d, w.total, m.total)
        }
        val cycleFrom = NetUsageCore.cycleStart(today, cycleDay)
        val cycleMobile = if (period == NetPeriod.CYCLE) mobile.total
        else reader.device(NetUsageCore.startMillis(cycleFrom, zone), now).second.total
        return Loaded(apps, wifi, mobile, days, from, cycleFrom, NetUsageCore.cycleEnd(today, cycleDay), cycleMobile)
    }

    /** Okamžitá rychlost celého telefonu; běží, jen dokud je obrazovka Spojení vidět. */
    suspend fun runLive() {
        var last = reader.totalBytes() ?: return
        var lastAt = SystemClock.elapsedRealtime()
        try {
            while (true) {
                delay(1_000)
                val cur = reader.totalBytes() ?: return
                val at = SystemClock.elapsedRealtime()
                val sec = (at - lastAt).coerceAtLeast(1L) / 1000.0
                _state.update {
                    it.copy(
                        liveRx = ((cur.rx - last.rx).coerceAtLeast(0L) / sec).toLong(),
                        liveTx = ((cur.tx - last.tx).coerceAtLeast(0L) / sec).toLong(),
                    )
                }
                last = cur
                lastAt = at
            }
        } finally {
            _state.update { it.copy(liveRx = null, liveTx = null) }
        }
    }

    fun setPeriod(p: NetPeriod) {
        if (p == _state.value.period) return
        prefs.period = p
        _state.update { it.copy(period = p) }
        refresh()
    }

    fun setFilter(f: NetFilter) {
        prefs.filter = f
        _state.update { it.copy(filter = f) }
    }

    fun shiftCycleDay(delta: Int) {
        val d = (_state.value.cycleDay + delta).coerceIn(1, 28)
        if (d == _state.value.cycleDay) return
        prefs.cycleDay = d
        _state.update { it.copy(cycleDay = d) }
        refresh()
    }

    fun setLimit(bytes: Long) {
        prefs.limitBytes = bytes
        _state.update { it.copy(limitBytes = bytes.coerceAtLeast(0L)) }
    }

    fun grantViaShizuku() {
        viewModelScope.launch {
            val pkg = getApplication<Application>().packageName
            val msg = try {
                val r = ShizukuBridge.exec("appops set $pkg GET_USAGE_STATS allow")
                if (r.ok) null else "Udělení přístupu selhalo (kód ${r.exitCode}): ${r.output.trim()}"
            } catch (e: Exception) {
                "Udělení přístupu selhalo: ${e.message}"
            }
            _state.update { it.copy(message = msg) }
            refresh()
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
