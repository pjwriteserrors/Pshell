package dev.pshell.core.ui

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.pshell.core.App
import dev.pshell.core.link.PcLink
import dev.pshell.core.phone.ClipHistory
import dev.pshell.core.phone.MutedApps
import dev.pshell.core.phone.PhoneNotificationListener
import dev.pshell.core.phone.PhoneSettings
import dev.pshell.core.phone.Unlocks
import dev.pshell.core.phone.json
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Devices › this phone (docs/mockups/netcore-phone-pc.html): what the phone
// does with the PCs, the muted apps, the clipboard history, the fingerprint.

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp), content = content)
}

// ── permissions ─────────────────────────────────────────────────────────────
private class Permission(val label: String, val granted: (Context) -> Boolean, val settings: (Context) -> Intent)

private fun pkg(context: Context) = Uri.parse("package:${context.packageName}")

private val permissions = listOf(
	Permission("Notifications", { PhoneNotificationListener.allowed(it) }) {
		Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
			.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(it, PhoneNotificationListener::class.java).flattenToString())
	},
	Permission("Full screen", { Build.VERSION.SDK_INT < 34 || it.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() }) {
		Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg(it))
	},
	Permission("Over other apps", { Settings.canDrawOverlays(it) }) { Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg(it)) },
	Permission("Battery", { it.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(it.packageName) }) {
		@Suppress("BatteryLife")
		Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg(it))
	},
)

private fun open(context: Context, intent: Intent) {
	val opened = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
	if (!opened) runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg(context)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun PermissionChip(label: String, granted: Boolean, onClick: () -> Unit) {
	val color = if (granted) Theme.colors.green else Theme.colors.amber
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(if (granted) Theme.colors.surface2 else Theme.colors.amber.copy(alpha = 0.14f)).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Glyph(if (granted) "check" else "alert_circle_outline", 15f, color)
		Text(label, color = if (granted) Theme.colors.fg else Theme.colors.amber, style = Theme.text(12.5f), maxLines = 1)
	}
}

/** The apps that open YouTube links, as Android lists them. */
fun videoApps(context: Context): List<Pair<String, String>> =
	context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://youtu.be/dQw4w9WgXcQ")), PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
		.map { it.activityInfo.packageName to it.loadLabel(context.packageManager).toString() }
		.filter { it.first != "android" }
		.distinctBy { it.first }

// ── the page ────────────────────────────────────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneScreen(app: App, onBack: () -> Unit, onMuted: () -> Unit, onClipboard: () -> Unit) {
	val context = LocalContext.current
	var resumed by remember { mutableIntStateOf(0) }
	LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed += 1 }
	val devices by app.store.devices.collectAsState()
	val name = devices.firstOrNull { it.id == app.core.deviceId }?.name ?: Build.MODEL
	val notifications by PhoneSettings.notifications.flow.collectAsState()
	val muted by PhoneSettings.muted.collectAsState()
	val clipboard by PhoneSettings.clipboardToPhone.flow.collectAsState()
	val history by ClipHistory.entries.collectAsState()
	val media by PhoneSettings.mediaControls.flow.collectAsState()
	val step by PhoneSettings.volumeStep.flow.collectAsState()
	val openLinks by PhoneSettings.openLinks.flow.collectAsState()
	val video by PhoneSettings.videoApp.flow.collectAsState()
	val unlock by PhoneSettings.unlockPcs.collectAsState()
	val peers by app.links.peers.collectAsState()
	var picking by remember { mutableStateOf(false) }
	var fingerprint by remember { mutableStateOf(false) }
	val players = remember { videoApps(context) }

	Page {
		BackHeader(tr("This phone"), onBack)
		val granted = remember(resumed) { permissions.map { it.granted(context) } }
		FlowRow(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			permissions.forEachIndexed { index, permission ->
				PermissionChip(tr(permission.label), granted[index]) { open(context, permission.settings(context)) }
			}
		}
		SettingsGroup(label = tr("Notifications")) {
			SettingToggle("bell_outline", tr("On the PC"), notifications, { PhoneSettings.notifications.value = it })
			SettingRow("bell_off_outline", tr("Muted apps"), value = "${muted.size}", nav = true, onClick = onMuted)
		}
		SettingsGroup(label = tr("Clipboard")) {
			SettingToggle("content_paste", tr("PC → phone"), clipboard, { PhoneSettings.clipboardToPhone.value = it })
			SettingRow("history", tr("History"), value = "${history.size}", nav = true, onClick = onClipboard)
		}
		SettingsGroup(label = tr("Media")) {
			SettingToggle("play_box_outline", tr("PC player on the phone"), media, { PhoneSettings.mediaControls.value = it })
			SettingRow("volume_high", tr("Volume keys")) {
				SettingSteps(PhoneSettings.steps.map { "$it %" }, PhoneSettings.steps.indexOf(step), { PhoneSettings.volumeStep.value = PhoneSettings.steps[it] })
			}
		}
		SettingsGroup(label = tr("Links and unlock")) {
			SettingToggle("open_in_new", tr("Open at once"), openLinks, { PhoneSettings.openLinks.value = it })
			SettingRow("youtube", tr("Videos in"), value = players.firstOrNull { it.first == video }?.second ?: tr("Ask"), nav = true, onClick = { picking = true })
			val names = peers.filter { it.device in unlock }.joinToString(", ") { it.name }
			SettingRow("fingerprint", tr("Fingerprint"), value = names.ifEmpty { "–" }, nav = true, onClick = { fingerprint = true })
		}
	}

	if (picking) PickSheet(tr("Videos in"), listOf("") + players.map { it.first }, video.takeIf { v -> players.any { it.first == v } } ?: "",
		{ pkg -> if (pkg.isEmpty()) tr("Ask") else players.firstOrNull { it.first == pkg }?.second ?: pkg }, { PhoneSettings.videoApp.value = it }) { picking = false }
	if (fingerprint) FingerprintSheet(app) { fingerprint = false }
}

/** Per PC: whether it holds this phone's unlock key, and Set up / Remove. */
@Composable
private fun FingerprintSheet(app: App, onClose: () -> Unit) {
	val peers by app.links.peers.collectAsState()
	val views by app.links.views.collectAsState()
	val unlock by PhoneSettings.unlockPcs.collectAsState()
	val busy = remember { mutableStateListOf<String>() }
	val scope = rememberCoroutineScope()
	val pcs = peers.filter { it.kind == "pc" || it.kind == "laptop" }.ifEmpty { peers }
	// what the linked PCs say now
	LaunchedEffect(views.filterValues { it.linked }.keys) {
		for (peer in pcs) {
			val link = app.links.link(peer.device)?.takeIf { it.linked } ?: continue
			runCatching { Unlocks.status(link) }
		}
	}

	fun act(link: PcLink, setUp: Boolean) {
		busy += link.id
		scope.launch {
			try {
				app.links.held {
					if (!link.awaitLinked(10_000)) throw dev.pshell.lib.link.LinkError("offline", "")
					if (setUp) {
						app.say(tr("Confirm it on %s", link.peer.name))
						Unlocks.enroll(link)
					} else Unlocks.remove(link)
				}
			} catch (error: kotlinx.coroutines.CancellationException) {
				throw error
			} catch (error: Exception) {
				app.say(app.links.describe(error))
			} finally {
				busy -= link.id
			}
		}
	}

	KitSheet(onClose, tr("Fingerprint unlock")) {
		for (peer in pcs) {
			val on = peer.device in unlock
			val link = app.links.link(peer.device)
			Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Column(Modifier.weight(1f)) {
					Text(peer.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						Dot(if (on) DotState.On else DotState.Off)
						Text(if (on) tr("Set up") else tr("Not set up"), color = Theme.colors.muted, style = Theme.text(12.5f))
					}
				}
				Btn(
					if (on) tr("Remove") else tr("Set up"), { link?.let { act(it, !on) } }, primary = !on,
					height = 36.dp, size = 13f, padding = 14.dp, enabled = link != null && peer.device !in busy,
				)
			}
		}
	}
}

// ── muted apps ──────────────────────────────────────────────────────────────
@Composable
private fun AppIcon(pkg: String) {
	val context = LocalContext.current
	val icon by produceState<ImageBitmap?>(null, pkg) {
		value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
	}
	Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
		val bitmap = icon
		if (bitmap != null) Image(bitmap, null, Modifier.size(26.dp)) else Glyph("bell_outline", 19f, Theme.colors.muted)
	}
}

@Composable
fun MutedAppsScreen(app: App, onBack: () -> Unit) {
	val context = LocalContext.current
	val seen by PhoneSettings.apps.collectAsState()
	val muted by PhoneSettings.muted.collectAsState()
	var query by remember { mutableStateOf("") }
	val rows = remember(seen, muted) {
		val unseen = (muted - seen.keys).associateWith { pkg ->
			PhoneSettings.Seen(runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg), 0, 0)
		}
		(seen + unseen).entries.sortedWith(compareByDescending<Map.Entry<String, PhoneSettings.Seen>> { it.value.count }.thenBy { it.value.name.lowercase() })
	}
	Page {
		BackHeader(tr("Muted apps"), onBack)
		Field(query, { query = it }, tr("Search apps"), Modifier.padding(bottom = 14.dp), icon = "magnify")
		val shown = rows.filter { query.isBlank() || it.value.name.contains(query.trim(), ignoreCase = true) || it.key.contains(query.trim(), ignoreCase = true) }
		if (shown.isEmpty()) EmptyState("bell_off_outline", tr("No apps"))
		else Card(tight = true) {
			for ((pkg, item) in shown) {
				Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					AppIcon(pkg)
					Column(Modifier.weight(1f)) {
						Text(item.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Sub("${item.count}")
					}
					KitToggle(pkg in muted, { MutedApps.set(pkg, it) })
				}
			}
		}
	}
}

// ── clipboard history ───────────────────────────────────────────────────────
private class Clip(val text: String, val from: String, val at: Long, val local: ClipHistory.Entry?, val pc: String = "", val id: String = "") {
	val key get() = if (local != null) "l:${local.at}:${local.text.hashCode()}" else "p:$pc:$id"
}

/** The PCs' own histories (`clipboard history`), the ones that answer. */
private suspend fun pcHistories(app: App): List<Clip> {
	val out = mutableListOf<Clip>()
	for (peer in app.links.peers.value) {
		val link = app.links.link(peer.device)?.takeIf { it.linked } ?: continue
		val answer = runCatching { link.call("clipboard", "history", json("limit" to 60)) }.getOrNull() ?: continue
		for (entry in answer["entries"].list) {
			if (entry["binary"].bool || entry["preview"].str.isBlank()) continue
			out += Clip(entry["preview"].str, peer.name, ((entry["time"].num ?: 0.0) * 1000).toLong(), null, link.id, entry["id"].str)
		}
	}
	return out
}

private fun copy(context: Context, text: String) {
	runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("pshell", text)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClipboardScreen(app: App, onBack: () -> Unit) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val local by ClipHistory.entries.collectAsState()
	val hidden by ClipHistory.hidden.collectAsState()
	var query by remember { mutableStateOf("") }
	var clearing by remember { mutableStateOf(false) }
	val remote by produceState(emptyList<Clip>()) { value = pcHistories(app) }
	val texts = local.map { it.text }.toSet()
	val clips = (local.map { Clip(it.text, it.from, it.at, it) } + remote.filter { it.text !in texts && "${it.pc}:${it.id}" !in hidden })
		.distinctBy { it.text }.sortedByDescending { it.at }
	rememberMinute()

	Page {
		BackHeader(tr("Clipboard"), onBack, action = if (clips.isEmpty()) null else HeaderAction("delete_sweep_outline") { clearing = true })
		Field(query, { query = it }, tr("Search"), Modifier.padding(bottom = 14.dp), icon = "magnify")
		val shown = clips.filter { ClipHistory.matches(it.text, query) }
		if (shown.isEmpty()) EmptyState("clipboard_text_outline", tr("No clips"))
		else Card(tight = true) {
			for (clip in shown) {
				Column(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).combinedClickable(
						onClick = {
							if (clip.local != null) copy(context, clip.text)
							else scope.launch {
								val link = app.links.link(clip.pc)
								val full = runCatching { link?.call("clipboard", "entry", json("id" to clip.id))?.get("text").str }.getOrNull()
								copy(context, full?.ifEmpty { null } ?: clip.text)
							}
						},
						onLongClick = { if (clip.local != null) ClipHistory.remove(clip.local) else ClipHistory.hide("${clip.pc}:${clip.id}") },
					).padding(10.dp),
				) {
					val code = ClipHistory.looksLikeCode(clip.text)
					Text(
						clip.text, color = Theme.colors.fg, maxLines = 2, overflow = TextOverflow.Ellipsis,
						style = if (code) Theme.text(12.5f).copy(fontFamily = Theme.mono, lineHeight = 17.5.sp) else Theme.text(14f).copy(lineHeight = 19.6.sp),
					)
					Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Glyph(if (clip.from.isEmpty()) "cellphone" else "monitor", 13f, Theme.colors.muted)
						Text(listOf(clip.from.ifEmpty { tr("This phone") }, Format.clock(clip.at / 1000.0)).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
					}
				}
			}
		}
	}

	if (clearing) ConfirmSheet(tr("Clear history?"), tr("Clear"), onConfirm = {
		clearing = false
		ClipHistory.clear()
		remote.forEach { ClipHistory.hide("${it.pc}:${it.id}") }
	}, onDismiss = { clearing = false })
}
