package cz.radek.dekontaminace.net

import cz.radek.dekontaminace.data.formatBytes

enum class AlertKind(val title: String) {
    NEW_OWNER("Nová síť"),
    QUIET("Tichá aplikace komunikuje"),
    SLEEPER("Spáč se probudil"),
    BACKGROUND("Velký přenos na pozadí"),
    VOLUME("Neobvyklý objem dat"),
    PORT("Podezřelý port"),
}

data class NetAlert(val at: Long, val uid: Int, val kind: AlertKind, val text: String, val ownerKey: String? = null)

/** Prahy výstrah. Výchozí hodnoty z návrhu 30. 11., Ráďa je může upravit. */
data class AlertSettings(
    val learnDays: Int = 7,
    val sleeperDays: Int = 14,
    val backgroundBytes: Long = 50_000_000L,
    val volumeFactor: Double = 5.0,
    val volumeMinBytes: Long = 50_000_000L,
    val minGapMs: Long = 60 * 60 * 1000L,
)

/** Aplikace, se kterými sítěmi už mluvila; od [firstSeen] běží učící doba. */
data class KnownApp(val firstSeen: Long, val owners: Set<String>)

/** Spojení ze snímku i s dohledaným vlastníkem sítě. */
data class Seen(val uid: Int, val ip: String, val port: Int, val proto: Proto, val asn: Int, val owner: String, val local: Boolean)

object NetAlertsCore {

    /** Systémové uid (pod 10000) vlastní Android, ty se u většiny pravidel nehlídají. */
    const val FIRST_APP_UID = 10_000
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** Porty, kam slušná aplikace v telefonu obvykle nemá co lézt (vzdálená správa, staré protokoly, Tor, IRC). */
    val SUSPICIOUS_PORTS: Map<Int, String> = mapOf(
        22 to "SSH", 23 to "Telnet", 25 to "SMTP", 135 to "Windows RPC", 139 to "NetBIOS", 445 to "SMB",
        1080 to "SOCKS proxy", 3389 to "vzdálená plocha", 4444 to "zadní vrátka", 5555 to "ADB",
        6667 to "IRC", 6697 to "IRC", 9050 to "Tor", 9150 to "Tor",
    )

    fun ownerKey(s: Seen): String = if (s.asn > 0) "AS${s.asn}" else s.owner

    private fun where(s: Seen): String = "${s.owner} (${s.ip}, ${ContactsCore.portMeaning(s.port, s.proto) ?: "port ${s.port}"})"

    /**
     * Pravidla ze snímku spojení: nová síť, tichá aplikace, spáč, podezřelý port.
     * Vrací výstrahy a aktualizované známé sítě (učí se i u důvěryhodných aplikací).
     */
    fun evaluateSnapshot(
        seen: List<Seen>,
        known: Map<Int, KnownApp>,
        quiet: Set<Int>,
        trusted: Set<Int>,
        sleepers: Set<Int>,
        now: Long,
        s: AlertSettings = AlertSettings(),
    ): Pair<List<NetAlert>, Map<Int, KnownApp>> {
        val out = ArrayList<NetAlert>()
        val k = HashMap(known)
        for ((uid, list) in seen.filter { !it.local && it.uid >= FIRST_APP_UID }.groupBy { it.uid }) {
            val byKey = LinkedHashMap<String, Seen>()
            list.forEach { byKey.putIfAbsent(ownerKey(it), it) }
            val app = k[uid]
            if (app == null) {
                k[uid] = KnownApp(now, byKey.keys.toSet())
            } else {
                val fresh = byKey.keys - app.owners
                if (fresh.isNotEmpty()) {
                    if (now - app.firstSeen >= s.learnDays * DAY_MS && uid !in trusted) {
                        fresh.forEach { key -> out += NetAlert(now, uid, AlertKind.NEW_OWNER, "poprvé mluví se sítí ${where(byKey.getValue(key))}", key) }
                    }
                    k[uid] = app.copy(owners = app.owners + fresh)
                }
            }
            if (uid in trusted) continue
            val first = list.first()
            if (uid in quiet) out += NetAlert(now, uid, AlertKind.QUIET, "je označená jako tichá, a přesto mluví se sítí ${where(first)}")
            if (uid in sleepers) out += NetAlert(now, uid, AlertKind.SLEEPER, "neotevřel jsi ji přes ${s.sleeperDays} dní, a přesto mluví se sítí ${where(first)}")
        }
        seen.filter { !it.local && it.port in SUSPICIOUS_PORTS && it.uid !in trusted }
            .distinctBy { it.uid to it.port }
            .forEach { out += NetAlert(now, it.uid, AlertKind.PORT, "spojení na port ${it.port} (${SUSPICIOUS_PORTS[it.port]}) se sítí ${it.owner} (${it.ip})") }
        return out to k
    }

    /**
     * Pravidla ze statistik přenosů (běží i na pozadí): velký přenos na pozadí, spáč s provozem, neobvyklý objem.
     * [history] jsou denní součty za předchozí dny (nejnovější první).
     */
    fun evaluateUsage(
        backgroundHour: Map<Int, Long>,
        today: Map<Int, Long>,
        history: List<Map<Int, Long>>,
        sleepers: Set<Int>,
        trusted: Set<Int>,
        now: Long,
        s: AlertSettings = AlertSettings(),
    ): List<NetAlert> {
        val out = ArrayList<NetAlert>()
        for ((uid, bytes) in backgroundHour) {
            if (uid < FIRST_APP_UID || uid in trusted) continue
            if (bytes >= s.backgroundBytes) out += NetAlert(now, uid, AlertKind.BACKGROUND, "na pozadí přenesla ${formatBytes(bytes)} za poslední hodinu")
            if (uid in sleepers && bytes >= 1_000_000L) {
                out += NetAlert(now, uid, AlertKind.SLEEPER, "neotevřel jsi ji přes ${s.sleeperDays} dní, a za poslední hodinu přenesla ${formatBytes(bytes)}")
            }
        }
        for ((uid, bytes) in today) {
            if (uid < FIRST_APP_UID || uid in trusted || bytes < s.volumeMinBytes) continue
            val days = history.map { it[uid] ?: 0L }.filter { it > 0 }
            if (days.size < 3) continue
            val usual = median(days)
            if (bytes > usual * s.volumeFactor) {
                out += NetAlert(now, uid, AlertKind.VOLUME, "dnes přenesla ${formatBytes(bytes)}, obvykle kolem ${formatBytes(usual)} denně")
            }
        }
        return out
    }

    fun median(values: List<Long>): Long {
        if (values.isEmpty()) return 0
        val v = values.sorted()
        return if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2
    }

    /** Nejvýš jedna výstraha daného druhu za aplikaci a [AlertSettings.minGapMs]. */
    fun throttle(alerts: List<NetAlert>, lastAt: Map<String, Long>, now: Long, s: AlertSettings = AlertSettings()): Pair<List<NetAlert>, Map<String, Long>> {
        val last = HashMap(lastAt)
        val out = ArrayList<NetAlert>()
        for (a in alerts) {
            val key = "${a.uid}|${a.kind.name}"
            val prev = last[key]
            if (prev != null && now - prev < s.minGapMs) continue
            last[key] = now
            out += a
        }
        last.entries.removeAll { now - it.value > DAY_MS }
        return out to last
    }

    fun encodeKnown(known: Map<Int, KnownApp>): String = buildString {
        known.forEach { (uid, a) -> append(uid).append('\t').append(a.firstSeen).append('\t').append(a.owners.joinToString("|")).append('\n') }
    }

    fun decodeKnown(text: String): Map<Int, KnownApp> {
        val out = HashMap<Int, KnownApp>()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            if (f.size != 3) continue
            val uid = f[0].toIntOrNull() ?: continue
            val first = f[1].toLongOrNull() ?: continue
            out[uid] = KnownApp(first, f[2].split('|').filter { it.isNotBlank() }.toSet())
        }
        return out
    }

    fun encodeAlerts(alerts: List<NetAlert>): String = buildString {
        alerts.forEach {
            append(it.at).append('\t').append(it.uid).append('\t').append(it.kind.name).append('\t')
                .append(it.ownerKey ?: "-").append('\t').append(it.text.replace('\t', ' ').replace('\n', ' ')).append('\n')
        }
    }

    fun decodeAlerts(text: String): List<NetAlert> = text.lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size != 5) return@mapNotNull null
        runCatching { NetAlert(f[0].toLong(), f[1].toInt(), AlertKind.valueOf(f[2]), f[4], f[3].takeIf { it != "-" }) }.getOrNull()
    }.toList()
}
