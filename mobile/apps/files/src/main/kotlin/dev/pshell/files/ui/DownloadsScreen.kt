package dev.pshell.files.ui

import androidx.compose.runtime.remember

import androidx.compose.foundation.layout.height

import androidx.compose.runtime.LaunchedEffect

import androidx.compose.runtime.mutableStateListOf

import androidx.compose.foundation.layout.navigationBarsPadding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Download
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Format
import dev.pshell.files.data.Kind
import dev.pshell.files.data.Move
import dev.pshell.files.data.Repo
import dev.pshell.files.data.Torrent
import dev.pshell.files.data.obj
import dev.pshell.files.work.FetchWorker
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme

/** Mockup screens 4 and 5: the PC's downloads live, its torrents, what came to the phone; a shared magnet as a card. */
@Composable
fun DownloadsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val downloads by repo.downloads.collectAsState()
	val torrents by repo.torrents.collectAsState()
	val magnet by repo.magnet.collectAsState()
	val running by repo.transfers.running.collectAsState()
	val recent by repo.transfers.recent.collectAsState()
	val pc = Repo.choose(selected.takeIf { it != Repo.PHONE }.orEmpty(), pcs)
	val browser = downloads.items.filter { !it.torrent }
	val torrentList = torrents?.list.orEmpty()
	val toPhone = running.filter { it.to == "Phone" }
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
			TabHead("Downloads") { if (pc != null) IconBtn("plus") { addTorrent(app, nav, pc.id) } }
			if (pcs.size > 1) PcChips(pcs, selected, phone = false) { repo.select(it) }
			ChipRow {
				Pill("Browser · ${browser.count { !it.done }}", on = nav.downloads == DownloadsView.Browser) { nav.downloads = DownloadsView.Browser }
				Pill("Torrents · ${torrentList.size}", on = nav.downloads == DownloadsView.Torrents, icon = "magnet") { nav.downloads = DownloadsView.Torrents }
				Pill("Phone", on = nav.downloads == DownloadsView.Phone, icon = "cellphone", count = if (toPhone.isNotEmpty()) toPhone.size.toString() else "") { nav.downloads = DownloadsView.Phone }
			}
			when {
				nav.downloads == DownloadsView.Phone -> Phone(app, shell, toPhone, recent.filter { it.to == "Phone" })
				pc == null -> Muted("No PC yet", Modifier.padding(8.dp))
				!pc.linked -> Muted("${pc.name} · ${Repo.offline(pc)}", Modifier.padding(8.dp))
				nav.downloads == DownloadsView.Browser -> Browser(app, nav, pc.id, pc.name, browser, downloads.speed)
				else -> TorrentList(app, nav, pc.id, torrents)
			}
			Gap(if (magnet != null) 220 else 120)
		}
		val link = magnet
		if (link != null && pc != null) MagnetCard(app, pc.id, pc.name, link, torrents?.destination.orEmpty(), Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp))
	}
}

/** the running download as the hero: the speed big, a live curve of the last minute, the file */
@Composable
private fun SpeedHero(speed: Double, about: String, item: Download?) {
	val history = remember { mutableStateListOf<Float>() }
	LaunchedEffect(speed) {
		history += speed.toFloat()
		while (history.size > 40) history.removeAt(0)
	}
	dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp)) {
		dev.pshell.lib.ui.Label(about, icon = "download")
		val (value, unit) = Format.speed(speed).let { it.substringBeforeLast(' ') to it.substringAfterLast(' ', "") }
		dev.pshell.lib.ui.BigNumber(value, Modifier.padding(top = 8.dp), unit = unit.takeIf { it != value })
		val line = Theme.colors.primary
		if (history.size > 1) androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(54.dp).padding(top = 10.dp)) {
			val top = history.max().coerceAtLeast(1f)
			val step = size.width / (history.size - 1)
			val path = androidx.compose.ui.graphics.Path()
			history.forEachIndexed { i, v -> val x = i * step; val y = size.height * (1f - v / top); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
			val area = androidx.compose.ui.graphics.Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
			drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(line.copy(alpha = 0.35f), line.copy(alpha = 0f))))
			drawPath(path, line, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
		}
		if (item != null) {
			Text(item.name, Modifier.padding(top = 10.dp), color = Theme.colors.fg, style = Theme.text(14f, 650), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
			dev.pshell.lib.ui.KitBar(item.fraction.toFloat(), Modifier.padding(top = 8.dp).fillMaxWidth(), height = 6.dp)
		}
	}
}

/** `.speed`: the big number and what it is */
@Composable
private fun Speed(value: String, about: String) {
	Row(Modifier.padding(start = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(26f, 700))
		Text(about, Modifier.padding(bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(13f))
	}
}

@Composable
private fun Browser(app: App, nav: Nav, pc: String, pcName: String, items: List<Download>, speed: Double) {
	val active = items.filter { !it.done }
	val done = items.filter { it.done }
	SpeedHero(speed, "$pcName · ${active.count { it.running }} running", active.firstOrNull { it.running })
	if (active.isNotEmpty()) Card(tight = true) {
		for (item in active) {
			val kind = Kind.of(item.name, item.mime)
			val left = when {
				item.state == "failed" -> item.error.ifEmpty { "Failed" }
				item.paused -> "Paused · ${Format.of(item.received, item.total)}"
				else -> Format.of(item.received, item.total)
			}
			val right = if (item.running) listOf(Format.speed(item.speed), Format.eta(item.eta)).filter { it.isNotEmpty() }.joinToString(" · ") else ""
			Progress(item.name, item.fraction, left, right, icon = kind.icon, iconColor = kindColor(kind), paused = !item.running) {
				when {
					item.running -> Ctl("pause") { app.repo.act(pc, "downloads", "pause", obj("key" to item.key)) }
					item.state == "failed" -> Unit
					else -> Ctl("play") { app.repo.act(pc, "downloads", "resume", obj("key" to item.key)) }
				}
				Ctl("close") { app.repo.act(pc, "downloads", if (item.state == "failed") "dismiss" else "cancel", obj("key" to item.key)) }
			}
		}
	}
	if (done.isNotEmpty()) {
		Label("Finished")
		Card(tight = true) {
			for (item in done.take(20)) {
				val kind = Kind.of(item.name, item.mime)
				ListRow(kind.icon, item.name, iconColor = kindColor(kind), subtitle = { Sub(listOf(Format.size(item.total.coerceAtLeast(item.received)), Format.time(item.finished)).filter { it.isNotEmpty() }.joinToString(" · ")) },
					onClick = {
						nav.choose(item.name, listOf(
							Choice("monitor_screenshot", "Open on PC") { app.repo.act(pc, "downloads", "open", obj("key" to item.key)) },
							Choice("folder_eye_outline", "Show") { app.repo.act(pc, "downloads", "reveal", obj("key" to item.key)) },
							Choice("cellphone_arrow_down", "To phone") { fetch(app, pc, item) },
							Choice("close", "Remove from the list") { app.repo.act(pc, "downloads", "dismiss", obj("key" to item.key)) },
						))
					}) {
					Ctl("cellphone_arrow_down") { fetch(app, pc, item) }
					Ctl("monitor_screenshot") { app.repo.act(pc, "downloads", "open", obj("key" to item.key)) }
				}
			}
		}
	}
	if (items.isEmpty()) Muted("Nothing downloaded lately", Modifier.padding(8.dp))
}

private fun fetch(app: App, pc: String, item: Download) {
	if (item.path.isEmpty()) return app.repo.say("The file is gone")
	Actions.toPhone(app, pc, listOf(Entry(item.name, item.path, false, item.total.coerceAtLeast(item.received))))
}

@Composable
private fun TorrentList(app: App, nav: Nav, pc: String, torrents: dev.pshell.files.data.Torrents?) {
	if (torrents == null) return Muted("Torrents are off on the PC", Modifier.padding(8.dp))
	val active = torrents.list.count { it.active }
	Speed(Format.speed(torrents.down), "↑ ${Format.speed(torrents.up)} · $active active")
	if (torrents.list.isEmpty()) return Muted("No torrents", Modifier.padding(8.dp))
	Card(tight = true) {
		for (torrent in torrents.list) TorrentRow(app, nav, pc, torrent)
	}
}

@Composable
private fun TorrentRow(app: App, nav: Nav, pc: String, torrent: Torrent) {
	val fraction = if (torrent.finished) null else torrent.progress.toFloat()
	val left = if (torrent.size > 0) Format.of(torrent.done, torrent.size) else "Fetching metadata"
	val right = if (torrent.paused) "Paused" else Format.eta(torrent.eta)
	fun menu() = nav.choose(torrent.name, listOfNotNull(
		if (torrent.paused) Choice("play", "Resume") { app.repo.act(pc, "torrents", "resume", obj("hash" to torrent.hash)) }
		else Choice("pause", "Pause") { app.repo.act(pc, "torrents", "pause", obj("hash" to torrent.hash)) },
		if (!torrent.finished) Choice("sort", if (torrent.sequential) "Sequential off" else "Sequential") {
			app.repo.act(pc, "torrents", "sequential", obj("hash" to torrent.hash, "on" to !torrent.sequential))
		} else null,
		Choice("folder_eye_outline", "Show") { app.repo.act(pc, "torrents", "reveal", obj("hash" to torrent.hash)) },
		Choice("close", "Remove") { app.repo.act(pc, "torrents", "remove", obj("hash" to torrent.hash, "files" to false)) },
		Choice("delete_outline", "Remove with files") { app.repo.act(pc, "torrents", "remove", obj("hash" to torrent.hash, "files" to true)) },
	))
	Progress(torrent.name, fraction, left, right, paused = torrent.paused, sub = {
		if (torrent.seeding) {
			Text("Seeding", color = Theme.colors.green, style = Theme.text(12f))
			Muted("Ratio ${"%.1f".format(torrent.ratio)}")
			Muted("↑ ${Format.speed(torrent.up)}")
		} else {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Glyph("account_multiple_outline", 13f, Theme.colors.muted)
				Muted("${torrent.seeds} seeds")
			}
			Muted("↓ ${Format.speed(torrent.down)}")
			if (torrent.sequential) Muted("Sequential") else if (torrent.up > 0) Muted("↑ ${Format.speed(torrent.up)}")
		}
		if (torrent.error.isNotEmpty()) Text(torrent.error, color = Theme.colors.red, style = Theme.text(12f), maxLines = 1)
	}) {
		when {
			torrent.finished -> Ctl("dots_vertical") { menu() }
			torrent.paused -> Ctl("play") { app.repo.act(pc, "torrents", "resume", obj("hash" to torrent.hash)) }
			else -> Ctl("pause") { app.repo.act(pc, "torrents", "pause", obj("hash" to torrent.hash)) }
		}
		if (!torrent.finished) Ctl("dots_vertical") { menu() }
	}
}

/** What the PCs sent to the phone: under way, then done (they open here). */
@Composable
private fun Phone(app: App, shell: Shell, running: List<Move>, done: List<Move>) {
	if (running.isNotEmpty()) Card(tight = true) {
		for (move in running) Progress(move.label, move.fraction, if (move.size > 0) Format.of(move.done, move.size) else "", move.from,
			icon = move.kind.icon, iconColor = kindColor(move.kind)) {
			Ctl("close") { FetchWorker.cancel(app, move.id) }
		}
	}
	if (done.isNotEmpty()) {
		Label("Finished")
		Card(tight = true) {
			for (move in done) ListRow(move.kind.icon, move.label, iconColor = kindColor(move.kind),
				subtitle = { Sub(listOf(if (move.state == Move.FAILED) move.error.ifEmpty { "Failed" } else Format.size(move.size), move.from, Format.time(move.at)).filter { it.isNotEmpty() }.joinToString(" · ")) },
				onClick = { if (move.uri.isNotEmpty()) shell.openUri(move.uri, move.label) })
		}
	}
	if (running.isEmpty() && done.isEmpty()) Muted("Nothing came to the phone yet", Modifier.padding(8.dp))
}

/** `.float`: a magnet (shared, or from a link) to add on the PC. */
@Composable
private fun MagnetCard(app: App, pc: String, pcName: String, link: String, destination: String, modifier: Modifier) {
	Row(
		modifier.padding(12.dp).fillMaxWidth().shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface3).padding(14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph("magnet", 22f, Theme.colors.primary)
		Column(Modifier.weight(1f)) {
			Text("Add torrent on $pcName", color = Theme.colors.fg, style = Theme.text(14f, 700))
			Text(listOf(Format.torrentName(link), Format.short(destination, destination.substringBeforeLast("/Downloads", ""))).filter { it.isNotEmpty() }.joinToString(" · "),
				color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Btn("Add", { app.repo.addTorrent(pc, link) }, height = 36.dp, size = 13f, padding = 14.dp)
	}
}

/** `+`: a magnet or torrent link typed or pasted. */
private fun addTorrent(app: App, nav: Nav, pc: String) {
	nav.ask = Asking("Add torrent", "", "Add", "Magnet or torrent link") { text ->
		if (Format.isTorrent(text)) app.repo.addTorrent(pc, text) else app.repo.say("Not a magnet or torrent link")
	}
}
