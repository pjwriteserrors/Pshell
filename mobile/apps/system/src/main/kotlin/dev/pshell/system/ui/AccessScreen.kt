package dev.pshell.system.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Dot
import dev.pshell.lib.ui.DotState
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Format
import dev.pshell.system.data.Repo
import dev.pshell.system.data.Vpn
import dev.pshell.system.data.obj
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/** The phone's own tunnel (the WireGuard app's): its VPN address, "" when none is up. */
private fun phoneVpn(context: Context): String? {
	val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
	for (network in manager.allNetworks) {
		val caps = manager.getNetworkCapabilities(network) ?: continue
		if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
		val address = manager.getLinkProperties(network)?.linkAddresses?.map { it.address.hostAddress.orEmpty() }?.firstOrNull { '.' in it }
		return address.orEmpty()
	}
	return null
}

/** `vpn status` of [pc], again every [every] ms; null while unknown, the error's words in [error]. */
@Composable
private fun vpnOf(app: App, pc: String?, every: Long, again: Int = 0, error: (String) -> Unit = {}): Vpn? {
	var vpn by remember(pc) { mutableStateOf<Vpn?>(null) }
	if (pc != null) LaunchedEffect(pc, again) {
		while (true) {
			try {
				vpn = Vpn.of(app.repo.call(pc, "vpn", "status", obj(), 30))
				error("")
			} catch (failure: LinkError) {
				error(if (failure.code == "local-only" || failure.code == "not-allowed" || failure.code == "unknown-action") "Update the shell on the PC" else app.repo.describe(failure))
			}
			delay(every)
		}
	}
	return vpn
}

/** Mockup screen 5: the VPN, the PC's SSH logins and virtual machines, its terminal. */
@Composable
fun AccessScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val pc = repo.pc(pcs)
	val context = LocalContext.current
	var mine by remember { mutableStateOf(phoneVpn(context)) }
	LaunchedEffect(Unit) {
		while (true) {
			mine = phoneVpn(context)
			delay(5_000)
		}
	}
	val linked = pc?.takeIf { it.linked }
	val vpn = vpnOf(app, linked?.id, 20_000)
	Screen {
		Head("Access") { if (linked?.on("phone-terminal") == true) IconBtn("console") { nav.push(Page.Terminal(linked.id, "Terminal")) } }
		PcChips(pcs, if (selected == Repo.SERVER) "" else selected, onSelect = repo::select)
		// the phone's tunnel, the server as the PC sees it, every device behind the chevron
		Column(Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(16.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(if (mine != null) Theme.colors.green.copy(alpha = 0.15f) else Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Glyph("vpn", 21f, if (mine != null) Theme.colors.green else Theme.colors.muted)
				}
				Column(Modifier.weight(1f)) {
					Text(if (mine != null) "VPN connected" else "VPN off", color = Theme.colors.fg, style = Theme.text(15f, 700))
					Muted(listOfNotNull(mine?.takeIf { it.isNotEmpty() }, vpn?.serverPing?.takeIf { it >= 0 }?.let { "server ${it.roundToInt()} ms" }).joinToString(" · "))
				}
				Switch(mine != null) { shell.vpnSettings() }
			}
			if (vpn != null) Row(
				Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { nav.push(Page.Vpn) }.padding(vertical = 6.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text("Devices", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13.5f))
				Text("${vpn.online} of ${vpn.clients.size} online", color = Theme.colors.fg, style = Theme.text(13.5f, 600))
				Chevron()
			}
		}
		when {
			pc == null -> Empty("lan", "No PC")
			linked == null -> Empty(pcIcon(pc), "${pc.name} · ${Repo.offline(pc)}")
			else -> {
				if (linked.on("ssh")) Ssh(app, nav, linked)
				if (linked.on("vm-launcher")) Machines(app, nav, linked)
			}
		}
	}
}

@Composable
private fun Ssh(app: App, nav: Nav, pc: PcState) {
	var data by remember(pc.id) { mutableStateOf<JsonElement?>(null) }
	LaunchedEffect(pc.id) { app.core.topic(pc.id, "ssh").collect { data = it } }
	val entries = data["entries"].list
	Label("SSH")
	if (entries.isEmpty()) {
		Muted(if (data == null) "Asking ${pc.name}" else "No saved logins", Modifier.padding(start = 4.dp, bottom = 12.dp))
		return
	}
	val terminal = pc.on("phone-terminal")
	Card(tight = true) {
		for (entry in entries) {
			val id = entry["id"].str
			val name = entry["name"].str
			val login = listOf(entry["user"].str, entry["host"].str).filter { it.isNotEmpty() }.joinToString("@")
			fun here() = nav.push(Page.Terminal(pc.id, name, "cmd=" + android.net.Uri.encode("ssh $login")))
			fun there() = app.repo.act(pc.id, "ssh", "connect", obj("id" to id), "Opened on ${pc.name}")
			ListRow("server_network", name, subtitle = { Sub(login) }, onClick = {
				nav.choose(name, listOfNotNull(
					Choice("folder_outline", "Files") { nav.push(Page.SshFiles(pc.id, id, name)) },
					if (terminal && login.isNotEmpty()) Choice("console", "Terminal here") { here() } else null,
					Choice("monitor", "Open on ${pc.name}") { there() },
				))
			}) {
				Ctl("folder_outline") { nav.push(Page.SshFiles(pc.id, id, name)) }
				Ctl("console", primary = true) { if (terminal && login.isNotEmpty()) here() else there() }
			}
		}
	}
}

private val stepTitles = mapOf("storage" to "Drive", "start" to "Machine", "display" to "Looking Glass")

@Composable
private fun Machines(app: App, nav: Nav, pc: PcState) {
	val repo = app.repo
	var data by remember(pc.id) { mutableStateOf<JsonElement?>(null) }
	LaunchedEffect(pc.id) { app.core.topic(pc.id, "machines").collect { data = it } }
	val vms = data["vms"].list
	Label("Machines")
	when {
		data == null -> Muted("Asking ${pc.name}", Modifier.padding(start = 4.dp, bottom = 12.dp))
		!data["loaded"].bool -> Muted("Looking for machines", Modifier.padding(start = 4.dp, bottom = 12.dp))
		vms.isEmpty() -> Muted(if (data["error"].str.isNotEmpty()) "libvirt does not answer" else "No virtual machines", Modifier.padding(start = 4.dp, bottom = 12.dp))
		else -> Card(tight = true) {
			for (machine in vms) {
				val name = machine["name"].str
				val title = machine["title"].str.ifEmpty { name }
				val running = machine["running"].bool
				val pending = data["pending"][name].str
				val step = if (data["target"].str == name && data["step"].str != "done") data["step"].str else ""
				val failed = step == "failed"
				val launching = step.isNotEmpty() && !failed
				val state = when {
					machine["error"].str.isNotEmpty() -> machine["error"].str
					failed -> "Launch stopped · " + data["failure"].str
					launching -> "Launching · " + (stepTitles[step] ?: step)
					pending == "shutdown" -> "Shutting down"
					pending == "kill" -> "Turning off"
					running -> if (machine["state"].str == "paused") "Paused" else "Running"
					else -> "Off"
				}
				val memory = machine["memory"].num?.takeIf { it > 0 }?.let { "${it.roundToInt()} GB" }
				val busy = launching || pending.isNotEmpty()
				ListRow(
					if (machine["family"].str == "windows") "microsoft_windows" else "linux", title,
					subtitle = {
						Dot(if (running) DotState.On else if (failed) DotState.Warn else DotState.Off)
						Sub(listOfNotNull(state, if (running) memory else null).joinToString(" · "))
					},
					onClick = if (failed) ({
						nav.choose(title, listOf(
							Choice("refresh", "Try again", if (data["authorizing"].bool) "Confirm on the PC" else "") { repo.act(pc.id, "machines", "retry") },
							Choice("close", "Dismiss") { repo.act(pc.id, "machines", "dismiss") },
						))
					}) else null,
				) {
					if (!busy && !failed) {
						if (running) {
							if (machine["lookingGlass"].bool && !data["launching"].bool) Ctl("monitor") { repo.act(pc.id, "machines", "display", obj("name" to name), "$title on ${pc.name}") }
							Ctl("power") {
								nav.choose(title, listOf(
									Choice("power", "Shut down") { repo.act(pc.id, "machines", "shutdown", obj("name" to name)) },
									Choice("power_plug_off", "Force off", "What is not saved is lost", danger = true) { repo.act(pc.id, "machines", "kill", obj("name" to name)) },
								))
							}
						} else Ctl("play", primary = true) { repo.act(pc.id, "machines", "launch", obj("name" to name)) }
					}
				}
			}
		}
	}
}

/** Mockup screen 6: the PC's tunnel, the server and every device in the VPN. */
@Composable
fun VpnPage(app: App, nav: Nav) {
	val repo = app.repo
	val pc = repo.pc()?.takeIf { it.linked }
	var again by remember { mutableIntStateOf(0) }
	var error by remember { mutableStateOf("") }
	var shown by remember { mutableStateOf<Vpn?>(null) }
	val vpn = vpnOf(app, pc?.id, 10_000, again) { error = it } ?: shown
	fun act(action: String, args: kotlinx.serialization.json.JsonObject = obj()) {
		val id = pc?.id ?: return
		app.scope.launch {
			try {
				shown = Vpn.of(repo.call(id, "vpn", action, args, 60))
				again++
			} catch (failure: LinkError) {
				repo.say(if (failure.code == "not-configured") "${pc.name} is not in the VPN" else repo.describe(failure))
			}
		}
	}
	Screen {
		PageHead("VPN", nav::pop) { IconBtn("refresh") { again++ } }
		when {
			pc == null -> Empty("vpn", "No PC is connected")
			vpn == null -> Empty("vpn", error.ifEmpty { "Asking ${pc.name}" })
			else -> {
				Column(Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
						Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(if (vpn.active) Theme.colors.green.copy(alpha = 0.15f) else Theme.colors.surface2), contentAlignment = Alignment.Center) {
							Glyph("vpn", 21f, if (vpn.active) Theme.colors.green else Theme.colors.muted)
						}
						Column(Modifier.weight(1f)) {
							Text(vpn.host.ifEmpty { pc.name }, color = Theme.colors.fg, style = Theme.text(15f, 700))
							Muted(listOf(vpn.address, vpn.network).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { if (vpn.configured) "Down" else "Not in the VPN" })
						}
						Switch(vpn.active, enabled = vpn.configured) { act(if (it) "up" else "down") }
					}
					Kv("Server", listOfNotNull(vpn.serverLan.ifEmpty { vpn.serverAddress }, vpn.serverPing.takeIf { it >= 0 }?.let { "${it.roundToInt()} ms" } ?: "no answer").joinToString(" · "))
					Row(verticalAlignment = Alignment.CenterVertically) {
						Text("Connect on start", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13.5f))
						Switch(vpn.autoconnect, enabled = vpn.configured) { act("autoconnect", obj("on" to it)) }
					}
				}
				if (vpn.clients.isNotEmpty()) {
					Label("Devices")
					Card(tight = true) {
						for (client in vpn.clients.sortedWith(compareByDescending<Vpn.Client> { it.online || it.self }.thenBy { it.name.lowercase() })) {
							Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
								Dot(if (client.online || client.self && vpn.active) DotState.On else if (!client.enabled) DotState.Warn else DotState.Off)
								Column(Modifier.weight(1f)) {
									Text(client.name, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
									Sub(listOf(client.address, if (client.handshake > 0) Format.ago(client.handshake) else "never").filter { it.isNotEmpty() }.joinToString(" · "))
								}
								Text("↓ ${Format.bytes(client.tx)}\n↑ ${Format.bytes(client.rx)}", color = Theme.colors.muted, style = Theme.text(11.5f), textAlign = TextAlign.End)
							}
						}
					}
				}
				for (problem in vpn.problems.filter { it.level != "info" }) AlertBox(
					"alert_outline", problem.text, problem.hint, if (problem.level == "error") Theme.colors.red else Theme.colors.amber,
				)
			}
		}
	}
}

@Composable
private fun Kv(key: String, value: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Text(key, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13.5f))
		Text(value, color = Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1)
	}
}

/** A host's folders, listed by the PC over SSH; files of the phone go there through the PC (`ssh send`). */
@Composable
fun SshFilesPage(app: App, shell: Shell, nav: Nav, page: Page.SshFiles) {
	val repo = app.repo
	var path by remember { mutableStateOf("") }
	var listing by remember { mutableStateOf<JsonElement?>(null) }
	var error by remember { mutableStateOf("") }
	var hidden by remember { mutableStateOf(false) }
	var sending by remember { mutableStateOf("") }
	var version by remember { mutableIntStateOf(0) }
	LaunchedEffect(path, version) {
		error = ""
		try {
			listing = repo.call(page.pc, "ssh", "browse", obj("id" to page.id, "path" to path), 40)
		} catch (failure: LinkError) {
			error = repo.describe(failure)
		}
	}
	val shownPath = listing["path"].str.ifEmpty { path.ifEmpty { "~" } }
	val parent = shownPath.trimEnd('/').substringBeforeLast('/', "")
	BackHandler(path.isNotEmpty() && shownPath != "/") { path = parent.ifEmpty { "/" } }
	fun send() = shell.pickFiles(false) { files ->
		sending = if (files.size == 1) "Sending ${files[0].name}" else "Sending ${files.size} files"
		app.scope.launch {
			try {
				val paths = files.map { file -> app.core.upload(page.pc, file.name, file.input, file.size, file.type)["path"].str }.filter { it.isNotEmpty() }
				val answer = repo.call(page.pc, "ssh", "send", obj("id" to page.id, "dest" to shownPath, "paths" to JsonArray(paths.map(::JsonPrimitive))), 120)
				repo.say(answer["message"].str.ifEmpty { "Copied to ${page.name}" })
				version++
			} catch (failure: Exception) {
				repo.say(repo.describe(failure))
			}
			sending = ""
		}
	}
	Screen {
		PageHead(page.name, nav::pop) {
			IconBtn(if (hidden) "eye_off_outline" else "eye_outline") { hidden = !hidden }
			if (sending.isEmpty()) IconBtn("upload") { send() }
		}
		Muted(shownPath, Modifier.padding(start = 4.dp, bottom = 10.dp))
		ChipRow {
			Pill("Home", on = path.isEmpty(), icon = "home_outline") { path = "" }
			Pill("/", on = shownPath == "/") { path = "/" }
			if (parent.isNotEmpty() && shownPath != "/") Pill("Up", icon = "arrow_up") { path = parent.ifEmpty { "/" } }
		}
		if (sending.isNotEmpty()) Muted(sending, Modifier.padding(start = 4.dp, bottom = 10.dp))
		when {
			error.isNotEmpty() -> Empty("alert_outline", error) { Btn("Try again", { version++ }, primary = false) }
			listing == null -> Empty("folder_outline", "Asking the host")
			else -> {
				val entries = listing["entries"].list.filter { hidden || !it["name"].str.startsWith(".") }
				if (entries.isEmpty()) Empty("folder_outline", "Empty")
				else Card(tight = true) {
					for (entry in entries.sortedWith(compareByDescending<JsonElement> { it["dir"].bool }.thenBy { it["name"].str.lowercase() })) {
						val dir = entry["dir"].bool
						ListRow(
							if (dir) "folder" else "file_outline", entry["name"].str,
							subtitle = if (!dir && entry["size"].long > 0) ({ Sub(Format.bytes(entry["size"].long)) }) else null,
							onClick = if (dir) ({ path = "${shownPath.trimEnd('/')}/${entry["name"].str}" }) else null,
						) { if (dir) Chevron() }
					}
				}
			}
		}
	}
}
