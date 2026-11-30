package cz.radek.dekontaminace.shizuku

/** Čtení verze Shizuku, bez závislosti na Androidu (kvůli testům). */
object ShizukuVersion {

    /**
     * Start bez rootu po restartu telefonu přidalo Shizuku ve verzi 13.6.0
     * (BootCompleteReceiver.adbStart, jen Android 13+). Verze vypadá např. „13.6.0.r1234.abcdef“.
     */
    fun supportsAutostart(versionName: String?): Boolean {
        val m = Regex("""^(\d+)\.(\d+)""").find(versionName?.trim() ?: return false) ?: return false
        val major = m.groupValues[1].toInt()
        val minor = m.groupValues[2].toInt()
        return major > 13 || (major == 13 && minor >= 6)
    }

    /** Jen číselná část pro zobrazení: „13.6.0.r1234.abcdef“ → „13.6.0“. */
    fun short(versionName: String?): String? =
        versionName?.let { Regex("""^\d+(\.\d+)*""").find(it.trim())?.value ?: it }
}
