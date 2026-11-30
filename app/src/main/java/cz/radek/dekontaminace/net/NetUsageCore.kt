package cz.radek.dekontaminace.net

import java.time.LocalDate
import java.time.ZoneId

enum class NetKind { WIFI, MOBILE }

enum class NetFilter(val label: String) { ALL("Vše"), WIFI("Wi-Fi"), MOBILE("Data") }

enum class NetPeriod(val label: String) { TODAY("Dnes"), WEEK("7 dní"), CYCLE("Období") }

/** Jeden řádek ze statistik Androidu: aplikace (uid), síť a přenesené bajty. */
data class RawBucket(val uid: Int, val kind: NetKind, val rx: Long, val tx: Long)

data class Traffic(val rx: Long = 0, val tx: Long = 0) {
    val total: Long get() = rx + tx
    operator fun plus(other: Traffic) = Traffic(rx + other.rx, tx + other.tx)
}

data class UidUsage(val uid: Int, val wifi: Traffic, val mobile: Traffic) {
    val total: Long get() = wifi.total + mobile.total

    fun of(filter: NetFilter): Long = when (filter) {
        NetFilter.ALL -> total
        NetFilter.WIFI -> wifi.total
        NetFilter.MOBILE -> mobile.total
    }
}

data class DayTraffic(val day: LocalDate, val wifi: Long, val mobile: Long) {
    val total: Long get() = wifi + mobile
}

object NetUsageCore {

    /**
     * Android vrací pro jednu aplikaci víc řádků (popředí a pozadí, roaming, měřená síť),
     * proto je sčítáme podle uid a sítě.
     */
    fun aggregate(buckets: Iterable<RawBucket>): List<UidUsage> {
        val wifi = HashMap<Int, Traffic>()
        val mobile = HashMap<Int, Traffic>()
        for (b in buckets) {
            val t = Traffic(b.rx.coerceAtLeast(0), b.tx.coerceAtLeast(0))
            if (t.total == 0L) continue
            val map = if (b.kind == NetKind.WIFI) wifi else mobile
            map[b.uid] = (map[b.uid] ?: Traffic()) + t
        }
        return (wifi.keys + mobile.keys)
            .map { UidUsage(it, wifi[it] ?: Traffic(), mobile[it] ?: Traffic()) }
            .sortedByDescending { it.total }
    }

    fun <T> ranked(items: List<T>, filter: NetFilter, usage: (T) -> UidUsage): List<T> =
        items.filter { usage(it).of(filter) > 0 }.sortedByDescending { usage(it).of(filter) }

    /** Začátek fakturačního období: poslední den [cycleDay] (1 až 28) včetně dneška. */
    fun cycleStart(today: LocalDate, cycleDay: Int): LocalDate {
        val inThisMonth = today.withDayOfMonth(cycleDay.coerceIn(1, 28))
        return if (!inThisMonth.isAfter(today)) inThisMonth else inThisMonth.minusMonths(1)
    }

    fun cycleEnd(today: LocalDate, cycleDay: Int): LocalDate = cycleStart(today, cycleDay).plusMonths(1)

    fun periodStart(period: NetPeriod, today: LocalDate, cycleDay: Int): LocalDate = when (period) {
        NetPeriod.TODAY -> today
        NetPeriod.WEEK -> today.minusDays(6)
        NetPeriod.CYCLE -> cycleStart(today, cycleDay)
    }

    /** Dny pro graf. U „Dnes“ ukazujeme celý týden, aby bylo s čím srovnávat. */
    fun chartDays(period: NetPeriod, today: LocalDate, cycleDay: Int): List<LocalDate> {
        val from = if (period == NetPeriod.TODAY) today.minusDays(6) else periodStart(period, today, cycleDay)
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
    }

    fun startMillis(day: LocalDate, zone: ZoneId): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Podíl vyčerpaného limitu (může být nad 1), bez limitu null. */
    fun limitFraction(used: Long, limit: Long): Float? = if (limit <= 0) null else used.toFloat() / limit
}
