package dev.pshell.core.ui

import androidx.compose.foundation.layout.navigationBarsPadding

import dev.pshell.lib.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.core.link.LinkView
import dev.pshell.lib.core.Device
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.Session
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
fun DevicesScreen(app: App, shell: Shell, confirmer: Confirmer, onPhone: () -> Unit) {
	val store = app.store
	val devices by store.devices.collectAsState()
	val sessions by store.sessions.collectAsState()
	val pcs by store.pcs.collectAsState()
	val vault by store.vault.collectAsState()
	val views by app.links.views.collectAsState()
	val scope = rememberCoroutineScope()
	rememberMinute()
	var expanded by rememberSaveable { mutableStateOf<String?>(null) }
	var menu by remember { mutableStateOf(false) }
	var renaming by remember { mutableStateOf<Device?>(null) }
	var removing by remember { mutableStateOf<Device?>(null) }
	var ending by remember { mutableStateOf<Session?>(null) }
	var sharing by remember { mutableStateOf<String?>(null) }
	val waiting = vault?.pending?.map { it.device }.orEmpty().toSet()
	val power = pcs.associateBy { it.id }

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { store.refreshDevices() }, bottom = 96) {
			Head("Devices") {
				Box {
					IconBtn("dots_vertical") { menu = true }
					DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2, shape = RoundedCornerShape(16.dp)) {
						DropdownMenuItem({ Text("Sign out", color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
							menu = false
							scope.launch { app.core.logout() }
						}, leadingIcon = { Glyph("logout", 19f) })
					}
				}
			}

			val mine = devices.filter { !it.granted }
			val shared = devices.filter { it.granted }
			// consecutive rows share a card; the open one stands on its own (.expanded)
			@Composable
			fun Rows(list: List<Device>) {
			val groups = mutableListOf<MutableList<Device>>()
			for (device in list) {
				val last = groups.lastOrNull()
				if (device.id == expanded || last == null || last[0].id == expanded) groups.add(mutableListOf(device))
				else last.add(device)
			}
			for (group in groups) {
				val open = group.size == 1 && group[0].id == expanded
				val rows = @Composable {
					for (device in group) {
						val pc = power[device.id]
						DeviceRow(app, device, pc, views[device.id] ?: pc?.let { app.links.view(it, views) }, device.id in waiting, device.id == expanded,
							// this phone opens its own page: what it does with the PCs; a PC granted with view is status only
							onClick = when {
								device.id == app.core.deviceId -> onPhone
								device.granted && (pc == null || !pc.steer) -> null
								else -> ({ expanded = if (expanded == device.id) null else device.id })
							},
							onRename = { renaming = device }, onRemove = { removing = device }, onShare = { sharing = device.id })
					}
				}
				if (open) {
					Column(Modifier.padding(vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface2).padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 12.dp)) {
						rows()
						Quick(app, shell, group[0], power[group[0].id], views[group[0].id] ?: power[group[0].id]?.let { app.links.view(it, views) },
							onRename = { renaming = group[0] }, onRemove = { removing = group[0] }, onShare = { sharing = group[0].id })
					}
					Spacer(Modifier.height(8.dp))
				} else Card(tight = true) { rows() }
			}
			}
			Rows(mine)
			if (shared.isNotEmpty()) {
				Label("Shared with you")
				Rows(shared)
			}

			if (sessions.isNotEmpty()) {
				Label("Sessions")
				Card(tight = true) {
					for (session in sessions) {
						val now = System.currentTimeMillis() / 1000.0
						val seen = session.lastSeen ?: session.created
						ListRow(
							"account_circle_outline", listOf(session.browser, session.ip).filter { it.isNotBlank() }.joinToString(" · "),
							subtitle = { Sub(if (session.current) "This device" else if (seen != null && now - seen < 120) "Active now" else Format.ago(seen)) },
							onClick = { ending = session },
						) { Chevron() }
					}
				}
			}
		}

		// .fab
		Row(
			Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 18.dp, bottom = dev.pshell.lib.ui.DockSpace).height(56.dp)
				.shadow(12.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary)
				.clickable { shell.scan { text -> store.message.value = text } }.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("qrcode_scan", 22f, Theme.colors.onPrimary)
			Text("Pair", color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
		}
	}

	renaming?.let { device ->
		var name by remember(device.id) { mutableStateOf(device.name) }
		Ask("Rename", "Save", onConfirm = {
			renaming = null
			confirmer.run {
				app.core.call("PATCH", "/api/devices/${device.id}", JsonObject(mapOf("name" to JsonPrimitive(name.trim()))))
				store.refreshDevices()
			}
		}, onDismiss = { renaming = null }, enabled = name.isNotBlank()) {
			Field(name, { name = it.take(64) }, device.name)
		}
	}
	removing?.let { device ->
		Ask("Remove ${device.name}?", "Remove", onConfirm = {
			removing = null
			if (expanded == device.id) expanded = null
			confirmer.run {
				app.core.call("DELETE", "/api/devices/${device.id}")
				store.refreshDevices()
			}
		}, onDismiss = { removing = null })
	}
	sharing?.let { id ->
		devices.firstOrNull { it.id == id }?.let { device -> ShareSheet(app, device, power[id], confirmer) { sharing = null } }
	}
	ending?.let { session ->
		Ask(if (session.current) "Sign out?" else "End session?", if (session.current) "Sign out" else "End", onConfirm = {
			ending = null
			if (session.current) scope.launch { app.core.logout() }
			else confirmer.run {
				app.core.call("DELETE", "/api/sessions/${session.id}")
				store.refreshDevices()
			}
		}, onDismiss = { ending = null })
	}
}

@Composable
private fun DeviceRow(
	app: App, device: Device, pc: Pc?, view: LinkView?, waiting: Boolean, open: Boolean,
	onClick: (() -> Unit)?, onRename: () -> Unit, onRemove: () -> Unit, onShare: () -> Unit,
) {
	var menu by remember { mutableStateOf(false) }
	val self = device.id == app.core.deviceId
	val online = pc?.online ?: device.online
	val (dot, text) = when {
		self -> DotState.On to "This device"
		waiting -> DotState.Warn to "Waiting for the vault"
		view?.locked != null -> DotState.On to if (view.locked == true) "Awake · locked" else "Awake · unlocked"
		pc != null && pc.online -> DotState.On to listOf("Awake", pc.ip, if (pc.ip.startsWith("10.8.")) "VPN" else if (pc.ip.isNotEmpty()) "LAN" else "")
			.filter { it.isNotEmpty() }.joinToString(" · ")
		pc != null && pc.waking -> DotState.Warn to "Waking"
		online -> DotState.On to "Online"
		pc != null -> DotState.Off to "Asleep"
		else -> DotState.Off to Format.ago(device.lastSeen)
	}
	Box {
		ListRow(
			Format.kindIcon(device.kind), device.name,
			subtitle = {
				Dot(dot)
				Sub(if (device.granted && device.member.isNotEmpty()) "$text · from ${device.member}" else text)
			},
			onClick = onClick, onLongClick = if (device.granted) null else ({ menu = true }),
			padding = if (open) PaddingValues(start = 10.dp, end = 10.dp, top = 11.dp, bottom = 6.dp) else PaddingValues(horizontal = 10.dp, vertical = 11.dp),
		) {
			if (device.granted) AccessBadge(device.access) else Badge(Format.kind(device.kind))
		}
		DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2, shape = RoundedCornerShape(16.dp)) {
			DropdownMenuItem({ Text("Share", color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
				menu = false
				onShare()
			}, leadingIcon = { Glyph("share_variant_outline", 19f) })
			DropdownMenuItem({ Text("Rename", color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
				menu = false
				onRename()
			}, leadingIcon = { Glyph("pencil_outline", 19f) })
			DropdownMenuItem({ Text("Remove", color = Theme.colors.red, style = Theme.text(14.5f)) }, {
				menu = false
				onRemove()
			}, leadingIcon = { Glyph("delete_outline", 19f, Theme.colors.red) })
		}
	}
}

/** `.quick`: the open row's actions */
@Composable
private fun Quick(app: App, shell: Shell, device: Device, pc: Pc?, view: LinkView?, onRename: () -> Unit, onRemove: () -> Unit, onShare: () -> Unit) {
	val links = app.links
	val link = links.link(device.id) ?: pc?.let { links.forPc(it) }
	var finding by remember { mutableStateOf(false) }
	Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		if (device.kind == "pc" || device.kind == "laptop") {
			QuickAction("content_paste", "Clipboard", view?.clipboard == true) { link?.let { links.clipboard(it, shell.clipboardText()) } }
			QuickAction("file_send_outline", "Send", view?.files == true) { link?.let { target -> shell.pickFiles { links.send(target, it) } } }
			Box(Modifier.weight(1f)) {
				QuickAction("crosshairs_gps", "Find", view?.find == true, onLongClick = if (view?.canFindPointer == true) ({ finding = true }) else null) {
					link?.let { links.find(it) }
				}
				DropdownMenu(finding, { finding = false }, containerColor = Theme.colors.surface2, shape = RoundedCornerShape(16.dp)) {
					DropdownMenuItem({ Text("Find", color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
						finding = false
						link?.let { links.find(it) }
					}, leadingIcon = { Glyph("crosshairs_gps", 19f) })
					DropdownMenuItem({ Text("Pointer", color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
						finding = false
						link?.let { links.pointer(it) }
					}, leadingIcon = { Glyph("cursor_default_outline", 19f) })
				}
			}
			val awake = view?.linked == true || pc?.online == true
			val steer = pc?.steer != false
			if (pc != null && !awake) QuickAction("power_plug", "Wake", steer && !pc.waking) { app.store.wake(pc) }
			else QuickAction("lock_outline", "Lock", view?.canLock == true || (steer && pc?.online == true)) {
				if (pc != null) app.store.lock(pc) else link?.let { links.lock(it) }
			}
			if (!device.granted) QuickAction("share_variant_outline", "Share", true, onClick = onShare)
		} else {
			QuickAction("pencil_outline", "Rename", true, onClick = onRename)
			QuickAction("delete_outline", "Remove", true, onClick = onRemove)
			QuickAction("share_variant_outline", "Share", true, onClick = onShare)
			Spacer(Modifier.weight(1f))
		}
	}
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.QuickAction(icon: String, label: String, enabled: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) =
	QuickTile(Modifier.weight(1f), icon, label, enabled, onLongClick, onClick)

@Composable
private fun androidx.compose.foundation.layout.BoxScope.QuickAction(icon: String, label: String, enabled: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) =
	QuickTile(Modifier.fillMaxWidth(), icon, label, enabled, onLongClick, onClick)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun QuickTile(modifier: Modifier, icon: String, label: String, enabled: Boolean, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(16.dp)).combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick).alpha(if (enabled) 1f else 0.4f),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface3), contentAlignment = Alignment.Center) {
			Glyph(icon, 21f)
		}
		Text(label, color = Theme.colors.muted, style = Theme.text(11.5f))
	}
}
