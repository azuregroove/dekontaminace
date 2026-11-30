package cz.radek.dekontaminace.net

import java.nio.ByteBuffer

data class AsnInfo(val asn: Int, val name: String)

/**
 * Offline databáze vlastníků sítí (origin-asn ze sapics/ip-location-db, PDDL).
 * Formát „ASN2“ (big-endian): hlavička, IPv4 úseky (start, konec, index), IPv6 úseky podle horních 64 bitů,
 * čísla AS, posuny jmen a blok jmen v UTF-8. Úseky se nepřekrývají, hledá se půlením.
 */
class AsnDb(private val buf: ByteBuffer) {

    private val nAsn: Int
    private val n4: Int
    private val n6: Int
    private val off4 = 16
    private val off6: Int
    private val offAsn: Int
    private val offNameIdx: Int
    private val offNames: Int

    init {
        require(buf.get(0) == 'A'.code.toByte() && buf.get(3) == '2'.code.toByte()) { "Neznámý formát databáze sítí" }
        nAsn = buf.getInt(4)
        n4 = buf.getInt(8)
        n6 = buf.getInt(12)
        off6 = off4 + n4 * 12
        offAsn = off6 + n6 * 20
        offNameIdx = offAsn + nAsn * 4
        offNames = offNameIdx + (nAsn + 1) * 4
    }

    fun lookup(ip: Ip): AsnInfo? {
        if (ip.isLocal) return null
        val idx = if (ip.isV4) find4(ip.v4) else find6(ip.v6High)
        return if (idx < 0) null else info(idx)
    }

    private fun find4(x: Long): Int {
        var lo = 0
        var hi = n4 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = off4 + mid * 12
            val start = buf.getInt(p).toLong() and 0xFFFFFFFFL
            val end = buf.getInt(p + 4).toLong() and 0xFFFFFFFFL
            when {
                x < start -> hi = mid - 1
                x > end -> lo = mid + 1
                else -> return buf.getInt(p + 8)
            }
        }
        return -1
    }

    private fun find6(x: Long): Int {
        var lo = 0
        var hi = n6 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = off6 + mid * 20
            val start = buf.getLong(p)
            val end = buf.getLong(p + 8)
            when {
                java.lang.Long.compareUnsigned(x, start) < 0 -> hi = mid - 1
                java.lang.Long.compareUnsigned(x, end) > 0 -> lo = mid + 1
                else -> return buf.getInt(p + 16)
            }
        }
        return -1
    }

    private fun info(idx: Int): AsnInfo {
        val asn = buf.getInt(offAsn + idx * 4)
        val s = buf.getInt(offNameIdx + idx * 4)
        val e = buf.getInt(offNameIdx + (idx + 1) * 4)
        val bytes = ByteArray(e - s)
        for (i in bytes.indices) bytes[i] = buf.get(offNames + s + i)
        return AsnInfo(asn, String(bytes, Charsets.UTF_8))
    }
}
