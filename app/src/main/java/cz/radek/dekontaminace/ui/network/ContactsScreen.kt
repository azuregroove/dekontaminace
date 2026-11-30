package cz.radek.dekontaminace.ui.network

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.radek.dekontaminace.ContactsViewModel
import cz.radek.dekontaminace.data.czPlural
import cz.radek.dekontaminace.data.formatAgo
import cz.radek.dekontaminace.net.AlertView
import cz.radek.dekontaminace.net.ContactLog
import cz.radek.dekontaminace.net.ContactsState
import cz.radek.dekontaminace.net.LiveApp
import cz.radek.dekontaminace.net.LiveTarget
import cz.radek.dekontaminace.net.LogApp
import cz.radek.dekontaminace.rules.RuleNotifications
import cz.radek.dekontaminace.ui.console.Pill
import cz.radek.dekontaminace.ui.console.SectionHeader
import cz.radek.dekontaminace.ui.theme.Console
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("H:mm:ss")
private val shortClock = DateTimeFormatter.ofPattern("H:mm")
private const val SHOWN_TARGETS = 12
private const val SHOWN_ALERTS = 10
private const val SHOWN_IPS = 8

private fun ownerColor(owner: String): Color = when (owner) {
    ContactLog.UNKNOWN_OWNER -> Console.Amber
    ContactLog.LOCAL_OWNER -> Console.Dim
    else -> Console.Sky
}

private fun time(ms: Long, f: DateTimeFormatter) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContactsScreen(state: ContactsState, vm: ContactsViewModel, header: @Composable () -> Unit) {
    LaunchedEffect(Unit) { vm.runLive() }
    val context = LocalContext.current
    var notifyTick by remember { mutableIntStateOf(0) }
    val canNotify = remember(notifyTick) { RuleNotifications.canNotify(context) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifyTick++ }
    var expanded by remember { mutableStateOf(setOf<Int>()) }
    var confirmClear by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val monitoring = state.monitorUntil > now

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { header() }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!state.shizukuReady) {
                    Text(
                        "Shizuku neběží, tabulku spojení nemám čím přečíst. Stav najdeš ve Velení. Deník níž zůstává.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Console.Rose,
                    )
                } else {
                    val last = if (state.lastSnapshot > 0) time(state.lastSnapshot, clock) else "…"
                    Text(
                        "Snímek každé 2,5 s, dokud je obrazovka otevřená. Poslední $last. Obsah komunikace vidět není, jen kam vede.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Console.Dim,
                    )
                }
                if (state.dbReady == false) {
                    Text("Databázi vlastníků sítí se nepodařilo načíst, ukazuju jen adresy.", style = MaterialTheme.typography.bodySmall, color = Console.Amber)
                }
            }
        }
        state.message?.let { msg -> item { MessagePanel(msg, vm::dismissMessage) } }

        // Výstrahy nahoře, ať je hned vidět, když se něco děje.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeader("Výstrahy", if (state.unseenAlerts > 0) Console.Rose else Console.Indigo)
                Text(
                    if (!state.alertsEnabled) "Výstrahy jsou vypnuté."
                    else "Hlídám novou síť, tichou aplikaci, spáče, velký přenos na pozadí, neobvyklý objem a podezřelý port. Na pozadí kontrola jednou za hodinu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Console.Dim,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(if (state.alertsEnabled) "Výstrahy zapnuté" else "Výstrahy vypnuté", if (state.alertsEnabled) Console.Indigo else Console.Gray, onClick = { vm.setAlertsEnabled(!state.alertsEnabled) })
                    if (state.unseenAlerts > 0) Pill("Beru na vědomí (${state.unseenAlerts})", Console.Rose, onClick = vm::markSeen)
                    if (state.alertsEnabled && !canNotify) {
                        Pill("Povolit oznámení", Console.Amber, onClick = { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) })
                    }
                }
                if (state.alerts.isEmpty()) {
                    Text("Zatím klid. Žádná podezřelá komunikace.", style = MaterialTheme.typography.bodyMedium, color = Console.Sky)
                }
            }
        }
        items(state.alerts.take(SHOWN_ALERTS), key = { "alert${it.alert.at}${it.alert.uid}${it.alert.kind}" }) { a ->
            AlertRow(a, a.alert.uid in state.trusted, now) { vm.toggleTrusted(a.alert.uid) }
        }
        if (state.alerts.isNotEmpty()) {
            item { Pill("Smazat výstrahy", Console.Periwinkle, onClick = { vm.clearAlerts() }) }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeader("Sledování na pozadí", Console.Indigo)
                Text(
                    if (monitoring) "Běží do ${time(state.monitorUntil, shortClock)}, i se zhasnutou obrazovkou (snímek každých 5 s). Zastavit jde i z oznámení."
                    else "Sleduje spojení i se zhasnutou obrazovkou, třeba přes noc. Víc žere baterku, proto jen na čas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (monitoring) Console.Lilac else Console.Dim,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (monitoring) {
                        Pill("Zastavit", Console.Rose, onClick = vm::stopMonitor)
                    } else {
                        listOf(15 to "15 min", 60 to "1 h", 480 to "8 h").forEach { (m, l) ->
                            Pill(l, Console.Periwinkle, onClick = { vm.startMonitor(m) }, enabled = state.shizukuReady)
                        }
                    }
                }
            }
        }

        item { SectionHeader("Teď na kanálech", Console.Indigo) }
        if (state.shizukuReady && state.lastSnapshot > 0 && state.live.isEmpty()) {
            item { Text("Žádné otevřené spojení. Ticho v éteru.", style = MaterialTheme.typography.bodyLarge, color = Console.Sky) }
        }
        items(state.live, key = { "live${it.uid}" }) { LiveAppCard(it) }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionHeader("Deník kontaktů", Console.Indigo)
                Text(
                    "Za 7 dní ${state.log.size} ${czPlural(state.log.size, "aplikace", "aplikace", "aplikací")}, " +
                        "${state.logSize} spojení. Ťukni na aplikaci pro seznam sítí a nastavení výstrah.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Console.Dim,
                )
            }
        }
        items(state.log, key = { "log${it.uid}" }) { a ->
            LogAppRow(
                a = a,
                open = a.uid in expanded,
                quiet = a.uid in state.quiet,
                trusted = a.uid in state.trusted,
                now = now,
                onToggle = { expanded = if (a.uid in expanded) expanded - a.uid else expanded + a.uid },
                onQuiet = { vm.toggleQuiet(a.uid) },
                onTrust = { vm.toggleTrusted(a.uid) },
            )
        }
        if (state.logSize > 0) {
            item { Pill("Vymazat deník kontaktů", Console.Rose, onClick = { confirmClear = true }) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = Console.Black,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.border(2.dp, Console.Rose, RoundedCornerShape(24.dp)),
            title = { Text("VYMAZAT DENÍK", style = MaterialTheme.typography.titleLarge, color = Console.Rose) },
            text = { Text("Smažu záznamy o tom, kdo s kým mluvil. Známé sítě pro výstrahy a spotřebu dat to neovlivní.", style = MaterialTheme.typography.bodyLarge, color = Console.Peach) },
            confirmButton = { Pill("Vymazat", Console.Rose, onClick = { confirmClear = false; vm.clearLog() }) },
            dismissButton = { Pill("Zrušit", Console.Periwinkle, onClick = { confirmClear = false }) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlertRow(a: AlertView, trusted: Boolean, now: Long, onTrust: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(4.dp).height(44.dp).background(Console.Rose, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${a.alert.kind.title}: ${a.label}", style = MaterialTheme.typography.bodyLarge, color = Console.Peach, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${formatAgo(a.alert.at, now)} · ${a.label} ${a.alert.text}", style = MaterialTheme.typography.bodySmall, color = Console.Dim)
            Pill(if (trusted) "Důvěryhodná, zrušit" else "Důvěřovat aplikaci", if (trusted) Console.Gray else Console.Periwinkle, onClick = onTrust)
        }
    }
}

@Composable
private fun LiveAppCard(a: LiveApp) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Console.Indigo.copy(alpha = 0.07f), RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(a.label, style = MaterialTheme.typography.bodyLarge, color = Console.Peach, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text("${a.targets.size}", style = MaterialTheme.typography.labelLarge, color = Console.Indigo)
        }
        a.targets.take(SHOWN_TARGETS).forEach { TargetRow(it) }
        if (a.targets.size > SHOWN_TARGETS) {
            Text("a dalších ${a.targets.size - SHOWN_TARGETS}", style = MaterialTheme.typography.bodySmall, color = Console.Dim)
        }
    }
}

@Composable
private fun TargetRow(t: LiveTarget) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(28.dp).background(ownerColor(t.owner), RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(t.owner, style = MaterialTheme.typography.bodyMedium, color = ownerColor(t.owner), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(t.ip, t.meaning ?: "port ${t.port}", t.proto.label, t.state).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Console.Dim,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogAppRow(
    a: LogApp,
    open: Boolean,
    quiet: Boolean,
    trusted: Boolean,
    now: Long,
    onToggle: () -> Unit,
    onQuiet: () -> Unit,
    onTrust: () -> Unit,
) {
    val n = a.summary.owners.size
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(a.label, style = MaterialTheme.typography.bodyLarge, color = Console.Peach, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(
                "$n ${czPlural(n, "síť", "sítě", "sítí")}",
                "naposledy ${formatAgo(a.summary.last, now)}",
                "tichá".takeIf { quiet },
                "důvěryhodná".takeIf { trusted },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = if (quiet) Console.Amber else Console.Dim,
        )
        if (open) {
            a.summary.owners.forEach { o ->
                Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(28.dp).background(ownerColor(o.owner), RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            if (o.asn > 0) "${o.owner} (AS${o.asn})" else o.owner,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ownerColor(o.owner),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            o.ipList.take(SHOWN_IPS).joinToString(", ") + if (o.ipList.size > SHOWN_IPS) " a další ${o.ipList.size - SHOWN_IPS}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = Console.Lilac,
                        )
                        Text(
                            "porty ${o.ports.take(6).joinToString(", ")}${if (o.ports.size > 6) "…" else ""} · ${formatAgo(o.last, now)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Console.Dim,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            FlowRow(Modifier.padding(start = 10.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(if (quiet) "Tichá: zrušit" else "Označit jako tichou", if (quiet) Console.Amber else Console.Periwinkle, onClick = onQuiet)
                Pill(if (trusted) "Důvěryhodná: zrušit" else "Důvěřovat", if (trusted) Console.Gray else Console.Periwinkle, onClick = onTrust)
            }
        }
    }
}
