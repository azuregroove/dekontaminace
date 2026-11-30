package cz.radek.dekontaminace.net

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Process
import cz.radek.dekontaminace.data.czPlural

data class AppUsage(val uid: Int, val label: String, val detail: String?, val usage: UidUsage)

/**
 * Čte statistiky přenosů z Androidu. Spotřebu cizích aplikací smí jen s přístupem
 * k údajům o využití (PACKAGE_USAGE_STATS). Všechno volat mimo hlavní vlákno.
 */
class NetUsageReader(context: Context) {

    private val nsm = context.getSystemService(NetworkStatsManager::class.java)
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private val pm = context.packageManager

    // TYPE_WIFI a TYPE_MOBILE jsou zastaralé pro ConnectivityManager, NetworkStatsManager je ale dál chce.
    @Suppress("DEPRECATION")
    private val types = listOf(NetKind.WIFI to ConnectivityManager.TYPE_WIFI, NetKind.MOBILE to ConnectivityManager.TYPE_MOBILE)

    fun perApp(start: Long, end: Long): List<UidUsage> {
        val buckets = ArrayList<RawBucket>()
        for ((kind, type) in types) {
            // subscriberId null = součet všech mobilních sítí (od Androidu 10 jinak číslo SIM nedostaneme).
            val stats = nsm.querySummary(type, null, start, end) ?: continue
            try {
                val b = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(b)
                    buckets += RawBucket(b.uid, kind, b.rxBytes, b.txBytes)
                }
            } finally {
                stats.close()
            }
        }
        return NetUsageCore.aggregate(buckets)
    }

    /** Součet Wi-Fi a mobilních dat po uid; [backgroundOnly] bere jen provoz aplikací mimo popředí. */
    fun perAppBytes(start: Long, end: Long, backgroundOnly: Boolean = false): Map<Int, Long> {
        val out = HashMap<Int, Long>()
        for ((_, type) in types) {
            val stats = nsm.querySummary(type, null, start, end) ?: continue
            try {
                val b = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(b)
                    if (backgroundOnly && b.state != NetworkStats.Bucket.STATE_DEFAULT) continue
                    val bytes = b.rxBytes.coerceAtLeast(0) + b.txBytes.coerceAtLeast(0)
                    out[b.uid] = (out[b.uid] ?: 0L) + bytes
                }
            } finally {
                stats.close()
            }
        }
        return out
    }

    /**
     * Uživatelské aplikace (ne systémové), které jsou nainstalované déle než [days] dní a za tu dobu
     * je nikdo neotevřel. Sdílí-li uid víc balíčků, stačí, když se používá jeden z nich.
     */
    fun sleeperUids(days: Int, now: Long): Set<Int> {
        val dayMs = 24 * 60 * 60 * 1000L
        val cutoff = now - days * dayMs
        val usage = usm.queryAndAggregateUsageStats(now - (days + 30) * dayMs, now)
        val candidates = HashSet<Int>()
        val used = HashSet<Int>()
        for (ai in pm.getInstalledApplications(0)) {
            if (ai.uid < 10_000) continue
            val last = usage[ai.packageName]?.lastTimeUsed ?: 0L
            if (last >= cutoff) {
                used += ai.uid
                continue
            }
            if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            val installed = runCatching { pm.getPackageInfo(ai.packageName, 0).firstInstallTime }.getOrDefault(now)
            if (installed <= cutoff) candidates += ai.uid
        }
        return candidates - used
    }

    /** Celý telefon: Wi-Fi a mobilní data. */
    fun device(start: Long, end: Long): Pair<Traffic, Traffic> {
        val r = types.map { (_, type) ->
            val b: NetworkStats.Bucket? = runCatching { nsm.querySummaryForDevice(type, null, start, end) }.getOrNull()
            if (b == null) Traffic() else Traffic(b.rxBytes.coerceAtLeast(0), b.txBytes.coerceAtLeast(0))
        }
        return r[0] to r[1]
    }

    fun label(uid: Int): Pair<String, String?> {
        special(uid)?.let { return it to null }
        val pkgs = pm.getPackagesForUid(uid)?.toList().orEmpty()
        if (pkgs.isEmpty()) return (pm.getNameForUid(uid) ?: "UID $uid") to null
        val main = runCatching { pm.getApplicationInfo(pkgs.first(), 0).loadLabel(pm).toString() }.getOrDefault(pkgs.first())
        val detail = if (pkgs.size > 1) {
            "sdílí ${pkgs.size} ${czPlural(pkgs.size, "balíček", "balíčky", "balíčků")}"
        } else {
            pkgs.first()
        }
        return main to detail
    }

    private fun special(uid: Int): String? = when (uid) {
        NetworkStats.Bucket.UID_REMOVED -> "Odinstalované aplikace"
        NetworkStats.Bucket.UID_TETHERING -> "Sdílení připojení (hotspot)"
        0 -> "Jádro systému"
        Process.SYSTEM_UID -> "Systém Android"
        1051 -> "Systémové DNS" // AID_DNS
        else -> null
    }

    /** Součet přijatých a odeslaných bajtů celého telefonu od startu, pro okamžitou rychlost. */
    fun totalBytes(): Traffic? {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        return if (rx < 0 || tx < 0) null else Traffic(rx, tx)
    }
}
