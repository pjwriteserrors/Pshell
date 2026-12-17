package dev.pshell.core.ui

import dev.pshell.lib.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.core.link.LinkView
import dev.pshell.lib.core.Device
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.Session
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Network (docs/mockups/redesign/structure-kit-netcore.html): the server, its
// services, the security log, the devices with this phone first, the sessions.

@Composable
fun NetworkScreen(app: App, shell: Shell, confirmer: Confirmer, onPhone: () -> Unit, onDevice: (String) -> Unit, onSecurity: () -> Unit) {
	val store = app.store
	val devices by store.devices.collectAsState()
	val sessions by store.sessions.collectAsState()
	val pcs by store.pcs.collectAsState()
	val vault by store.vault.collectAsState()
	val views by app.links.views.collectAsState()
	val last by store.lastLogin.collectAsState()
	val scope = rememberCoroutineScope()
	val h24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
	rememberMinute()
	var ending by remember { mutableStateOf<Session?>(null) }
	val waiting = vault?.pending?.map { it.device }.orEmpty().toSet()
	val power = pcs.associateBy { it.id }
	val me = app.core.deviceId

	Body(onRefresh = { store.refreshServer(); store.refreshDevices() }) {
		PageHeader(tr("Network"), actions = listOf(HeaderAction("qrcode_scan") { shell.scan { text -> store.message.value = text } }))
		ServerPart(app)
		SettingsGroup {
			val entry = last
			SettingRow(
				"history", tr("Security"), nav = true, onClick = onSecurity,
				sub = entry?.let { listOf(tr("Last sign-in"), it.who, Format.time(it.at, h24)).filter { s -> s.isNotEmpty() }.joinToString(" · ") },
			)
		}

		val self = devices.firstOrNull { it.id == me }
		val mine = devices.filter { !it.granted && it.id != me }
		val shared = devices.filter { it.granted }
		SettingsGroup(label = tr("Devices")) {
			SettingRow("cellphone", tr("This phone"), sub = self?.name ?: android.os.Build.MODEL, nav = true, onClick = onPhone)
			for (device in mine) {
				val pc = power[device.id]
				DeviceRow(device, pc, views[device.id] ?: pc?.let { app.links.view(it, views) }, device.id in waiting) { onDevice(device.id) }
			}
		}
		if (shared.isNotEmpty()) SettingsGroup(label = tr("Shared with you")) {
			for (device in shared) {
				val pc = power[device.id]
				// a PC granted with view is status only
				DeviceRow(device, pc, views[device.id] ?: pc?.let { app.links.view(it, views) }, false, if (pc == null || !pc.steer) null else ({ onDevice(device.id) }))
			}
		}

		if (sessions.isNotEmpty()) SettingsGroup(label = tr("Sessions")) {
			for (session in sessions) {
				val now = System.currentTimeMillis() / 1000.0
				val seen = session.lastSeen ?: session.created
				SettingRow(
					"account_outline", listOf(session.browser, session.ip).filter { it.isNotBlank() }.joinToString(" · "),
					sub = if (session.current) tr("This device") else if (seen != null && now - seen < 120) tr("Active now") else Format.ago(seen),
					onClick = { ending = session },
				)
			}
		}
	}

	ending?.let { session ->
		ConfirmSheet(if (session.current) tr("Sign out?") else tr("End session?"), if (session.current) tr("Sign out") else tr("End"), onConfirm = {
			ending = null
			if (session.current) scope.launch { app.core.logout() }
			else confirmer.run {
				app.core.call("DELETE", "/api/sessions/${session.id}")
				store.refreshDevices()
			}
		}, onDismiss = { ending = null })
	}
}

/** What a device is doing now, in a few words. */
private fun deviceState(device: Device, pc: Pc?, view: LinkView?, waiting: Boolean): String {
	val text = when {
		waiting -> tr("Waiting for the vault")
		view?.locked != null -> if (view.locked == true) tr("Awake · locked") else tr("Awake · unlocked")
		pc != null && pc.online -> listOf(tr("Awake"), pc.ip, if (pc.ip.startsWith("10.8.")) "VPN" else if (pc.ip.isNotEmpty()) "LAN" else "")
			.filter { it.isNotEmpty() }.joinToString(" · ")
		pc != null && pc.waking -> tr("Waking")
		(pc?.online ?: device.online) -> tr("Online")
		pc != null -> tr("Asleep")
		else -> Format.ago(device.lastSeen)
	}
	return if (device.granted && device.member.isNotEmpty()) tr("%s · from %s", text, device.member) else text
}

@Composable
private fun DeviceRow(device: Device, pc: Pc?, view: LinkView?, waiting: Boolean, onClick: (() -> Unit)?) {
	SettingRow(Format.kindIcon(device.kind), device.name, sub = deviceState(device, pc, view, waiting), nav = onClick != null, onClick = onClick) {
		if (device.granted) AccessBadge(device.access)
	}
}

/**
 * The one sheet of a device (Home's PC cards, Network's rows, the search):
 * what can be done to it now, then Share, Rename, Remove.
 */
@Composable
fun DeviceSheet(app: App, shell: Shell, confirmer: Confirmer, id: String, onClose: () -> Unit) {
	val store = app.store
	val devices by store.devices.collectAsState()
	val pcs by store.pcs.collectAsState()
	val views by app.links.views.collectAsState()
	val vault by store.vault.collectAsState()
	val device = devices.firstOrNull { it.id == id }
	val pc = pcs.firstOrNull { it.id == id }
	val view = views[id] ?: pc?.let { app.links.view(it, views) }
	var renaming by remember { mutableStateOf(false) }
	var removing by remember { mutableStateOf(false) }
	var sharing by remember { mutableStateOf(false) }
	if (device == null && pc == null) {
		androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }
		return
	}
	val name = device?.name ?: pc?.name.orEmpty()
	val kind = device?.kind ?: pc?.kind ?: "pc"
	val own = device != null && !device.granted

	when {
		renaming && device != null -> {
			var text by remember(device.id) { mutableStateOf(device.name) }
			KitSheet({ renaming = false }, tr("Rename")) {
				Field(text, { text = it.take(64) }, device.name)
				Btn(tr("Save"), {
					renaming = false
					onClose()
					confirmer.run {
						app.core.call("PATCH", "/api/devices/${device.id}", JsonObject(mapOf("name" to JsonPrimitive(text.trim()))))
						store.refreshDevices()
					}
				}, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = text.isNotBlank())
			}
		}
		removing && device != null -> ConfirmSheet(tr("Remove %s?", device.name), tr("Remove"), onConfirm = {
			removing = false
			onClose()
			confirmer.run {
				app.core.call("DELETE", "/api/devices/${device.id}")
				store.refreshDevices()
			}
		}, onDismiss = { removing = false })
		sharing && device != null -> ShareSheet(app, device, pc, confirmer) { sharing = false }
		else -> KitSheet(onClose) {
			Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Box(Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Glyph(Format.kindIcon(kind), 22f)
				}
				Column(Modifier.weight(1f)) {
					Text(name, color = Theme.colors.fg, style = Theme.text(20f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
					val state = when {
						pc != null -> pcState(pc, view)
						device != null -> deviceState(device, null, view, vault?.pending?.any { it.device == id } == true)
						else -> ""
					}
					Text(state, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				}
			}
			if (kind == "pc" || kind == "laptop" || pc != null) Quick(app, shell, id, pc, view, device?.granted == true)
			if (own) SettingsGroup(Modifier.padding(top = 8.dp)) {
				SettingRow("share_variant_outline", tr("Share"), nav = true, onClick = { sharing = true })
				SettingRow("pencil_outline", tr("Rename"), onClick = { renaming = true })
				SettingRow("delete_outline", tr("Remove"), danger = true, onClick = { removing = true })
			}
		}
	}
}

/** `.quick`: what can be done to a PC now */
@Composable
private fun Quick(app: App, shell: Shell, id: String, pc: Pc?, view: LinkView?, granted: Boolean) {
	val links = app.links
	val link = links.link(id) ?: pc?.let { links.forPc(it) }
	var finding by remember { mutableStateOf(false) }
	Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		QuickAction("content_paste", tr("Clipboard"), view?.clipboard == true) { link?.let { links.clipboard(it, shell.clipboardText()) } }
		QuickAction("file_send_outline", tr("Send"), view?.files == true) { link?.let { target -> shell.pickFiles { links.send(target, it) } } }
		Box(Modifier.weight(1f)) {
			QuickAction("crosshairs_gps", tr("Find"), view?.find == true, onLongClick = if (view?.canFindPointer == true) ({ finding = true }) else null) {
				link?.let { links.find(it) }
			}
			DropdownMenu(finding, { finding = false }, containerColor = Theme.colors.surface2, shape = RoundedCornerShape(16.dp)) {
				DropdownMenuItem({ Text(tr("Find"), color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
					finding = false
					link?.let { links.find(it) }
				}, leadingIcon = { Glyph("crosshairs_gps", 19f) })
				DropdownMenuItem({ Text(tr("Pointer"), color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
					finding = false
					link?.let { links.pointer(it) }
				}, leadingIcon = { Glyph("cursor_default_outline", 19f) })
			}
		}
		val awake = view?.linked == true || pc?.online == true
		val steer = pc?.steer != false
		if (pc != null && !awake) QuickAction("power_plug", tr("Wake"), steer && !pc.waking) { app.store.wake(pc) }
		else QuickAction("lock_outline", tr("Lock"), view?.canLock == true || (steer && pc?.online == true)) {
			if (pc != null) app.store.lock(pc) else link?.let { links.lock(it) }
		}
	}
}

@Composable
private fun RowScope.QuickAction(icon: String, label: String, enabled: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) =
	QuickTile(Modifier.weight(1f), icon, label, enabled, onLongClick, onClick)

@Composable
private fun BoxScope.QuickAction(icon: String, label: String, enabled: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) =
	QuickTile(Modifier.fillMaxWidth(), icon, label, enabled, onLongClick, onClick)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun QuickTile(modifier: Modifier, icon: String, label: String, enabled: Boolean, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(16.dp)).combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick).alpha(if (enabled) 1f else 0.4f),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph(icon, 21f)
		}
		Text(label, color = Theme.colors.muted, style = Theme.text(11.5f))
	}
}
