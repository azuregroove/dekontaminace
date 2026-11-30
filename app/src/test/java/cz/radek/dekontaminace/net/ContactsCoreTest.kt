package cz.radek.dekontaminace.net

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsCoreTest {

    // Skutečné řádky z Ráďova Pixelu (adb 30. 11.).
    private val snapshot = """
        ## tcp
          sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
           0: BC00A8C0:83DC 281EF09D:01BB 02 00000001:00000000 01:000000C3 00000001 10300        0 436346 2 0000000000000000 200 0 0 1 7
           2: BC00A8C0:88C4 0E0E8C5E:0355 01 00000000:00000000 02:0000019D 00000000  1051        0 434701 2 0000000000000000 22 4 32 10 -1
        ## tcp6
          sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
           0: 0000000000000000FFFF0000BC00A8C0:FC94 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000 10148        0 80484 1 0000000000000000 100 0 0 10 0
           3: 0000000000000000FFFF0000BC00A8C0:EA32 0000000000000000FFFF0000789CFB8E:01BB 01 00000000:00000000 00:00000000 00000000 10148        0 439991 1 0000000000000000 21 5 29 10 -1
        ## udp
          sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode ref pointer drops
           16: BC00A8C0:C05A 0474D9AC:01BB 01 00000000:00000000 00:00000000 00000000 10148        0 440074 2 0000000000000000 0
         1047: 00000000:B461 00000000:0000 07 00000000:00000000 00:00000000 00000000 10295        0 429037 2 0000000000000000 0
        ## udp6
    """.trimIndent()

    @Test
    fun parsesSnapshotSkippingListenersAndUnconnected() {
        val c = ContactsCore.parseSnapshot(snapshot)
        assertEquals(4, c.size)
        assertEquals(Conn(10300, Proto.TCP, Ip.fromProcHex("281EF09D")!!, 443, 0x83DC, 2), c[0])
        assertEquals("157.240.30.40", c[0].remote.toString())
        assertEquals("94.140.14.14", c[1].remote.toString())
        assertEquals(853, c[1].remotePort)
        assertEquals(1051, c[1].uid)
        // IPv4 mapované v tcp6 se převede na obyčejnou IPv4.
        assertEquals("142.251.156.120", c[2].remote.toString())
        assertTrue(c[2].remote.isV4)
        assertEquals(Proto.UDP, c[3].proto)
        assertEquals("172.217.116.4", c[3].remote.toString())
    }

    @Test
    fun ipv6FormattingAndLocalDetection() {
        // 2001:db8::1 v pořadí slov z /proc/net
        val ip = Ip.fromProcHex("B80D0120000000000000000001000000")!!
        assertEquals("2001:db8::1", ip.toString())
        assertTrue(!ip.isLocal)
        assertTrue(Ip.fromProcHex("BC00A8C0")!!.isLocal)
        assertTrue(Ip.fromProcHex("0100007F")!!.isLocal) // 127.0.0.1
        assertTrue(Ip.fromProcHex("000080FE000000000000000001000000")!!.isLocal) // fe80::1
        assertNull(Ip.fromProcHex("XYZ"))
    }

    @Test
    fun portMeanings() {
        assertEquals("web (QUIC)", ContactsCore.portMeaning(443, Proto.UDP))
        assertEquals("web", ContactsCore.portMeaning(443, Proto.TCP))
        assertEquals("DNS šifrované", ContactsCore.portMeaning(853, Proto.TCP))
        assertNull(ContactsCore.portMeaning(31337, Proto.TCP))
    }

    private fun tinyDb(): AsnDb {
        // Dva IPv4 úseky, jeden IPv6, dvě AS.
        val names = listOf("Google LLC", "Telegram Messenger Inc").map { it.toByteArray(Charsets.UTF_8) }
        val size = 16 + 2 * 12 + 1 * 20 + 2 * 4 + 3 * 4 + names.sumOf { it.size }
        val b = ByteBuffer.allocate(size)
        b.put("ASN2".toByteArray()); b.putInt(2); b.putInt(2); b.putInt(1)
        b.putInt(0x8EFB0000.toInt()); b.putInt(0x8EFBFFFF.toInt()); b.putInt(0) // 142.251.0.0/16
        b.putInt(0x959AA000.toInt()); b.putInt(0x959AAFFF.toInt()); b.putInt(1) // 149.154.160.0/20
        b.putLong(0x2001486000000000L); b.putLong(0x20014860FFFFFFFFL); b.putInt(0)
        b.putInt(15169); b.putInt(62041)
        b.putInt(0); b.putInt(names[0].size); b.putInt(names[0].size + names[1].size)
        names.forEach { b.put(it) }
        return AsnDb(b)
    }

    @Test
    fun asnLookupV4V6AndMisses() {
        val db = tinyDb()
        assertEquals(AsnInfo(15169, "Google LLC"), db.lookup(Ip.fromProcHex("789CFB8E")!!))
        assertEquals(AsnInfo(62041, "Telegram Messenger Inc"), db.lookup(Ip.fromProcHex("5CA79A95")!!))
        assertNull(db.lookup(Ip.fromProcHex("0E0E8C5E")!!)) // 94.140.14.14 v malé databázi není
        assertNull(db.lookup(Ip.fromProcHex("BC00A8C0")!!)) // místní síť se nehledá
        // 2001:4860::8888 (Google DNS)
        assertEquals(15169, db.lookup(Ip.fromProcHex("60480120000000000000000088880000")!!)?.asn)
    }

    @Test
    fun logMergesPrunesAndRoundTrips() {
        val db = tinyDb()
        val conns = ContactsCore.parseSnapshot(snapshot)
        var log = ContactLog.merge(emptyMap(), conns, 1_000L, db::lookup)
        log = ContactLog.merge(log, conns.take(1), 2_000L, db::lookup)
        assertEquals(4, log.size)
        val meta = log.values.single { it.uid == 10300 }
        assertEquals(2, meta.hits)
        assertEquals(1_000L, meta.first)
        assertEquals(2_000L, meta.last)
        assertEquals(ContactLog.UNKNOWN_OWNER, meta.owner) // 157.240.x v malé databázi není
        assertEquals("Google LLC", log.values.single { it.ip == "142.251.156.120" }.owner)

        val back = ContactLog.decode(ContactLog.encode(log.values) + "rozbitý řádek\n")
        assertEquals(log, back)

        val pruned = ContactLog.prune(log, now = 1_000L + ContactLog.RETENTION_MS + 500L)
        assertEquals(listOf(10300), pruned.values.map { it.uid })
        assertEquals(1, ContactLog.prune(log, now = 2_000L, max = 1).size)

        // Neznámý vlastník se po načtení databáze dohledá.
        val unknown = log.mapValues { (_, e) -> if (e.ip == "142.251.156.120") e.copy(asn = 0, owner = ContactLog.UNKNOWN_OWNER) else e }
        assertEquals("Google LLC", ContactLog.reresolve(unknown, db::lookup).values.single { it.ip == "142.251.156.120" }.owner)
        assertEquals("Google LLC", ContactLog.merge(unknown, conns, 3_000L, db::lookup).values.single { it.ip == "142.251.156.120" }.owner)
        assertEquals("2001:4860::8888", Ip.parseLiteral("2001:4860::8888").toString())
        assertEquals("142.251.156.120", Ip.parseLiteral("142.251.156.120").toString())
        assertNull(Ip.parseLiteral("google.com"))

        val sum = ContactLog.summarize(log.values)
        assertEquals(10300, sum.first().uid)
        assertEquals(listOf(443), sum.single { it.uid == 10148 }.owners.flatMap { it.ports }.distinct())
    }
}
