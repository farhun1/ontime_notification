package app.ontime.notifier

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // HyperOS's cleaner (swipe-away, one-key clean) wipes our alarm; opening the app re-arms the keeper.
        Keeper.schedule(this)
        // For the "Shizuku stopped" alert.
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        setContent { Theme { App() } }
    }
}

@Composable
private fun Theme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** [exempt] = in the system doze whitelist; with autostart allowed that means the full fix is really in place. */
private data class AppRow(val pkg: String, val label: String, val blocked: Boolean, val exempt: Boolean) {
    val fixed get() = exempt && !blocked
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()

    var shizuku by remember { mutableStateOf(Shell.state()) }
    var health by remember { mutableStateOf<Health?>(null) }
    var apps by remember { mutableStateOf<List<AppRow>>(emptyList()) }
    var full by remember { mutableStateOf(prefs.full) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var keeperOn by remember { mutableStateOf(prefs.keeperOn) }
    var intervalStep by remember { mutableFloatStateOf(Prefs.STEPS.indexOf(prefs.intervalSec).toFloat()) }
    var alarmClock by remember { mutableStateOf(prefs.alarmClock) }
    var lastPoke by remember { mutableStateOf(prefs.lastPoke) }
    var lastWatchdog by remember { mutableStateOf(prefs.lastWatchdog) }
    var pokeError by remember { mutableStateOf(prefs.pokeError) }
    var applyError by remember { mutableStateOf(prefs.applyError) }
    var canExact by remember { mutableStateOf(Keeper.canExact(ctx)) }
    // The receiver updates these in the background, and the exact-alarm access is granted in Settings: re-read on return.
    LifecycleResumeEffect(Unit) {
        lastPoke = prefs.lastPoke
        lastWatchdog = prefs.lastWatchdog
        pokeError = prefs.pokeError
        applyError = prefs.applyError
        val was = canExact
        canExact = Keeper.canExact(ctx)
        if (canExact != was) Keeper.schedule(ctx)
        onPauseOrDispose {}
    }
    var recorded by remember { mutableIntStateOf(Undo.load(ctx).size) }
    var confirmUndo by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    val ready = shizuku == ShizukuState.Ready

    fun label(pkg: String) = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    fun refresh() = scope.launch {
        busy = true
        try {
            val since = prefs.keeperSince.takeIf { it > 0 }
                ?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
            health = collectHealth(since)
            val pkgs = Fix.fcmPackages()
            val blocked = Fix.autostartBlocked(pkgs)
            val exempt = Fix.dozeExempt()
            apps = pkgs.map { AppRow(it, label(it), it in blocked, it in exempt) }.sortedBy { it.label.lowercase() }
        } catch (e: Exception) {
            note = "Refresh failed: ${e.message}"
        }
        recorded = Undo.load(ctx).size
        busy = false
    }

    fun applyFixes() = scope.launch {
        busy = true
        try {
            val all = apps.map { it.pkg }
            Fix.apply(ctx, all, all.filter { it in full })
            prefs.lastFix = System.currentTimeMillis()
            prefs.applyError = null
            applyError = null
            note = "Applied: autostart for all ${all.size} apps, full fix for ${all.count { it in full }}."
        } catch (e: Exception) {
            note = "Apply failed: ${e.message}"
        }
        busy = false
        refresh()
    }

    fun toggleFull(pkg: String, on: Boolean) = scope.launch {
        full = if (on) full + pkg else full - pkg
        prefs.full = full
        try {
            if (on) Fix.apply(ctx, listOf(pkg), listOf(pkg)) else Fix.removeFull(ctx, pkg)
            // Re-read the real state so the row lands in the right section.
            val exempt = Fix.dozeExempt()
            val blocked = Fix.autostartBlocked(listOf(pkg))
            apps = apps.map { if (it.pkg == pkg) it.copy(exempt = pkg in exempt, blocked = pkg in blocked) else it }
            note = "${label(pkg)}: full fix ${if (on) "applied" else "removed, original settings restored (autostart kept)"}."
        } catch (e: Exception) {
            note = "Failed for ${label(pkg)}: ${e.message}"
        }
        recorded = Undo.load(ctx).size
    }

    fun undoAll() = scope.launch {
        busy = true
        try {
            val n = Fix.undoAll(ctx)
            keeperOn = false
            note = "Restored $n original settings. Keeper switched off."
        } catch (e: Exception) {
            note = "Undo failed: ${e.message}"
        }
        busy = false
        refresh()
    }

    LaunchedEffect(Unit) { while (true) { shizuku = Shell.state(); lastPoke = prefs.lastPoke; delay(2000) } }
    LaunchedEffect(shizuku) { if (ready) refresh() }

    if (confirmUndo) AlertDialog(
        onDismissRequest = { confirmUndo = false },
        title = { Text("Undo all changes?") },
        text = {
            Text("Every setting OnTime changed goes back to what it was before OnTime first touched it: autostart, " +
                "background, standby and doze for each app, and WhatsApp's call-screen permissions. The keeper is " +
                "switched off so nothing is re-applied. Late notifications will likely come back.")
        },
        confirmButton = { TextButton(onClick = { confirmUndo = false; undoAll() }) { Text("Undo all") } },
        dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("Cancel") } },
    )

    Scaffold(topBar = {
        Column {
            TopAppBar(title = { Text("OnTime") })
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf("Push", "WhatsApp OnTime").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
        }
    }) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!ready) {
                Panel("Shizuku needed") {
                    Hint("OnTime changes system settings that normal apps can't touch. Shizuku gives it the same " +
                        "rights as a computer connected over USB debugging, nothing more (no root). Shizuku stops when " +
                        "the phone restarts; open Shizuku and start it again (Wireless debugging).")
                    Text(
                        if (shizuku == ShizukuState.NotRunning) "Shizuku isn't running. Start it, then come back."
                        else "Allow OnTime to use Shizuku."
                    )
                    if (shizuku == ShizukuState.NoPermission) {
                        Button(onClick = { Shizuku.requestPermission(1) }) { Text("Grant access") }
                    }
                }
            }

            if (tab == 1) WhatsAppTab(ready) else {
                Panel("How OnTime works") {
                    Hint("Almost every app gets its notifications through one Google connection inside Google Play " +
                        "services. HyperOS freezes Play services when the screen is off, so messages and calls wait until " +
                        "you wake the phone. HyperOS also stops apps from starting when a notification arrives " +
                        "(\"autostart\"), and drops those notifications. OnTime measures this, allows autostart, keeps " +
                        "chosen apps awake, and wakes Play services regularly. Everything it changes can be undone below.")
                }

                health?.let { h ->
                    Panel("Push health") {
                        h.users.forEach { u ->
                            val name = if (u.user == 0) "Main space" else "Second space"
                            Text("$name: Play services frozen ${dur(u.all.frozenSec)}, longest ${dur(u.all.longestSec)} (${u.all.freezes} freezes)")
                        }
                        Hint("Frozen: total time HyperOS kept Play services frozen, over the history it keeps (roughly " +
                            "the last 12–14 hours). While frozen, no notification can arrive. Longest: the longest single " +
                            "wait. Each space (main and second space) has its own Play services.")
                        h.users.firstOrNull()?.takeIf { it.before != null }?.let { u ->
                            Text("Before keeper: longest ${dur(u.before!!.longestSec)}. With keeper: longest ${dur(u.withKeeper!!.longestSec)}.")
                            Hint("Compares the main space before and after you switched the keeper on. With the keeper " +
                                "working, the longest freeze should stay near the keeper interval.")
                        }
                        val g = h.gcm
                        Text("Google push link: ${if (g.connected) "connected" else "reconnecting"}, ${g.connects ?: "?"} reconnects, heartbeat ${g.heartbeatSec?.let { "${it / 60} min" } ?: "unknown"}")
                        Hint("Reconnects: how often Google's notification connection restarted since the phone started. " +
                            "Every Wi-Fi/mobile switch adds one; several an hour without switching means the network is " +
                            "dropping the idle connection. Heartbeat: how often Google checks the connection is alive.")
                        Text("Notifications dropped by autostart: ${h.blockedBroadcasts}")
                        Hint("Notifications HyperOS threw away (in the current system log) because the app wasn't " +
                            "allowed to start. Apply fixes below allows autostart for every app.")
                    }
                }

                Panel("Google Play services") {
                    Hint("The one fix an app can't make: HyperOS lets nobody but its own Settings exempt Play services " +
                        "from freezing. Set it to \"No restrictions\" once (Battery saver). Do it in your second space " +
                        "as well: open Settings there, Apps, Google Play services, Battery saver. To undo, set it back to " +
                        "\"Battery saver (recommended)\".")
                    OutlinedButton(onClick = {
                        val i = Intent("miui.intent.action.HIDDEN_APPS_CONFIG_ACTIVITY")
                            .putExtra("package_name", Fix.GMS).putExtra("package_label", "Google Play services")
                        try { ctx.startActivity(i) } catch (_: Exception) {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${Fix.GMS}")))
                        }
                    }) { Text("Open battery saver") }
                }

                Panel("Keeper") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()) {
                        Text("Wake push service every ${Prefs.label(Prefs.STEPS[intervalStep.toInt()])}", Modifier.weight(1f))
                        // Not tied to Shizuku: the wake-up itself needs no special rights.
                        Switch(checked = keeperOn, onCheckedChange = { on ->
                            keeperOn = on
                            prefs.keeperOn = on
                            if (on) {
                                if (prefs.keeperSince == 0L) prefs.keeperSince = System.currentTimeMillis()
                                scope.launch { try { Fix.apply(ctx, emptyList(), emptyList()) } catch (_: Exception) {} }
                            }
                            Keeper.schedule(ctx)
                        })
                    }
                    Slider(value = intervalStep, onValueChange = { intervalStep = it }, valueRange = 0f..(Prefs.STEPS.size - 1).toFloat(),
                        steps = Prefs.STEPS.size - 2,
                        onValueChangeFinished = { prefs.intervalSec = Prefs.STEPS[intervalStep.toInt()]; Keeper.schedule(ctx) })
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()) {
                        Text("Keep waking while the phone idles (Doze)", Modifier.weight(1f))
                        Switch(checked = alarmClock, onCheckedChange = { alarmClock = it; prefs.alarmClock = it; Keeper.schedule(ctx) })
                    }
                    Hint("On: wake-ups use alarm-clock alarms, which Android doesn't slow down while the phone idles. " +
                        "Without it a wake-up can slip to 4-15 minutes after the phone has been still for a while, " +
                        "and a call rings for under a minute. Cost: an alarm icon in the status bar, and the lock screen, " +
                        "clock widgets and watches show OnTime's wake-up as your \"next alarm\" instead of your real " +
                        "one. Your real alarms still ring.")
                    if (!canExact) {
                        Text("Exact alarms are not allowed, so wake-ups can be minutes late and calls still get missed.",
                            color = MaterialTheme.colorScheme.error)
                        FilledTonalButton(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
                        }) { Text("Allow alarms & reminders") }
                    }
                    val time = DateFormat.getTimeInstance(DateFormat.MEDIUM)
                    Text(if (lastPoke == 0L) "No wake-up yet." else "Last wake-up ${time.format(Date(lastPoke))}")
                    if (lastWatchdog > 0) Text("Backup alarm last had to step in ${DateFormat.getDateTimeInstance(
                        DateFormat.SHORT, DateFormat.SHORT).format(Date(lastWatchdog))} (the main alarm was dropped or very late)")
                    pokeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    applyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Hint("While on, OnTime briefly wakes Play services at this interval so waiting notifications and " +
                        "calls get through. A call that arrives while Play services is frozen only gets through at the next " +
                        "wake-up, so for calls use 1 minute or less. Wake-ups work without Shizuku. Every 6 hours OnTime also " +
                        "re-applies the fixes (HyperOS resets some); that part needs Shizuku, and if it's down you get a " +
                        "\"Shizuku stopped\" notification. Lock OnTime in recents: swiping it away cancels the wake-ups " +
                        "until you open it again. Switch it off to stop completely.")
                    Text(if (Keeper.coversOtherSpaces(ctx)) "Wakes the main and the second space."
                        else "Wakes the main space only. Turn the keeper on (or Apply fixes) once while Shizuku runs to include the second space.")
                    if (prefs.keeperSince > 0) {
                        TextButton(onClick = { prefs.keeperSince = System.currentTimeMillis(); refresh() }) {
                            Text("Restart before/after comparison")
                        }
                    }
                }

                Panel("Apps that receive notifications") {
                    Hint("Apply fixes gives every app below autostart, so HyperOS stops dropping its notifications. " +
                        "That costs no battery until a notification arrives. Ticked apps also get the full fix: never " +
                        "put to sleep (doze exempt), allowed to run in the background, highest standby priority. That " +
                        "means instant delivery but some battery, so it's pre-ticked only for messaging and calling apps. " +
                        "Ticking applies the full fix at once; unticking puts that app's original settings back.")
                    if (apps.isEmpty()) Hint("Nothing loaded yet.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { applyFixes() }, enabled = ready && !busy) { Text("Apply fixes") }
                        FilledTonalButton(onClick = { refresh() }, enabled = ready && !busy) { Text("Refresh") }
                    }
                }

                val (fixed, notFixed) = apps.partition { it.fixed }
                if (fixed.isNotEmpty()) Panel("Fixed (${fixed.size})") {
                    Hint("Read from the phone: doze exempt and autostart allowed.")
                    fixed.forEach { a -> AppItem(a, a.pkg in full, ready && !busy) { on -> toggleFull(a.pkg, on) } }
                }
                if (notFixed.isNotEmpty()) Panel("Not fixed (${notFixed.size})") {
                    Hint("Can still be put to sleep, or autostart is blocked. That's fine for apps whose notifications " +
                        "can wait; tick the ones that must arrive at once.")
                    notFixed.forEach { a -> AppItem(a, a.pkg in full, ready && !busy) { on -> toggleFull(a.pkg, on) } }
                }

                Panel("Undo") {
                    Hint("Before changing anything, OnTime records the original value of each setting it touches. " +
                        "Undo puts all of them back and switches the keeper off. Not covered: the Play services battery " +
                        "setting (you set that yourself; change it back the same way) and OnTime's own permissions " +
                        "(uninstall OnTime to drop them).")
                    Text("$recorded original settings recorded.")
                    OutlinedButton(onClick = { confirmUndo = true }, enabled = ready && !busy && recorded > 0) {
                        Text("Undo all changes")
                    }
                }

                note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(bottom = 24.dp))
        }
    }
}

@Composable
private fun WhatsAppTab(ready: Boolean) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<WhatsApp.Status>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var canUndo by remember { mutableStateOf(WhatsApp.hasUndo(ctx)) }

    fun run(block: suspend () -> String) = scope.launch {
        busy = true
        note = try { block() } catch (e: Exception) { "Failed: ${e.message}" }
        try { list = WhatsApp.status() } catch (_: Exception) {}
        canUndo = WhatsApp.hasUndo(ctx)
        busy = false
    }

    LaunchedEffect(ready) { if (ready) run { "" } }

    Panel("Why WhatsApp calls don't ring") {
        Hint("Most missed calls arrive late: the call reaches WhatsApp only after Play services wakes up, by which time " +
            "the caller has hung up and you just get \"missed call\". The keeper (Push tab, 1 minute) fixes that, in each " +
            "space, including the clone in the second space.")
        Hint("WhatsApp rings through its own full-screen call screen, not through the notification sound. HyperOS " +
            "blocks that screen, so a call arrives as a small silent banner and you miss it. This affects every WhatsApp " +
            "on the phone, including the clone in your second space.")
        Hint("That's also why the \"Call notifications\" sound and vibration you set in Android settings keep turning " +
            "off: WhatsApp deletes that notification channel and creates a new, silent one. The sound you set there " +
            "was never what rings. Set the ringtone inside WhatsApp instead: Settings, Notifications, Calls.")
    }

    list?.forEach { s ->
        val space = if (s.user == 0) "Main space" else "Second space"
        val name = if (s.pkg == "com.whatsapp") "WhatsApp" else "WhatsApp Business"
        Panel("$name · $space") {
            WhatsApp.OPS.forEach { (op, info) -> StatusLine(info.first, info.second, s.ops[op] == true) }
            s.lastBlocked?.let {
                Text("Call screen last blocked $it", color = MaterialTheme.colorScheme.error)
                Hint("The last time HyperOS refused to show WhatsApp's call screen: most likely a call you missed.")
            }
            s.channel?.let { ch ->
                Text("Call notification channel: ${if (ch.sound) "sound on" else "silent"}, vibration ${if (ch.vibrate) "on" else "off"}" +
                    (if (s.resets > 0) ". WhatsApp has reset it ${s.resets} times." else "."))
                Hint("Silent is normal: WhatsApp keeps this channel silent on purpose (see above).")
            }
        }
    }
    if (list?.isEmpty() == true) Panel("WhatsApp") { Text("WhatsApp isn't installed.") }

    Panel("Fix") {
        Hint("Fix calls allows the four permissions above, for every WhatsApp, in both places Android stores them " +
            "(on this phone the call screen was blocked at the app level, not just the package). The original values " +
            "are recorded first. The keeper then re-applies the fix every 6 hours. Afterwards, test with a call while " +
            "the screen is off.")
        Hint("Undo WhatsApp fix puts these four permissions back exactly as they were before.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = ready && !busy, onClick = {
                run {
                    WhatsApp.fix(ctx)
                    prefs.whatsAppFix = true
                    val after = WhatsApp.status()
                    if (after.all { it.ok }) "Fixed. Test with a call while the screen is off."
                    else "Some permissions didn't stick; see the warnings above."
                }
            }) { Text("Fix calls") }
            OutlinedButton(enabled = ready && !busy && canUndo, onClick = {
                run { "Restored ${WhatsApp.undo(ctx)} original settings." }
            }) { Text("Undo WhatsApp fix") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(enabled = ready && !busy, onClick = { run { "" } }) { Text("Refresh") }
            ctx.packageManager.getLaunchIntentForPackage("com.whatsapp")?.let { i ->
                OutlinedButton(onClick = { ctx.startActivity(i) }) { Text("Open WhatsApp") }
            }
        }
        note?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun StatusLine(label: String, explain: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, contentDescription = if (ok) "Allowed" else "Blocked",
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text("$label: ${if (ok) "allowed" else "blocked"}")
            Hint(explain)
        }
    }
}

@Composable
private fun AppItem(a: AppRow, checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val pm = LocalContext.current.packageManager
    // Icons decode off the main thread so a 70-app list doesn't stutter.
    val icon by produceState<ImageBitmap?>(null, a.pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { pm.getApplicationIcon(a.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.size(40.dp)) { icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(40.dp)) } }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.label)
            val status = when {
                a.blocked -> "Autostart blocked: its notifications get dropped"
                checked && !a.exempt -> "Ticked, not applied yet: tap Apply fixes"
                !checked && a.exempt -> "Doze exempt (set outside OnTime)"
                else -> null
            }
            status?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (a.blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onToggle)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Panel(title: String, body: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            body()
        }
    }
}
