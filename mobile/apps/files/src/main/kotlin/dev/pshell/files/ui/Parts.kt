package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Kind
import dev.pshell.files.data.Repo
import dev.pshell.files.data.idArg
import dev.pshell.files.data.obj
import dev.pshell.files.work.FetchWorker
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.PcState
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

// The pieces of docs/mockups/files-app.html this app has beyond :lib:ui.

/** The colour of a kind's icon, as the mockup's `.ic.*` */
@Composable
fun kindColor(kind: Kind): Color = when (kind) {
	Kind.Folder -> Theme.colors.primary
	Kind.Image -> Theme.colors.blue
	Kind.Video -> Theme.colors.pink
	Kind.Audio -> Theme.colors.cyan
	Kind.Pdf -> Theme.colors.red
	Kind.Archive -> Theme.colors.amber
	Kind.Disc -> Theme.colors.fg
	else -> Theme.colors.muted
}

/** A tag's colour: a role of the shell's palette (FileLibrary.colorOf). */
@Composable
fun tagColor(role: String): Color = when (role) {
	"danger" -> Theme.colors.red
	"warning" -> Theme.colors.amber
	"success" -> Theme.colors.green
	"secondary" -> Theme.colors.blue
	"tertiary" -> Theme.colors.pink
	"text" -> Theme.colors.muted
	else -> Theme.colors.primary
}

/** `.chip` that can be on, with an optional leading icon or dot and a trailing count. */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, dot: Color? = null, count: String = "", live: Boolean? = null, onClick: () -> Unit = {}) {
	Row(
		Modifier.height(34.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
	) {
		if (dot != null) Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
		if (icon != null) Glyph(icon, 16f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(13f, if (on) 600 else 400), maxLines = 1)
		if (count.isNotEmpty()) Text(count, color = Theme.colors.muted, style = Theme.text(12f))
		if (live != null) Box(Modifier.size(7.dp).clip(CircleShape).background(if (live) Theme.colors.green else Theme.colors.faint))
	}
}

@Composable
fun ChipRow(content: @Composable RowScope.() -> Unit) {
	Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

fun pcIcon(pc: PcState): String = if (pc.kind == "laptop") "laptop" else "monitor"

/** `.pcsel`: the member's PCs (and the phone) to look at. */
@Composable
fun PcChips(pcs: List<PcState>, selected: String, phone: Boolean, nas: Boolean = false, onSelect: (String) -> Unit) {
	val shown = Repo.choose(selected, pcs)?.id
	ChipRow {
		for (pc in pcs) Pill(pc.name, on = selected != Repo.PHONE && selected != Repo.NAS && pc.id == shown, icon = pcIcon(pc), live = pc.linked) { onSelect(pc.id) }
		if (nas) Pill("NAS", on = selected == Repo.NAS, icon = "nas") { onSelect(Repo.NAS) }
		if (phone) Pill(tr("Phone"), on = selected == Repo.PHONE, icon = "cellphone") { onSelect(Repo.PHONE) }
	}
}

/** A file's icon tile, or its thumbnail when there is one. */
@Composable
fun FileTile(app: App, pc: String, entry: Entry, size: Int = 42) {
	Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
		val picture = if (entry.kind.thumbnailed && pc.isNotEmpty()) thumbOf(app, pc, entry) else null
		if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
		else Glyph(entry.kind.icon, size / 2f, kindColor(entry.kind))
	}
}

/** The thumbnail of a PC's file as it loads (null while it does, or when there is none). */
@Composable
fun thumbOf(app: App, pc: String, entry: Entry): ImageBitmap? {
	val key = app.thumbs.keyOf(pc, entry)
	var picture by remember(key) { mutableStateOf(app.thumbs.peek(key)) }
	if (picture == null) LaunchedEffect(key) { picture = app.thumbs.of(pc, entry) }
	return picture
}

/** A download, torrent or transfer: `.dl` with its bar and two meta lines. */
@Composable
fun Progress(
	title: String, fraction: Float?, left: String, right: String, icon: String? = null, iconColor: Color = Theme.colors.fg,
	paused: Boolean = false, sub: (@Composable RowScope.() -> Unit)? = null, controls: @Composable RowScope.() -> Unit = {},
) {
	Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			if (icon != null) Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
				Glyph(icon, 21f, iconColor)
			}
			Column(Modifier.weight(1f)) {
				Text(title, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (sub != null) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = sub)
			}
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp), content = controls)
		}
		if (fraction != null) {
			Bar(fraction, Modifier.fillMaxWidth().padding(top = 10.dp), if (paused) Theme.colors.faint else Theme.colors.primary)
			Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
				Text(left, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
				Text(right, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			}
		}
	}
}

/** `.ctl span`: a small round button */
@Composable
fun Ctl(icon: String, color: Color = Theme.colors.fg, onClick: () -> Unit) {
	Box(Modifier.size(34.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, 17f, color)
	}
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
	Text(text, modifier, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The sheets over everything: a file's, or a list to choose from. */
@Composable
fun Sheets(app: App, shell: Shell, nav: Nav) {
	when (val sheet = nav.sheet) {
		is Sheet.File -> dev.pshell.lib.ui.KitSheet({ nav.sheet = null }) { FileSheet(app, shell, nav, sheet.pc, sheet.entry) }
		is Sheet.Choose -> dev.pshell.lib.ui.KitSheet({ nav.sheet = null }, sheet.title.ifEmpty { null }, scroll = false) { ChooseSheet(nav, sheet) }
		null -> Unit
	}
}

@Composable
private fun ChooseSheet(nav: Nav, sheet: Sheet.Choose) {
	Column(Modifier.verticalScroll(rememberScrollState())) {
		for (choice in sheet.choices) {
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { nav.sheet = null; choice.run() }.padding(horizontal = 8.dp, vertical = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				if (choice.color.isNotEmpty()) Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(11.dp).clip(CircleShape).background(tagColor(choice.color))) }
				else Glyph(choice.icon, 22f, Theme.colors.muted)
				Column(Modifier.weight(1f)) {
					Text(choice.label, color = Theme.colors.fg, style = Theme.text(15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					if (choice.sub.isNotEmpty()) Muted(choice.sub)
				}
			}
		}
	}
}

/** A dialog that asks for a name. */
@Composable
fun AskText(asking: Asking, dismiss: () -> Unit) {
	var text by remember(asking) { mutableStateOf(asking.start) }
	Ask(asking.title, asking.confirm, { val value = text.trim(); dismiss(); if (value.isNotEmpty()) asking.done(value) }, dismiss, enabled = text.isNotBlank()) {
		Field(text, { text = it }, asking.placeholder, onDone = { val value = text.trim(); dismiss(); if (value.isNotEmpty()) asking.done(value) })
	}
}

@Composable
fun Gap(height: Int) = Spacer(Modifier.height(height.dp))

/**
 * What can be done with files of a PC, from the file sheet, the selection
 * bar, a finished download or a shelf: each through the PC's topics.
 */
object Actions {
	fun toPhone(app: App, pc: String, entries: List<Entry>) {
		val files = entries.filter { !it.dir }
		if (files.isEmpty()) return app.repo.say(tr("Folders cannot be fetched"))
		for (entry in files) FetchWorker.start(app, pc, app.repo.name(pc), entry.name, entry.size, path = entry.path)
		app.repo.say(if (files.size == 1) tr("%s comes to the phone", files[0].name) else tr("%d files come to the phone", files.size))
	}

	fun openOnPc(app: App, pc: String, entry: Entry) = app.repo.act(pc, "library", "open", obj("path" to entry.path), tr("Opened on %s", app.repo.name(pc)))

	fun reveal(app: App, pc: String, path: String) = app.repo.act(pc, "library", "reveal", obj("path" to path), tr("Shown on %s", app.repo.name(pc)))

	/** Onto a shelf of that PC: the one open, a choice among several, or a new one. */
	fun shelf(app: App, nav: Nav, pc: String, paths: List<String>) {
		val open = app.repo.shelves.value.open
		fun put(id: String?) {
			val args = if (id == null) obj("paths" to JsonArray(paths.map(::JsonPrimitive))) else obj("paths" to JsonArray(paths.map(::JsonPrimitive)), "id" to idArg(id))
			app.repo.act(pc, "shelves", "add", args, if (paths.size == 1) tr("On the shelf") else tr("%d files on the shelf", paths.size))
		}
		when (open.size) {
			0 -> put(null)
			1 -> put(open[0].id)
			else -> nav.choose(tr("Shelf"), open.map { Choice("tray_full", it.name, trn(it.items.size, "%d item", "%d items")) { put(it.id) } } + Choice("plus", tr("New shelf")) { put(null) })
		}
	}

	/** To the phone, another PC (the `pcs` of this one) or a shelf. */
	fun sendTo(app: App, nav: Nav, pc: String, entries: List<Entry>) {
		val repo = app.repo
		val here = repo.name(pc)
		val others = repo.core.pcs.value.filter { it.id != pc }
		val choices = mutableListOf(Choice("cellphone", tr("Phone")) { toPhone(app, pc, entries) })
		for (other in others) choices += Choice(pcIcon(other), other.name, if (other.linked) "" else Repo.offline(other)) {
			app.scope.launch {
				try {
					val known = repo.pcsViews.value[pc]
						?: kotlinx.coroutines.withTimeoutOrNull(8_000) { repo.core.topic(pc, "pcs").first { it != null } }?.let { dev.pshell.files.data.PcsView.of(it) }
					val device = (known?.devices ?: emptyList()).firstOrNull { it.name.equals(other.name, ignoreCase = true) }
						?: return@launch repo.say(tr("%s is not paired with %s", here, other.name))
					repo.call(pc, "pcs", "send", obj("id" to device.id, "paths" to JsonArray(entries.map { JsonPrimitive(it.path) })), 30)
					repo.say(if (entries.size == 1) tr("%s goes to %s", entries[0].name, other.name) else tr("%d files go to %s", entries.size, other.name))
				} catch (error: Exception) {
					repo.say(repo.describe(error))
				}
			}
		}
		choices += Choice("tray_arrow_down", tr("Shelf")) { shelf(app, nav, pc, entries.map { it.path }) }
		nav.choose(tr("Send to"), choices)
	}

	/** A tag on (or off) the files; a new one asked for by name. */
	fun tag(app: App, nav: Nav, pc: String, entries: List<Entry>) {
		val tags = app.repo.library.value?.tags.orEmpty()
		fun toggle(id: String) = app.scope.launch {
			for (entry in entries) runCatching { app.repo.call(pc, "library", "tag", obj("path" to entry.path, "id" to id)) }.onFailure { app.repo.say(app.repo.describe(it)) }
			app.repo.say(tr("Tagged"))
		}
		nav.choose(tr("Tag"), tags.map { tag ->
			val on = entries.isNotEmpty() && entries.all { tag.id in it.tags }
			Choice("tag_outline", tag.name, if (on) tr("Remove") else "", tag.color) { toggle(tag.id) }
		} + Choice("plus", tr("New tag")) {
			nav.ask = Asking(tr("New tag"), "", tr("Add"), tr("Name")) { name ->
				app.scope.launch {
					try {
						val id = app.repo.call(pc, "library", "newTag", obj("name" to name))["id"].str
						if (id.isNotEmpty()) toggle(id)
					} catch (error: Exception) {
						app.repo.say(app.repo.describe(error))
					}
				}
			}
		})
	}

	fun collect(app: App, nav: Nav, pc: String, entries: List<Entry>) {
		val collections = app.repo.library.value?.collections.orEmpty()
		fun toggle(id: String) = app.scope.launch {
			for (entry in entries) runCatching { app.repo.call(pc, "library", "collect", obj("path" to entry.path, "id" to id)) }.onFailure { app.repo.say(app.repo.describe(it)) }
			app.repo.say(tr("Collection changed"))
		}
		nav.choose(tr("Collection"), collections.map { collection ->
			val on = entries.isNotEmpty() && entries.all { collection.id in it.collections }
			Choice("folder_multiple_outline", collection.name, if (on) tr("Remove") else "") { toggle(collection.id) }
		} + Choice("plus", tr("New collection")) {
			nav.ask = Asking(tr("New collection"), "", tr("Add"), tr("Name")) { name ->
				app.scope.launch {
					try {
						val id = app.repo.call(pc, "library", "newCollection", obj("name" to name))["id"].str
						if (id.isNotEmpty()) toggle(id)
					} catch (error: Exception) {
						app.repo.say(app.repo.describe(error))
					}
				}
			}
		})
	}

	fun rename(app: App, nav: Nav, pc: String, entry: Entry, done: (String) -> Unit = {}) {
		nav.ask = Asking(tr("Rename"), entry.name, tr("Rename")) { name ->
			if (name == entry.name) return@Asking
			app.scope.launch {
				try {
					val path = app.repo.call(pc, "library", "rename", obj("path" to entry.path, "name" to name), 30)["path"].str
					app.repo.say(tr("Renamed"))
					done(path)
				} catch (error: Exception) {
					app.repo.say(if (error is dev.pshell.lib.link.LinkError && error.code == "exists") tr("%s already exists", name) else app.repo.describe(error))
				}
			}
		}
	}

	/** A copy into the cache, then to another app. */
	fun share(app: App, shell: Shell, pc: String, entry: Entry, open: Boolean = false) = app.scope.launch {
		try {
			app.repo.say(tr("Fetching %s", entry.name))
			val file = app.repo.cached(pc, entry)
			kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { if (open) shell.openFile(file, entry.name) else shell.share(file, entry.name) }
		} catch (error: Exception) {
			app.repo.say(app.repo.describe(error))
		}
	}
}

