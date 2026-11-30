package cz.radek.dekontaminace.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

data class AutostartInfo(
    val version: String?,
    /** Verze Shizuku umí start po restartu bez rootu. */
    val supported: Boolean,
    /** Shizuku má WRITE_SECURE_SETTINGS, jinak si po restartu nezapne bezdrátové ladění. */
    val permission: Boolean,
    /** Přepínač „Spouštět po startu“ v Shizuku (povolená komponenta BootCompleteReceiver). */
    val bootEnabled: Boolean,
) {
    val ready: Boolean get() = supported && permission && bootEnabled
}

/**
 * Stav autostartu Shizuku. Ověřeno ve zdrojácích RikkaApps/Shizuku v13.6.0: po startu telefonu
 * se Shizuku spustí samo, když běží Android 13+, má WRITE_SECURE_SETTINGS, naposledy startovalo
 * přes ADB a jeho BootCompleteReceiver je povolený (v manifestu výchozí stav enabled).
 */
object ShizukuAutostart {

    const val PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"
    private const val RECEIVER = "moe.shizuku.manager.receiver.BootCompleteReceiver"
    const val GRANT_COMMAND = "pm grant ${ShizukuBridge.SHIZUKU_PACKAGE} $PERMISSION"
    const val RELEASES_URL = "https://github.com/RikkaApps/Shizuku/releases/latest"

    /** null = Shizuku není nainstalované nebo Android je starší než 13. */
    fun check(context: Context): AutostartInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val pm = context.packageManager
        val version = try {
            pm.getPackageInfo(ShizukuBridge.SHIZUKU_PACKAGE, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            return null
        }
        val boot = runCatching {
            pm.getComponentEnabledSetting(ComponentName(ShizukuBridge.SHIZUKU_PACKAGE, RECEIVER)) !in setOf(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            )
        }.getOrDefault(true)
        return AutostartInfo(
            version = ShizukuVersion.short(version),
            supported = ShizukuVersion.supportsAutostart(version),
            permission = pm.checkPermission(PERMISSION, ShizukuBridge.SHIZUKU_PACKAGE) == PackageManager.PERMISSION_GRANTED,
            bootEnabled = boot,
        )
    }
}
