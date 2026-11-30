package cz.radek.dekontaminace.net

/** IP adresa jako 4 nebo 16 bajtů. IPv4 mapované do IPv6 (::ffff:a.b.c.d) se převádí na IPv4. */
class Ip(val bytes: ByteArray) {

    val isV4: Boolean get() = bytes.size == 4

    /** IPv4 jako číslo bez znaménka. */
    val v4: Long get() = bytes.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }

    /** Horních 64 bitů IPv6, podle nich se hledá vlastník sítě. */
    val v6High: Long get() = (0 until 8).fold(0L) { acc, i -> (acc shl 8) or (bytes[i].toLong() and 0xFF) }

    val isAny: Boolean get() = bytes.all { it == 0.toByte() }

    /** Místní síť, smyčka a link-local: tam se vlastník sítě nehledá. */
    val isLocal: Boolean
        get() {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return if (isV4) {
                b0 == 10 || b0 == 127 || (b0 == 172 && b1 in 16..31) || (b0 == 192 && b1 == 168) ||
                    (b0 == 169 && b1 == 254) || (b0 == 100 && b1 in 64..127)
            } else {
                isAny || (bytes.take(15).all { it == 0.toByte() } && bytes[15] == 1.toByte()) ||
                    (b0 == 0xFE && (b1 and 0xC0) == 0x80) || (b0 and 0xFE) == 0xFC
            }
        }

    override fun equals(other: Any?) = other is Ip && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()

    override fun toString(): String = if (isV4) {
        bytes.joinToString(".") { (it.toInt() and 0xFF).toString() }
    } else {
        // Zkrácený zápis: nejdelší běh nulových skupin nahradí „::“.
        val groups = (0 until 8).map { ((bytes[2 * it].toInt() and 0xFF) shl 8) or (bytes[2 * it + 1].toInt() and 0xFF) }
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (groups[i] == 0) {
                var j = i
                while (j < 8 && groups[j] == 0) j++
                if (j - i > bestLen && j - i >= 2) { bestStart = i; bestLen = j - i }
                i = j
            } else i++
        }
        if (bestStart < 0) groups.joinToString(":") { it.toString(16) }
        else groups.subList(0, bestStart).joinToString(":") { it.toString(16) } + "::" +
            groups.subList(bestStart + bestLen, 8).joinToString(":") { it.toString(16) }
    }

    companion object {
        /** Číselný zápis, jak ho vrací toString (deník kontaktů). Jména se nepřekládají, DNS se nevolá. */
        fun parseLiteral(text: String): Ip? {
            if (':' !in text) {
                val parts = text.split('.')
                if (parts.size != 4) return null
                val b = ByteArray(4)
                for (i in 0 until 4) b[i] = (parts[i].toIntOrNull()?.takeIf { it in 0..255 } ?: return null).toByte()
                return Ip(b)
            }
            if (!text.all { it.isLetterOrDigit() || it == ':' || it == '.' }) return null
            return runCatching { Ip(java.net.InetAddress.getByName(text).address).normalized() }.getOrNull()
        }

        /**
         * Adresa z /proc/net: hex, každé 32bitové slovo v pořadí bajtů procesoru (little-endian).
         * „BC00A8C0“ = 192.168.0.188.
         */
        fun fromProcHex(hex: String): Ip? {
            if (hex.length != 8 && hex.length != 32) return null
            val out = ByteArray(hex.length / 2)
            for (w in 0 until hex.length / 8) {
                for (k in 0 until 4) {
                    val pos = w * 8 + (3 - k) * 2
                    out[w * 4 + k] = hex.substring(pos, pos + 2).toIntOrNull(16)?.toByte() ?: return null
                }
            }
            return Ip(out).normalized()
        }
    }

    fun normalized(): Ip {
        if (bytes.size == 16 && bytes.take(10).all { it == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
        ) return Ip(bytes.copyOfRange(12, 16))
        return this
    }
}

enum class Proto(val label: String) { TCP("TCP"), UDP("UDP") }

/** Jedno otevřené spojení ze snímku /proc/net. */
data class Conn(val uid: Int, val proto: Proto, val remote: Ip, val remotePort: Int, val localPort: Int, val state: Int)

object ContactsCore {

    /** Příkaz pro Shizuku: všechny čtyři tabulky najednou, každá s hlavičkou „## jméno“. */
    const val SNAPSHOT_COMMAND = "for f in tcp tcp6 udp udp6; do echo \"## \$f\"; cat /proc/net/\$f 2>/dev/null; done"

    private const val TCP_LISTEN = 0x0A

    fun parseSnapshot(text: String): List<Conn> {
        val out = ArrayList<Conn>()
        var proto: Proto? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("## ")) {
                proto = if (line.removePrefix("## ").startsWith("tcp")) Proto.TCP else Proto.UDP
                continue
            }
            val p = proto ?: continue
            parseLine(line, p)?.let { out += it }
        }
        return out
    }

    /** Řádek tabulky: „sl local rem st tx:rx tr:when retr uid timeout inode …“. Hlavička a naslouchající sokety se vynechají. */
    fun parseLine(line: String, proto: Proto): Conn? {
        val f = line.split(Regex("\\s+"))
        if (f.size < 8 || !f[0].endsWith(":")) return null
        val local = f[1].split(":")
        val rem = f[2].split(":")
        if (local.size != 2 || rem.size != 2) return null
        val remote = Ip.fromProcHex(rem[0]) ?: return null
        val remotePort = rem[1].toIntOrNull(16) ?: return null
        val localPort = local[1].toIntOrNull(16) ?: return null
        val state = f[3].toIntOrNull(16) ?: return null
        val uid = f[7].toIntOrNull() ?: return null
        if (remote.isAny || remotePort == 0) return null
        if (proto == Proto.TCP && state == TCP_LISTEN) return null
        return Conn(uid, proto, remote, remotePort, localPort, state)
    }

    fun tcpState(state: Int): String = when (state) {
        0x01 -> "spojeno"
        0x02 -> "navazuje"
        0x03 -> "přijímá"
        0x04, 0x05, 0x0B -> "ukončuje"
        0x06 -> "doznívá"
        0x07 -> "zavřeno"
        0x08 -> "čeká na zavření"
        0x09 -> "posílá konec"
        else -> "stav $state"
    }

    /** K čemu port obvykle slouží; neznámý vrací null. */
    fun portMeaning(port: Int, proto: Proto): String? = when (port) {
        443 -> if (proto == Proto.UDP) "web (QUIC)" else "web"
        80 -> "web bez šifrování"
        853 -> "DNS šifrované"
        53 -> "DNS"
        5228, 5229, 5230 -> "Google push"
        5222, 5223 -> "chat"
        3478, 3479, 19302, 19303, 19304, 19305 -> "hovory"
        123 -> "čas"
        993 -> "pošta (IMAP)"
        465, 587 -> "pošta (odesílání)"
        8883, 1883 -> "MQTT"
        22 -> "SSH"
        23 -> "Telnet"
        25 -> "pošta (SMTP)"
        else -> null
    }
}
