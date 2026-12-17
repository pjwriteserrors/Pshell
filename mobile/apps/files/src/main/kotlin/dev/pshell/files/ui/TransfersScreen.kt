package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Format
import dev.pshell.files.data.Kind
import dev.pshell.files.data.Line
import dev.pshell.files.data.Repo
import dev.pshell.files.data.obj
import dev.pshell.files.work.FetchWorker
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.PageHeader
import androidx.compose.foundation.layout.navigationBarsPadding
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Theme

/** Transfers: the PCs and the NAS, then what goes between them and the phone, the PC's downloads and torrents (filter chips); Send. */
@Composable
fun TransfersScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val views by repo.pcsViews.collectAsState()
	val running by repo.transfers.running.collectAsState()
	val mine by repo.transfers.recent.collectAsState()
	val transferPc by repo.transferPc.collectAsState()
	val downloads by repo.downloads.collectAsState()
	val torrents by repo.torrents.collectAsState()
	val magnet by repo.magnet.collectAsState()
	val names = pcs.associate { it.id to it.name }
	val lines = Repo.recent(views.filterKeys { id -> pcs.any { it.id == id && it.linked } }, names, mine)
	val pc = Repo.choose(transferPc, pcs)
	val browser = downloads.items.filter { !it.torrent }
	val filter = nav.transfers
	val all = filter == TransferFilter.All
	val now = views.flatMap { (id, view) -> view.running.map { id to it } }
	val devices = filter == TransferFilter.Devices || all
	val showDownloads = filter == TransferFilter.Downloads || all && browser.isNotEmpty()
	val showTorrents = filter == TransferFilter.Torrents || all && !torrents?.list.isNullOrEmpty()
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
			PageHeader(tr("Transfers"), actions = if (pc != null) listOf(HeaderAction("plus") { addTorrent(app, nav, pc.id) }) else emptyList())
			// `.devs`
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				for (one in pcs) Device(pcIcon(one), one.name, if (one.linked) tr("Online") else Repo.offline(one), one.linked) { repo.select(one.id); nav.go(TabId.Files) }
				Device("nas", "NAS", tr("Files"), null) { repo.select(Repo.NAS); nav.go(TabId.Files) }
			}
			ChipRow {
				for (each in TransferFilter.entries) Pill(tr(each.label), on = filter == each) { nav.transfers = each }
			}
			if (devices && (now.isNotEmpty() || running.isNotEmpty())) {
				Label(tr("Now"))
				Card(tight = true) {
					for ((id, transfer) in now) {
						val here = views[id]?.name?.ifEmpty { null } ?: names[id].orEmpty()
						val (from, to) = if (transfer.direction == "in") transfer.peerName to here else here to transfer.peerName
						val left = (if (transfer.count > 1) tr("%d of %d", transfer.files, transfer.count) + " · " else "") + Format.of(transfer.done, transfer.size)
						Progress(labelName(transfer.label.ifEmpty { "${transfer.count} files" }), transfer.fraction, left, "", icon = if (transfer.count > 1) "folder_multiple_outline" else Kind.of(transfer.label, "").icon,
							sub = { Route(from, to) }) {
							Ctl("close") { repo.act(id, "pcs", "cancel", obj("transfer" to transfer.id)) }
						}
					}
					for (move in running) {
						Progress(labelName(move.label), move.fraction, if (move.size > 0) Format.of(move.done, move.size) else "", "", icon = move.kind.icon, iconColor = kindColor(move.kind),
							sub = { Route(placeName(move.from), placeName(move.to)) }) {
							Ctl("close") { if (move.id.startsWith("up-")) repo.cancel(move.id) else FetchWorker.cancel(app, move.id) }
						}
					}
				}
			}
			if (devices && lines.isNotEmpty()) {
				Label(tr("Recent"))
				Card(tight = true) {
					for (line in lines) RecentLine(app, shell, line)
				}
			}
			if (showDownloads) {
				if (all) Label(tr("Downloads"))
				when {
					pc == null -> EmptyState("download_outline", tr("No PC yet"))
					!pc.linked -> Muted("${pc.name} · ${Repo.offline(pc)}", Modifier.padding(8.dp))
					else -> Browser(app, nav, pc.id, pc.name, browser, downloads.speed)
				}
			}
			if (showTorrents) {
				if (all) Label(tr("Torrents"))
				when {
					pc == null -> EmptyState("magnet", tr("No PC yet"))
					!pc.linked -> Muted("${pc.name} · ${Repo.offline(pc)}", Modifier.padding(8.dp))
					else -> TorrentList(app, nav, pc.id, torrents)
				}
			}
			if (devices && !showDownloads && !showTorrents && now.isEmpty() && running.isEmpty() && lines.isEmpty()) EmptyState("swap_horizontal", tr("Nothing"))
			Gap(if (magnet != null) 260 else 190)
		}
		val link = magnet
		if (link != null && pc != null) MagnetCard(app, pc.id, pc.name, link, torrents?.destination.orEmpty(), Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp))
		// `.fab`
		else Row(
			Modifier.align(Alignment.BottomEnd).padding(18.dp).height(56.dp).shadow(10.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
				.background(Theme.colors.primary).clickable { shell.pickFiles { files -> sendTarget(app, files, nav) } }.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Glyph("upload", 20f, Theme.colors.onPrimary)
			Text(tr("Send"), color = Theme.colors.onPrimary, style = Theme.text(15f, 600))
		}
	}
}

@Composable
private fun Device(icon: String, name: String, state: String, online: Boolean?, onClick: () -> Unit) {
	Column(
		Modifier.width(96.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(12.dp)
			.alpha(if (online == false) 0.6f else 1f),
		verticalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Glyph(icon, 22f, if (online == false) Theme.colors.muted else Theme.colors.primary)
		Text(name, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
			if (online != null) Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) Theme.colors.green else Theme.colors.faint))
			Text(state, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
		}
	}
}

/** cogi → iseeu */
@Composable
private fun Route(from: String, to: String, at: String = "") {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Muted(from)
		Glyph("arrow_right", 13f, Theme.colors.faint)
		Muted(if (at.isEmpty()) to else "$to · $at")
	}
}

@Composable
private fun RecentLine(app: App, shell: Shell, line: Line) {
	val kind = Kind.of(line.label, "")
	val icon = if (line.label.endsWith(" files") || line.label.endsWith(" photos")) "folder_multiple_outline" else kind.icon
	val show: (() -> Unit)? = when {
		line.uri.isNotEmpty() -> ({ shell.openUri(line.uri, line.label) })
		line.path.isNotEmpty() && line.pc.isNotEmpty() -> ({ Actions.reveal(app, line.pc, line.path) })
		else -> null
	}
	ListRow(icon, labelName(line.label), iconColor = if (line.failed) Theme.colors.red else kindColor(kind), subtitle = { Route(placeName(line.from), placeName(line.to), Format.time(line.at)) }, onClick = show) {
		if (line.failed) Glyph("alert_circle_outline", 20f, Theme.colors.red)
		else if (show != null) Glyph("folder_eye_outline", 20f, Theme.colors.muted)
	}
}
