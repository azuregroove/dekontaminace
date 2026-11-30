package cz.radek.dekontaminace.net

/** Jeden řádek deníku kontaktů: aplikace mluvila s touto adresou a portem. */
data class ContactEntry(
    val uid: Int,
    val ip: String,
    val port: Int,
    val proto: Proto,
    /** Číslo AS vlastníka sítě, 0 = neznámý nebo místní síť. */
    val asn: Int,
    val owner: String,
    val first: Long,
    val last: Long,
    /** V kolika snímcích bylo spojení vidět. */
    val hits: Int,
) {
    val key: String get() = "$uid|$ip|$port|${proto.name}"
}

object ContactLog {

    const val LOCAL_OWNER = "Místní síť"
    const val UNKNOWN_OWNER = "Neznámá síť"
    const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_ENTRIES = 5000

    fun owner(ip: Ip, lookup: (Ip) -> AsnInfo?): Pair<Int, String> {
        if (ip.isLocal) return 0 to LOCAL_OWNER
        val info = lookup(ip) ?: return 0 to UNKNOWN_OWNER
        return info.asn to info.name
    }

    /** Přidá snímek do deníku. Stejné spojení ve více snímcích jen prodlouží „naposledy“ a zvýší počet. */
    fun merge(
        log: Map<String, ContactEntry>,
        conns: List<Conn>,
        now: Long,
        lookup: (Ip) -> AsnInfo?,
    ): Map<String, ContactEntry> {
        val out = HashMap(log)
        val seen = HashSet<String>()
        for (c in conns) {
            val ip = c.remote.toString()
            val key = "${c.uid}|$ip|${c.remotePort}|${c.proto.name}"
            if (!seen.add(key)) continue
            val old = out[key]
            out[key] = if (old != null && old.owner != UNKNOWN_OWNER) {
                old.copy(last = now, hits = old.hits + 1)
            } else if (old != null) {
                // Dřív neznámý vlastník (třeba když databáze ještě nebyla načtená): zkusit znovu.
                val (asn, name) = owner(c.remote, lookup)
                old.copy(asn = asn, owner = name, last = now, hits = old.hits + 1)
            } else {
                val (asn, name) = owner(c.remote, lookup)
                ContactEntry(c.uid, ip, c.remotePort, c.proto, asn, name, now, now, 1)
            }
        }
        return out
    }

    /** Záznamy s neznámým vlastníkem dohledá znovu, např. po prvním úspěšném načtení databáze. */
    fun reresolve(log: Map<String, ContactEntry>, lookup: (Ip) -> AsnInfo?): Map<String, ContactEntry> =
        log.mapValues { (_, e) ->
            if (e.owner != UNKNOWN_OWNER) return@mapValues e
            val ip = Ip.parseLiteral(e.ip) ?: return@mapValues e
            val (asn, name) = owner(ip, lookup)
            e.copy(asn = asn, owner = name)
        }

    /** Zahodí staré záznamy a při přetečení nejdéle neviděné. */
    fun prune(log: Map<String, ContactEntry>, now: Long, retentionMs: Long = RETENTION_MS, max: Int = MAX_ENTRIES): Map<String, ContactEntry> {
        val fresh = log.values.filter { now - it.last <= retentionMs }
        val kept = if (fresh.size <= max) fresh else fresh.sortedByDescending { it.last }.take(max)
        return kept.associateBy { it.key }
    }

    fun encode(entries: Collection<ContactEntry>): String = buildString {
        for (e in entries) {
            append(e.uid).append('\t').append(e.ip).append('\t').append(e.port).append('\t').append(e.proto.name)
                .append('\t').append(e.asn).append('\t').append(e.owner.replace('\t', ' ').replace('\n', ' '))
                .append('\t').append(e.first).append('\t').append(e.last).append('\t').append(e.hits).append('\n')
        }
    }

    /** Poškozené řádky přeskočí: deník je doplněk a kvůli jednomu řádku nesmí zmizet celý. */
    fun decode(text: String): Map<String, ContactEntry> {
        val out = HashMap<String, ContactEntry>()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            if (f.size != 9) continue
            val e = runCatching {
                ContactEntry(
                    uid = f[0].toInt(),
                    ip = f[1],
                    port = f[2].toInt(),
                    proto = Proto.valueOf(f[3]),
                    asn = f[4].toInt(),
                    owner = f[5],
                    first = f[6].toLong(),
                    last = f[7].toLong(),
                    hits = f[8].toInt(),
                )
            }.getOrNull() ?: continue
            out[e.key] = e
        }
        return out
    }

    /** Přehled pro obrazovku: po aplikacích, uvnitř po vlastnících sítí. */
    data class OwnerSummary(val owner: String, val asn: Int, val ports: List<Int>, val ipList: List<String>, val last: Long) {
        val ips: Int get() = ipList.size
    }
    data class AppSummary(val uid: Int, val owners: List<OwnerSummary>, val last: Long)

    fun summarize(entries: Collection<ContactEntry>): List<AppSummary> =
        entries.groupBy { it.uid }.map { (uid, list) ->
            val owners = list.groupBy { it.owner }.map { (owner, l) ->
                OwnerSummary(owner, l.first().asn, l.map { it.port }.distinct().sorted(), l.sortedByDescending { it.last }.map { it.ip }.distinct(), l.maxOf { it.last })
            }.sortedByDescending { it.last }
            AppSummary(uid, owners, list.maxOf { it.last })
        }.sortedByDescending { it.last }
}
