package dev.pshell.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.core.apps.AppJob
import dev.pshell.core.apps.StoreApp
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The app store (docs/mockups/netcore-apps.html).

private val GLYPHS = mapOf(
	"core" to ("shield_check_outline" to "primary"), "health" to ("heart_pulse" to "pink"), "mind" to ("brain" to "primary"),
	"games" to ("gamepad_variant_outline" to "green"), "remote" to ("gesture_tap" to "blue"), "streams" to ("television_play" to "red"),
	"calendar" to ("calendar_month" to "amber"), "music" to ("music" to "pink"), "nas" to ("nas" to "cyan"), "files" to ("folder_outline" to "amber"),
	"messages" to ("email_outline" to "blue"), "work" to ("briefcase_outline" to "green"), "smarthome" to ("lightbulb_group_outline" to "amber"),
	"system" to ("monitor_dashboard" to "cyan"), "words" to ("translate" to "blue"), "chat" to ("robot_outline" to "blue"),
	"rhymes" to ("microphone_variant" to "pink"), "expenses" to ("cash_multiple" to "green"),
)

@Composable
private fun AppIcon(pkg: String, size: Int = 42) {
	val (icon, tone) = GLYPHS[pkg.substringAfterLast('.')] ?: ("package_variant_closed" to "fg")
	val c = Theme.colors
	val color = when (tone) {
		"primary" -> c.primary; "pink" -> c.pink; "green" -> c.green; "blue" -> c.blue; "red" -> c.red; "amber" -> c.amber; "cyan" -> c.cyan
		else -> c.fg
	}
	Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp)).background(c.surface2), contentAlignment = Alignment.Center) {
		Glyph(icon, size * 0.52f, color)
	}
}

private fun mb(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${(bytes / 1_000_000).coerceAtLeast(1)} MB"
private fun day(ms: Long) = SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(ms))
private fun stamp(ms: Long) = SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH).format(Date(ms))
private fun build(a: StoreApp) = "Build ${a.version.ifEmpty { a.code.toString() }}"

private enum class AppsPage { Detail, Settings, Installed }

@Composable
fun AppsScreen(app: App) {
	val store = app.appStore
	val apps by store.apps.collectAsState()
	val installed by store.installed.collectAsState()
	val jobs by store.jobs.collectAsState()
	val scope = rememberCoroutineScope()
	var page by rememberSaveable { mutableStateOf<AppsPage?>(null) }
	var detail by rememberSaveable { mutableStateOf<String?>(null) }
	var asking by remember { mutableStateOf<List<StoreApp>?>(null) }
	LaunchedEffect(Unit) { store.refresh() }

	fun install(list: List<StoreApp>) {
		if (store.canInstall()) store.install(list) else asking = list
	}

	var fromInstalled by rememberSaveable { mutableStateOf(false) }
	when (page) {
		AppsPage.Detail -> apps.firstOrNull { it.pkg == detail }?.let { a -> return AppDetail(app, a, ::install) { page = if (fromInstalled) AppsPage.Installed else null } }
		AppsPage.Settings -> return AppSettings(app) { page = null }
		AppsPage.Installed -> return InstalledList(app, { page = null }) { pkg -> detail = pkg; fromInstalled = true; page = AppsPage.Detail }
		null -> {}
	}
	val updates = store.updates()
	val missing = apps.filter { it.pkg !in installed }
	val upToDate = apps.filter { a -> installed[a.pkg]?.let { !store.isNew(a, it) } == true }
	Body(onRefresh = { scope.launch { store.refresh() } }) {
		Head("Apps") { IconBtn("cog_outline") { page = AppsPage.Settings } }
		val busy = jobs.isNotEmpty()
		if (updates.isNotEmpty() || busy) Row(
			Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.primarySoft).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Column(Modifier.weight(1f)) {
				val current = jobs.entries.firstOrNull { it.value !is AppJob.Waiting }
				Text(if (busy) "Updating ${jobs.size} " + (if (jobs.size == 1) "app" else "apps") else "${updates.size} " + (if (updates.size == 1) "update" else "updates"),
					color = Theme.colors.fg, style = Theme.text(15f, 700))
				Text(when {
					current != null -> (apps.firstOrNull { it.pkg == current.key }?.name ?: "") + " " + jobText(current.value)
					else -> mb(updates.sumOf { it.size })
				}, color = Theme.colors.muted, style = Theme.text(12.5f))
			}
			if (busy) Btn("Stop", { store.stop() }, primary = false, height = 38.dp, size = 13f, padding = 14.dp)
			else Btn("Update all", { install(updates) }, height = 38.dp, size = 13f, padding = 14.dp)
		}
		if (updates.isNotEmpty()) {
			Label("Updates")
			Card(tight = true) {
				for (a in updates) StoreRow(a, "${build(a)} · ${mb(a.size)}", jobs[a.pkg], { detail = a.pkg; fromInstalled = false; page = AppsPage.Detail }) {
					Btn("Update", { install(listOf(a)) }, primary = false, height = 34.dp, size = 13f, padding = 14.dp)
				}
			}
		}
		if (missing.isNotEmpty()) {
			Label("Not installed")
			Card(tight = true) {
				for (a in missing) StoreRow(a, mb(a.size), jobs[a.pkg], { detail = a.pkg; fromInstalled = false; page = AppsPage.Detail }) {
					Btn("Install", { install(listOf(a)) }, primary = false, height = 34.dp, size = 13f, padding = 14.dp)
				}
			}
		}
		if (upToDate.isNotEmpty()) Card(tight = true, modifier = Modifier.padding(top = 12.dp)) {
			ListRow("check_circle_outline", "${upToDate.size} installed", subtitle = { Sub("Up to date") }, onClick = { page = AppsPage.Installed }) { Chevron() }
		}
		if (apps.isEmpty()) Text("No apps on the server yet", Modifier.padding(top = 30.dp).fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(14f))
	}
	asking?.let { list -> AllowSheet(app, { asking = null }) { asking = null; store.install(list) } }
}

private fun jobText(job: AppJob) = when (job) {
	AppJob.Waiting -> "waiting"
	is AppJob.Confirm -> "waits for you"
	is AppJob.Downloading -> "${(job.fill * 100).toInt()} %"
	AppJob.Installing -> "installing"
}

@Composable
private fun StoreRow(a: StoreApp, sub: String, job: AppJob?, onClick: () -> Unit, end: @Composable () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		AppIcon(a.pkg)
		Column(Modifier.weight(1f)) {
			Text(a.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1)
			Text(sub, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		when (job) {
			null -> end()
			AppJob.Waiting -> Text("Waiting", color = Theme.colors.muted, style = Theme.text(12f))
			is AppJob.Downloading -> Row(Modifier.width(92.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Bar(job.fill, Modifier.weight(1f))
				Text("${(job.fill * 100).toInt()} %", color = Theme.colors.muted, style = Theme.text(11.5f))
			}
			AppJob.Installing -> Text("Installing…", color = Theme.colors.muted, style = Theme.text(12f))
			is AppJob.Confirm -> {
				val context = LocalContext.current
				Btn("Confirm", { runCatching { context.startActivity(job.intent) } }, height = 34.dp, size = 13f, padding = 14.dp)
			}
		}
	}
}

@Composable
private fun AppDetail(app: App, a: StoreApp, install: (List<StoreApp>) -> Unit, onBack: () -> Unit) {
	val store = app.appStore
	val installed by store.installed.collectAsState()
	val jobs by store.jobs.collectAsState()
	val mine = installed[a.pkg]
	var auto by remember { mutableStateOf(store.autoFor(a.pkg)) }
	BackHandler(onBack = onBack)
	Body(onRefresh = {}) {
		BackHead("", onBack)
		Row(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
			AppIcon(a.pkg, 64)
			Column {
				Text(a.name, color = Theme.colors.fg, style = Theme.text(22f, 700))
				Text("${build(a)} · ${stamp(a.at)}", color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
		val job = jobs[a.pkg]
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			if (mine != null && a.pkg != app.packageName) Btn("Open", { store.open(a.pkg) }, Modifier.weight(1f), primary = false, height = 46.dp)
			when {
				job is AppJob.Confirm -> {
					val context = LocalContext.current
					Btn("Confirm", { runCatching { context.startActivity(job.intent) } }, Modifier.weight(1f), height = 46.dp)
				}
				job != null -> Btn(jobText(job).replaceFirstChar { it.uppercase() }, {}, Modifier.weight(1f), height = 46.dp, enabled = false)
				mine == null -> Btn("Install", { install(listOf(a)) }, Modifier.weight(1f), height = 46.dp)
				store.isNew(a, mine) -> Btn("Update", { install(listOf(a)) }, Modifier.weight(1f), height = 46.dp)
			}
		}
		val news = a.notes.filter { mine == null || it.first > mine.updated }.ifEmpty { a.notes.take(3) }.take(8)
		if (news.isNotEmpty()) {
			Label(if (mine != null && store.isNew(a, mine)) "What’s new" else "Latest changes")
			Card {
				for ((i, n) in news.withIndex()) {
					if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp), color = Theme.colors.line, thickness = 1.dp)
					Text(day(n.first), color = Theme.colors.muted, style = Theme.text(11.5f))
					Text(n.second, color = Theme.colors.fg, style = Theme.text(13.5f))
				}
			}
		}
		Card(tight = true) {
			if (mine != null) Line("Installed", "Build ${mine.version.ifEmpty { mine.code.toString() }}")
			Line("Size", mb(a.size))
			Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
				Text("Auto-update", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
				Toggle(auto) { auto = it; store.setAutoFor(a.pkg, it) }
			}
			if (mine != null && a.pkg != app.packageName) ListRow("delete_outline", "Uninstall", iconColor = Theme.colors.red, onClick = { store.uninstall(a.pkg) })
		}
	}
}

@Composable
private fun Line(title: String, value: String) {
	Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
		Text(value, color = Theme.colors.muted, style = Theme.text(13f))
	}
}

@Composable
private fun InstalledList(app: App, onBack: () -> Unit, onOpen: (String) -> Unit) {
	val store = app.appStore
	val apps by store.apps.collectAsState()
	val installed by store.installed.collectAsState()
	BackHandler(onBack = onBack)
	Body(onRefresh = {}) {
		BackHead("Installed", onBack)
		Card(tight = true) {
			for (a in apps.filter { x -> installed[x.pkg]?.let { !store.isNew(x, it) } == true }) StoreRow(a, "Build ${installed[a.pkg]?.version.orEmpty()}", null, { onOpen(a.pkg) }) { Chevron() }
		}
	}
}

@Composable
private fun AppSettings(app: App, onBack: () -> Unit) {
	val store = app.appStore
	val checked by store.checked.collectAsState()
	val scope = rememberCoroutineScope()
	var auto by remember { mutableStateOf(store.auto) }
	var wifi by remember { mutableStateOf(store.wifiOnly) }
	var notify by remember { mutableStateOf(store.notifyAfter) }
	val total by store.size.collectAsState()
	BackHandler(onBack = onBack)
	Body(onRefresh = {}) {
		BackHead("Settings", onBack)
		Card(tight = true) {
			ListRow("update", "Auto-update") { Toggle(auto) { auto = it; store.auto = it } }
			ListRow("wifi", "Only on Wi‑Fi") { Toggle(wifi) { wifi = it; store.wifiOnly = it } }
			ListRow("bell_outline", "Notify after updates") { Toggle(notify) { notify = it; store.notifyAfter = it } }
		}
		Label("Widgets")
		Card {
			var alpha by remember { mutableStateOf(app.widgetAlpha) }
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Glyph("opacity", 20f, Theme.colors.muted)
				Text("Background", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
				Text("${(alpha * 100).toInt()} %", color = Theme.colors.muted, style = Theme.text(13f))
			}
			androidx.compose.material3.Slider(
				alpha, { alpha = it }, onValueChangeFinished = { app.widgetAlpha = alpha }, valueRange = 0f..1f, steps = 9,
				colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary, inactiveTrackColor = Theme.colors.surface3),
			)
		}
		Card(tight = true) {
			ListRow("sync", "Check now", subtitle = { Sub(if (checked > 0) "Last ${stamp(checked)}" else "Never") }, onClick = {
				scope.launch {
					if (store.refresh()) app.say(store.updates().size.let { if (it == 0) "Everything up to date" else "$it " + if (it == 1) "update" else "updates" })
					else app.say("The server does not answer")
				}
			})
			if (total > 0) ListRow("package_variant_closed", "On the server", subtitle = { Sub(mb(total)) })
		}
	}
}

/** Android asks once whether netcore may install apps; after the settings the installs start. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllowSheet(app: App, onClose: () -> Unit, onAllowed: () -> Unit) {
	val context = LocalContext.current
	val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
	var sent by remember { mutableStateOf(false) }
	val foreground by app.foreground.collectAsState()
	LaunchedEffect(foreground) { if (sent && foreground && app.appStore.canInstall()) onAllowed() }
	ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, containerColor = Theme.colors.surface) {
		Column(Modifier.padding(start = 22.dp, end = 22.dp, bottom = 30.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Glyph("cellphone_arrow_down", 26f)
				}
				Column {
					Text("Install apps", color = Theme.colors.fg, style = Theme.text(20f, 700))
					Text("Allow netcore in the next screen", Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
				}
			}
			Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Btn("Cancel", onClose, Modifier.weight(1f), primary = false, height = 52.dp, size = 15f)
				Btn("Allow", { sent = true; context.startActivity(app.appStore.allowIntent()) }, Modifier.weight(1f), height = 52.dp, size = 15f)
			}
		}
	}
}
