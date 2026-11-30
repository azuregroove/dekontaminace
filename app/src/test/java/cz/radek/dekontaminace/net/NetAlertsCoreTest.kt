package cz.radek.dekontaminace.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetAlertsCoreTest {

    private val day = 24 * 60 * 60 * 1000L
    private val t0 = 1_000_000_000_000L

    private fun seen(uid: Int, asn: Int, owner: String, port: Int = 443, ip: String = "1.2.3.4", local: Boolean = false) =
        Seen(uid, ip, port, Proto.TCP, asn, owner, local)

    @Test
    fun newOwnerOnlyAfterLearningAndNotForTrusted() {
        val (a1, k1) = NetAlertsCore.evaluateSnapshot(listOf(seen(10100, 15169, "Google LLC")), emptyMap(), emptySet(), emptySet(), emptySet(), t0)
        assertTrue(a1.isEmpty())
        assertEquals(setOf("AS15169"), k1.getValue(10100).owners)
        // během učící doby se nová síť jen zapamatuje
        val (a2, k2) = NetAlertsCore.evaluateSnapshot(listOf(seen(10100, 32934, "Facebook, Inc.")), k1, emptySet(), emptySet(), emptySet(), t0 + day)
        assertTrue(a2.isEmpty())
        assertEquals(2, k2.getValue(10100).owners.size)
        // po 7 dnech už hlásí
        val (a3, k3) = NetAlertsCore.evaluateSnapshot(listOf(seen(10100, 62041, "Telegram Messenger Inc")), k2, emptySet(), emptySet(), emptySet(), t0 + 8 * day)
        assertEquals(listOf(AlertKind.NEW_OWNER), a3.map { it.kind })
        assertEquals("AS62041", a3.single().ownerKey)
        assertTrue(a3.single().text.contains("Telegram"))
        // důvěryhodná aplikace se jen učí
        val (a4, k4) = NetAlertsCore.evaluateSnapshot(listOf(seen(10100, 13335, "Cloudflare")), k3, emptySet(), setOf(10100), emptySet(), t0 + 9 * day)
        assertTrue(a4.isEmpty())
        assertTrue("AS13335" in k4.getValue(10100).owners)
    }

    @Test
    fun quietSleeperPortAndLocalAndSystem() {
        val list = listOf(
            seen(10200, 15169, "Google LLC"),
            seen(10300, 15169, "Google LLC"),
            seen(10400, 0, ContactLog.UNKNOWN_OWNER, port = 6667),
            seen(10500, 0, ContactLog.LOCAL_OWNER, local = true),
            seen(1000, 15169, "Google LLC"),
        )
        val (a, k) = NetAlertsCore.evaluateSnapshot(list, emptyMap(), setOf(10200, 10500), emptySet(), setOf(10300, 1000), t0)
        assertEquals(setOf(10200 to AlertKind.QUIET, 10300 to AlertKind.SLEEPER, 10400 to AlertKind.PORT), a.map { it.uid to it.kind }.toSet())
        assertTrue(1000 !in k && 10500 !in k)
    }

    @Test
    fun usageRules() {
        val history = List(14) { mapOf(10100 to 10_000_000L, 10200 to 0L) }
        val a = NetAlertsCore.evaluateUsage(
            backgroundHour = mapOf(10100 to 60_000_000L, 10300 to 2_000_000L, 1000 to 900_000_000L),
            today = mapOf(10100 to 80_000_000L, 10200 to 500_000_000L),
            history = history,
            sleepers = setOf(10300),
            trusted = emptySet(),
            now = t0,
        )
        // 10200 nemá historii (všude 0), takže objem nehlásí; systémové uid 1000 se nehlídá
        assertEquals(setOf(10100 to AlertKind.BACKGROUND, 10300 to AlertKind.SLEEPER, 10100 to AlertKind.VOLUME), a.map { it.uid to it.kind }.toSet())
        assertTrue(a.single { it.kind == AlertKind.VOLUME }.text.contains("80,0 MB"))
        assertEquals(15L, NetAlertsCore.median(listOf(10, 20)))
        assertEquals(20L, NetAlertsCore.median(listOf(30, 10, 20)))
    }

    @Test
    fun throttleAndCodecs() {
        val a = NetAlert(t0, 10100, AlertKind.QUIET, "text s\ttabulátorem", null)
        val (o1, l1) = NetAlertsCore.throttle(listOf(a, a.copy(text = "znovu")), emptyMap(), t0)
        assertEquals(1, o1.size)
        val (o2, l2) = NetAlertsCore.throttle(listOf(a), l1, t0 + 30 * 60 * 1000L)
        assertTrue(o2.isEmpty())
        assertEquals(1, NetAlertsCore.throttle(listOf(a), l2, t0 + 61 * 60 * 1000L).first.size)

        val alerts = listOf(a, NetAlert(t0, 10200, AlertKind.NEW_OWNER, "nová", "AS15169"))
        val back = NetAlertsCore.decodeAlerts(NetAlertsCore.encodeAlerts(alerts) + "smetí\n")
        assertEquals("text s tabulátorem", back[0].text)
        assertEquals(alerts[1], back[1])
        val known = mapOf(10100 to KnownApp(t0, setOf("AS15169", ContactLog.UNKNOWN_OWNER)))
        assertEquals(known, NetAlertsCore.decodeKnown(NetAlertsCore.encodeKnown(known)))
    }
}
