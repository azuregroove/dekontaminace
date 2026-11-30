package cz.radek.dekontaminace.net

import android.content.Context

/** Nastavení modulu Spojení: zvolené období, filtr a datový tarif. */
class NetPrefs(context: Context) {

    private val sp = context.getSharedPreferences("spojeni", Context.MODE_PRIVATE)

    var period: NetPeriod
        get() = NetPeriod.entries.firstOrNull { it.name == sp.getString("period", null) } ?: NetPeriod.CYCLE
        set(v) = sp.edit().putString("period", v.name).apply()

    var filter: NetFilter
        get() = NetFilter.entries.firstOrNull { it.name == sp.getString("filter", null) } ?: NetFilter.ALL
        set(v) = sp.edit().putString("filter", v.name).apply()

    /** Den v měsíci, kdy začíná nové fakturační období (1 až 28). */
    var cycleDay: Int
        get() = sp.getInt("cycleDay", 1).coerceIn(1, 28)
        set(v) = sp.edit().putInt("cycleDay", v.coerceIn(1, 28)).apply()

    /** Limit mobilních dat v bajtech, 0 = bez limitu. */
    var limitBytes: Long
        get() = sp.getLong("limitBytes", 40_000_000_000L)
        set(v) = sp.edit().putLong("limitBytes", v.coerceAtLeast(0L)).apply()
}
