package cz.radek.dekontaminace.ui.network

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.radek.dekontaminace.net.ContactsState
import cz.radek.dekontaminace.ContactsViewModel
import cz.radek.dekontaminace.NetState
import cz.radek.dekontaminace.NetworkViewModel
import cz.radek.dekontaminace.data.formatBytes
import cz.radek.dekontaminace.net.AppUsage
import cz.radek.dekontaminace.net.DayTraffic
import cz.radek.dekontaminace.net.NetFilter
import cz.radek.dekontaminace.net.NetPeriod
import cz.radek.dekontaminace.net.NetUsageCore
import cz.radek.dekontaminace.ui.console.Meter
import cz.radek.dekontaminace.ui.console.MeterPart
import cz.radek.dekontaminace.ui.console.Pill
import cz.radek.dekontaminace.ui.console.SectionHeader
import cz.radek.dekontaminace.ui.theme.Console
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFormat = DateTimeFormatter.ofPattern("d. M.", Locale.forLanguageTag("cs-CZ"))
private val WifiColor = Console.Indigo
private val MobileColor = Console.Gold
private const val GB = 1_000_000_000L
private val limitPresets = listOf(0L, 1L, 2L, 5L, 10L, 20L, 30L, 40L, 50L, 100L).map { it * GB }

private enum class NetTab(val label: String) { USAGE("Spotřeba"), CONTACTS("Kontakty") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkScreen(
    state: NetState,
    vm: NetworkViewModel,
    contacts: ContactsState,
    contactsVm: ContactsViewModel,
    shizukuReady: Boolean,
) {
    LaunchedEffect(Unit) { vm.runLive() }
    var tabName by rememberSaveable { mutableStateOf(NetTab.USAGE.name) }
    val tab = NetTab.entries.firstOrNull { it.name == tabName } ?: NetTab.USAGE
    val header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionHeader("Spojení", Console.Indigo)
            if (state.liveRx != null && state.liveTx != null) {
                // Dva pevné řádky: s měnícími se čísly by jeden dlouhý řádek přeskakoval mezi zalomeními.
                Column {
                    Text("Právě teď", style = MaterialTheme.typography.bodySmall, color = Console.Dim)
                    LiveRate("příjem", state.liveRx)
                    LiveRate("odesílání", state.liveTx)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NetTab.entries.forEach { t ->
                    Pill(t.label, if (t == tab) Console.Indigo else Console.Periwinkle, onClick = { tabName = t.name })
                }
            }
        }
    }
    when (tab) {
        NetTab.USAGE -> UsageScreen(state, vm, shizukuReady, header)
        NetTab.CONTACTS -> ContactsScreen(contacts, contactsVm, header)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsageScreen(state: NetState, vm: NetworkViewModel, shizukuReady: Boolean, header: @Composable () -> Unit) {
    LaunchedEffect(Unit) { vm.refresh() }
    var limitDialog by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { header() }
        if (!state.usageAccess) {
            item { AccessPanel(shizukuReady, vm) }
            return@LazyColumn
        }
        state.message?.let { msg -> item { MessagePanel(msg, vm::dismissMessage) } }
        item { SummaryPanel(state, vm) }
        if (state.limitBytes > 0) item { LimitPanel(state) }
        if (state.days.isNotEmpty()) item { DayChart(state.days) }

        val ranked = NetUsageCore.ranked(state.apps, state.filter) { it.usage }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader("Žrouti dat", Console.Indigo)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    NetFilter.entries.forEach { f ->
                        Pill(f.label, if (f == state.filter) Console.Gold else Console.Periwinkle, onClick = { vm.setFilter(f) })
                    }
                }
            }
        }
        if (state.loaded && ranked.isEmpty()) {
            item { Text("Za tohle období ticho na všech kanálech.", style = MaterialTheme.typography.bodyLarge, color = Console.Sky) }
        }
        val max = ranked.firstOrNull()?.usage?.of(state.filter) ?: 0L
        items(ranked.take(100), key = { it.uid }) { a -> AppRow(a, state.filter, max) }
        item { TariffPanel(state, vm, onEditLimit = { limitDialog = true }) }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (limitDialog) {
        AlertDialog(
            onDismissRequest = { limitDialog = false },
            containerColor = Console.Black,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.border(2.dp, Console.Indigo, RoundedCornerShape(24.dp)),
            title = { Text("LIMIT DAT", style = MaterialTheme.typography.titleLarge, color = Console.Indigo) },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    limitPresets.forEach { b ->
                        Pill(
                            if (b == 0L) "Bez limitu" else formatBytes(b),
                            if (b == state.limitBytes) Console.Gold else Console.Periwinkle,
                            onClick = { vm.setLimit(b); limitDialog = false },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { Pill("Zrušit", Console.Periwinkle, onClick = { limitDialog = false }) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccessPanel(shizukuReady: Boolean, vm: NetworkViewModel) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Bez přístupu k údajům o využití neuvidím, kolik dat která aplikace přenáší.",
            style = MaterialTheme.typography.bodyLarge,
            color = Console.Peach,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shizukuReady) Pill("Udělit přes Shizuku", Console.Gold, onClick = vm::grantViaShizuku)
            Pill("Otevřít nastavení", Console.Amber, onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            })
        }
    }
}

@Composable
internal fun MessagePanel(message: String, onDismiss: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Hlášení", Console.Rose)
        Text(message, style = MaterialTheme.typography.bodyLarge, color = Console.Peach)
        Pill("Beru na vědomí", Console.Rose, onClick = onDismiss)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryPanel(state: NetState, vm: NetworkViewModel) {
    val total = state.wifi.total + state.mobile.total
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NetPeriod.entries.forEach { p ->
                Pill(p.label, if (p == state.period) Console.Gold else Console.Periwinkle, onClick = { vm.setPeriod(p) })
            }
        }
        val when_ = when (state.period) {
            NetPeriod.TODAY -> "Dnes"
            NetPeriod.WEEK -> "Za 7 dní"
            NetPeriod.CYCLE -> state.periodFrom?.let { "Od ${it.format(dayFormat)}" } ?: "Za období"
        }
        Text(
            "$when_ přeneseno ${formatBytes(total)} (přijato ${formatBytes(state.wifi.rx + state.mobile.rx)}, " +
                "odesláno ${formatBytes(state.wifi.tx + state.mobile.tx)}).",
            style = MaterialTheme.typography.bodyMedium,
            color = Console.Peach,
        )
        if (total > 0) {
            Meter(
                listOf(
                    MeterPart(state.wifi.total.toFloat() / total, WifiColor),
                    MeterPart(state.mobile.total.toFloat() / total, MobileColor),
                ),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Legend(WifiColor, "Wi-Fi ${formatBytes(state.wifi.total)}")
            Spacer(Modifier.width(14.dp))
            Legend(MobileColor, "Data ${formatBytes(state.mobile.total)}")
        }
        if (state.loading) Text("Čtu senzory…", style = MaterialTheme.typography.bodySmall, color = Console.Dim)
    }
}

@Composable
private fun LimitPanel(state: NetState) {
    val frac = NetUsageCore.limitFraction(state.cycleMobile, state.limitBytes) ?: return
    val color = when {
        frac >= 1f -> Console.Rose
        frac >= 0.9f -> Console.Amber
        else -> MobileColor
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader("Limit dat", color)
        Meter(listOf(MeterPart(frac.coerceAtMost(1f), color)))
        val left = state.limitBytes - state.cycleMobile
        val from = state.cycleFrom?.format(dayFormat).orEmpty()
        val next = state.cycleEnd?.format(dayFormat).orEmpty()
        Text(
            "Mobilní data od $from: ${formatBytes(state.cycleMobile)} z ${formatBytes(state.limitBytes)}, " +
                (if (left >= 0) "zbývá ${formatBytes(left)}" else "překročeno o ${formatBytes(-left)}") +
                ". Nové období $next.",
            style = MaterialTheme.typography.bodyMedium,
            color = if (frac >= 0.9f) color else Console.Peach,
        )
    }
}

@Composable
private fun DayChart(days: List<DayTraffic>) {
    var selected by remember(days.size) { mutableStateOf<Int?>(null) }
    val max = (days.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)
    val reveal = remember(days.size) { Animatable(0f) }
    LaunchedEffect(days.size) { reveal.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .background(Console.Indigo.copy(alpha = 0.06f), RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp))
                .padding(horizontal = 6.dp, vertical = 8.dp),
        ) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(days.size) {
                        detectTapGestures { o ->
                            val i = (o.x / size.width * days.size).toInt().coerceIn(0, days.size - 1)
                            selected = if (selected == i) null else i
                        }
                    },
            ) {
                val slot = size.width / days.size
                val bar = (slot * 0.68f).coerceAtLeast(1.5f)
                val radius = CornerRadius(bar / 3f, bar / 3f)
                listOf(0.25f, 0.5f, 0.75f, 1f).forEach { f ->
                    drawRect(Console.Indigo.copy(alpha = 0.14f), topLeft = Offset(0f, size.height * (1f - f)), size = Size(size.width, 1f))
                }
                days.forEachIndexed { i, d ->
                    val x = i * slot + (slot - bar) / 2f
                    if (i == selected) {
                        drawRect(Console.Gold.copy(alpha = 0.15f), topLeft = Offset(i * slot, 0f), size = Size(slot, size.height))
                    }
                    val hMob = size.height * (d.mobile.toFloat() / max) * reveal.value
                    val hWifi = size.height * (d.wifi.toFloat() / max) * reveal.value
                    if (hMob > 0f) {
                        drawRoundRect(MobileColor, Offset(x, size.height - hMob), Size(bar, hMob), radius)
                    }
                    if (hWifi > 0f) {
                        drawRoundRect(WifiColor, Offset(x, size.height - hMob - hWifi), Size(bar, hWifi), radius)
                    }
                    if (d.total == 0L) {
                        drawRect(Console.Indigo.copy(alpha = 0.3f), topLeft = Offset(x, size.height - 2f), size = Size(bar, 2f))
                    }
                }
            }
            Text(formatBytes(max), style = MaterialTheme.typography.labelSmall, color = Console.Dim, modifier = Modifier.align(Alignment.TopEnd))
        }
        Row(Modifier.fillMaxWidth()) {
            Text(days.first().day.format(dayFormat), style = MaterialTheme.typography.labelSmall, color = Console.Dim)
            Spacer(Modifier.weight(1f))
            Text(if (days.last().day == LocalDate.now()) "dnes" else days.last().day.format(dayFormat), style = MaterialTheme.typography.labelSmall, color = Console.Dim)
        }
        val sel = selected?.let { days.getOrNull(it) }
        Text(
            if (sel == null) "Ťukni na sloupec pro detail dne."
            else "${sel.day.format(dayFormat)}: Wi-Fi ${formatBytes(sel.wifi)}, data ${formatBytes(sel.mobile)}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (sel == null) Console.Dim else Console.Gold,
        )
    }
}

@Composable
private fun AppRow(a: AppUsage, filter: NetFilter, max: Long) {
    val value = a.usage.of(filter)
    val m = max.coerceAtLeast(1L).toFloat()
    val parts = buildList {
        if (filter != NetFilter.MOBILE) add(MeterPart(a.usage.wifi.total / m, WifiColor))
        if (filter != NetFilter.WIFI) add(MeterPart(a.usage.mobile.total / m, MobileColor))
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(a.label, style = MaterialTheme.typography.bodyLarge, color = Console.Peach, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    "Wi-Fi ${formatBytes(a.usage.wifi.total)}".takeIf { a.usage.wifi.total > 0 },
                    "data ${formatBytes(a.usage.mobile.total)}".takeIf { a.usage.mobile.total > 0 },
                    "odesláno ${formatBytes(a.usage.wifi.tx + a.usage.mobile.tx)}",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Console.Dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Meter(parts, height = 5.dp, background = Console.Gray.copy(alpha = 0.35f))
        }
        Spacer(Modifier.width(10.dp))
        Text(formatBytes(value), style = MaterialTheme.typography.labelLarge, color = Console.Indigo)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TariffPanel(state: NetState, vm: NetworkViewModel, onEditLimit: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Datový tarif", Console.Indigo)
        Text(
            "Limit mobilních dat a den v měsíci, kdy začíná nové období (podle operátora).",
            style = MaterialTheme.typography.bodyMedium,
            color = Console.Dim,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (state.limitBytes > 0) "Limit ${formatBytes(state.limitBytes)}" else "Bez limitu", Console.Gold, onClick = onEditLimit)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("-", Console.Periwinkle, onClick = { vm.shiftCycleDay(-1) }, enabled = state.cycleDay > 1)
            Text(
                "Období od ${state.cycleDay}. dne",
                style = MaterialTheme.typography.bodyLarge,
                color = Console.Peach,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Pill("+", Console.Periwinkle, onClick = { vm.shiftCycleDay(1) }, enabled = state.cycleDay < 28)
        }
    }
}

@Composable
internal fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Console.Dim)
    }
}

@Composable
private fun LiveRate(label: String, bytesPerSecond: Long) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Console.Lilac, maxLines = 1, modifier = Modifier.weight(1f))
        Text("${formatBytes(bytesPerSecond)}/s", style = MaterialTheme.typography.bodyMedium, color = Console.Lilac, maxLines = 1)
    }
}
