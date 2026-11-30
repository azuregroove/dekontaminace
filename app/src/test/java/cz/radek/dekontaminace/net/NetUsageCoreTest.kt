package cz.radek.dekontaminace.net

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetUsageCoreTest {

    @Test
    fun aggregateSumsRowsPerAppAndNetwork() {
        val list = NetUsageCore.aggregate(
            listOf(
                RawBucket(10100, NetKind.WIFI, 100, 10),
                RawBucket(10100, NetKind.WIFI, 50, 5), // stejná aplikace, jiný stav (pozadí)
                RawBucket(10100, NetKind.MOBILE, 20, 2),
                RawBucket(10200, NetKind.MOBILE, 1000, 0),
                RawBucket(10300, NetKind.WIFI, 0, 0),
            ),
        )
        assertEquals(listOf(10200, 10100), list.map { it.uid })
        val a = list[1]
        assertEquals(Traffic(150, 15), a.wifi)
        assertEquals(Traffic(20, 2), a.mobile)
        assertEquals(187L, a.total)
    }

    @Test
    fun negativeCountersAreIgnored() {
        val list = NetUsageCore.aggregate(listOf(RawBucket(1, NetKind.WIFI, -5, 7)))
        assertEquals(Traffic(0, 7), list.single().wifi)
    }

    @Test
    fun rankedFollowsFilter() {
        val a = UidUsage(1, Traffic(500, 0), Traffic(10, 0))
        val b = UidUsage(2, Traffic(100, 0), Traffic(300, 0))
        val c = UidUsage(3, Traffic(50, 0), Traffic())
        val items = listOf(a, b, c)
        assertEquals(listOf(1, 2, 3), NetUsageCore.ranked(items, NetFilter.ALL) { it }.map { it.uid })
        assertEquals(listOf(2, 1), NetUsageCore.ranked(items, NetFilter.MOBILE) { it }.map { it.uid })
        assertEquals(listOf(1, 2, 3), NetUsageCore.ranked(items, NetFilter.WIFI) { it }.map { it.uid })
    }

    @Test
    fun cycleStartHandlesMonthAndYearBoundary() {
        assertEquals(LocalDate.of(2026, 11, 15), NetUsageCore.cycleStart(LocalDate.of(2026, 11, 30), 15))
        assertEquals(LocalDate.of(2026, 11, 15), NetUsageCore.cycleStart(LocalDate.of(2026, 11, 15), 15))
        assertEquals(LocalDate.of(2026, 10, 15), NetUsageCore.cycleStart(LocalDate.of(2026, 11, 14), 15))
        assertEquals(LocalDate.of(2025, 12, 20), NetUsageCore.cycleStart(LocalDate.of(2026, 1, 5), 20))
        assertEquals(LocalDate.of(2026, 1, 1), NetUsageCore.cycleStart(LocalDate.of(2026, 1, 1), 1))
        assertEquals(LocalDate.of(2026, 2, 28), NetUsageCore.cycleStart(LocalDate.of(2026, 3, 1), 31)) // omezeno na 28
        assertEquals(LocalDate.of(2026, 12, 15), NetUsageCore.cycleEnd(LocalDate.of(2026, 11, 30), 15))
    }

    @Test
    fun chartDaysCoverPeriodUpToToday() {
        val today = LocalDate.of(2026, 11, 30)
        val todayDays = NetUsageCore.chartDays(NetPeriod.TODAY, today, 1)
        assertEquals(7, todayDays.size)
        assertEquals(today, todayDays.last())
        assertEquals(7, NetUsageCore.chartDays(NetPeriod.WEEK, today, 1).size)
        val cycle = NetUsageCore.chartDays(NetPeriod.CYCLE, today, 15)
        assertEquals(LocalDate.of(2026, 11, 15), cycle.first())
        assertEquals(16, cycle.size)
        assertEquals(3, NetUsageCore.chartDays(NetPeriod.CYCLE, today, 28).size)
    }

    @Test
    fun limitFraction() {
        assertNull(NetUsageCore.limitFraction(5, 0))
        assertEquals(0.5f, NetUsageCore.limitFraction(5, 10)!!, 0.0001f)
        assertEquals(1.5f, NetUsageCore.limitFraction(15, 10)!!, 0.0001f)
    }
}
