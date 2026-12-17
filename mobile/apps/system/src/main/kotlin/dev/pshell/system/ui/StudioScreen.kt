package dev.pshell.system.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Daily
import dev.pshell.system.data.Look
import dev.pshell.system.data.Repo
import dev.pshell.system.data.obj
import dev.pshell.system.work.DailyWorker
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** "#ff9971" as a colour, null when it is none. */
fun colorOf(text: String): Color? = runCatching { Color(android.graphics.Color.parseColor(text)) }.getOrNull()

/** A Studio call of [pc] as state: null while it is asked, again when [again] changes. */
@Composable
private fun studio(app: App, pc: String?, action: String, again: Int = 0, timeout: Int = 60, args: kotlinx.serialization.json.JsonObject = obj()): JsonElement? {
	var data by remember(pc, action, args) { mutableStateOf<JsonElement?>(null) }
	if (pc != null) LaunchedEffect(pc, action, again, args) {
		data = try {
			app.repo.call(pc, "studio", action, args, timeout)
		} catch (failure: LinkError) {
			null
		}
	}
	return data
}

/** A Studio action that takes a while; said when it is done. */
fun studioDo(app: App, pc: PcState, action: String, args: kotlinx.serialization.json.JsonObject, done: String, timeout: Int = 300, then: () -> Unit = {}) {
	app.repo.say(tr("Applying on %s", pc.name))
	app.repo.act(pc.id, "studio", action, args, done, timeout) { then() }
}

/** Mockup screen 8: the look of a PC, the other devices' looks to take over, Studio's pages. */
@Composable
fun StudioScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val pc = repo.pc(pcs)?.takeIf { it.linked }
	var again by remember { mutableIntStateOf(0) }
	var looks by remember { mutableStateOf<Map<String, Look>>(emptyMap()) }
	LaunchedEffect(again) { looks = runCatching { repo.looks() }.getOrDefault(looks) }
	val look = studio(app, pc?.id, "look", again)
	val themes = studio(app, pc?.id, "themes", again, 60)
	val combinations = if (pc?.on("studio-combinations") == true) studio(app, pc.id, "combinations", again) else null
	val mine = Look.of(look)
	val current = themes["current"].str.ifEmpty { mine?.wallpaper.orEmpty() }
	val theme = themes["themes"].list.firstOrNull { it["path"].str == mine?.theme } ?: themes["themes"].list.firstOrNull { current.isNotEmpty() && current.startsWith(it["path"].str) }
	val palettes = if (theme != null) studio(app, pc?.id, "palettes", again, 120, obj("path" to theme["path"].str))["palettes"].list else emptyList()
	fun upload() = shell.pickFiles(true) { files ->
		val target = pc ?: return@pickFiles
		val file = files.firstOrNull() ?: return@pickFiles
		app.scope.launch {
			try {
				repo.say(tr("Sending %s", file.name))
				val path = app.core.upload(target.id, file.name, file.input, file.size, file.type)["path"].str
				repo.call(target.id, "studio", "adopt", obj("path" to path), 240)
				repo.say(tr("%s on %s", file.name, target.name))
				again++
			} catch (failure: Exception) {
				repo.say(repo.describe(failure))
			}
		}
	}
	Screen {
		dev.pshell.lib.ui.PageHeader(tr("Look"), actions = listOfNotNull(if (pc != null) dev.pshell.lib.ui.HeaderAction("image_plus") { upload() } else null))
		PcChips(pcs, if (selected == Repo.SERVER) "" else selected, onSelect = repo::select)
		if (pc == null) {
			val chosen = repo.pc(pcs)
			Empty("palette_outline", chosen?.let { "${it.name} · ${Repo.offline(it)}" } ?: tr("No PC"))
			return@Screen
		}
		// the wallpaper as it is now, with its name and colours
		val preview = blobImage(app, pc.id, look["preview"].str)
		Box(
			Modifier.padding(bottom = 12.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp))
				.clickable { nav.push(Page.Studio(StudioKind.Wallpapers)) },
		) {
			Picture(preview, Modifier.fillMaxSize(), fallback = colorOf(mine?.background.orEmpty()) ?: Theme.colors.surface2)
			Row(Modifier.align(Alignment.BottomStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				if (mine?.wallpaperName?.isNotEmpty() == true) Tag(mine.wallpaperName)
				Tag(paletteName(mine?.palette.orEmpty(), mine?.style.orEmpty()))
			}
		}
		if (palettes.isNotEmpty() && theme != null) Row(Modifier.padding(bottom = 14.dp, start = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			for (option in palettes) {
				val on = option["palette"].str == mine?.palette && option["style"].str == mine.style
				val accent = colorOf(option["colors"].list.getOrNull(1)?.str.orEmpty()) ?: Theme.colors.primary
				val back = colorOf(option["background"].str) ?: Theme.colors.surface
				Box(
					Modifier.size(34.dp).clip(CircleShape).background(Brush.linearGradient(listOf(accent, accent, back)))
						.then(if (on) Modifier.border(2.dp, Theme.colors.fg, CircleShape) else Modifier)
						.clickable {
							studioDo(app, pc, "apply", obj("path" to theme["path"].str, "palette" to option["palette"].str, "style" to option["style"].str),
								"${paletteName(option["palette"].str, option["style"].str)} on ${pc.name}") { again++ }
						},
				)
			}
		}
		// another device's look, to be had here
		val others = looks.values.filter { !it.device.equals(pc.name, ignoreCase = true) && (mine == null || !it.same(mine)) }
		for (other in others) Row(
			Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Glyph("swap_horizontal", 22f, Theme.colors.primary)
			Column(Modifier.weight(1f)) {
				Text(tr("Look of %s", other.device), color = Theme.colors.fg, style = Theme.text(14.5f, 700), maxLines = 1)
				Sub(other.title)
			}
			Btn(tr("Take"), {
				app.scope.launch {
					try {
						repo.say(tr("Taking the look of %s", other.device))
						val answer = repo.call(pc.id, "studio", "take", obj("look" to other.json), 400)
						val missing = answer["missing"].list.map { it.str }
						repo.say(if (missing.isEmpty()) tr("%s looks like %s", pc.name, other.device) else tr("Not on %s: %s", pc.name, missing.joinToString(", ")))
						again++
					} catch (failure: LinkError) {
						repo.say(repo.describe(failure))
					}
				}
			}, height = 38.dp, padding = 16.dp)
		}
		val saved = combinations["combinations"].list
		if (saved.isNotEmpty()) Row(Modifier.padding(bottom = 14.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			for (combo in saved) {
				val name = combo["name"].str
				val on = name == mine?.combination
				Column(Modifier.width(104.dp).clickable { studioDo(app, pc, "combination", obj("name" to name), tr("Wearing %s", name)) { again++ } }) {
					Picture(
						blobImage(app, pc.id, combo["preview"].str, 320),
						Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(16.dp)).then(if (on) Modifier.border(2.dp, Theme.colors.primary, RoundedCornerShape(16.dp)) else Modifier),
					)
					Text(name, Modifier.padding(start = 4.dp, top = 4.dp), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
		}
		val kinds = listOfNotNull(
			StudioKind.Styles.takeIf { pc.on("studio-styles") }, StudioKind.Motion.takeIf { pc.on("studio-motion") },
			StudioKind.Cursor.takeIf { pc.on("studio-dress") }, StudioKind.Icons.takeIf { pc.on("studio-dress") },
		)
		if (kinds.isNotEmpty()) dev.pshell.lib.ui.SettingsGroup(Modifier.padding(bottom = 12.dp)) {
			for (kind in kinds) dev.pshell.lib.ui.SettingRow(kind.icon, tr(kind.title), nav = true, onClick = { nav.push(Page.Studio(kind)) })
		}
		dev.pshell.lib.ui.SettingsGroup(Modifier.padding(bottom = 12.dp)) {
			if (pc.on("sounds")) dev.pshell.lib.ui.SettingRow("music_box_multiple_outline", tr("Sounds"), nav = true, onClick = { nav.push(Page.Sounds) })
			dev.pshell.lib.ui.SettingRow("image_outline", tr("Picture of the day"), nav = true, onClick = { nav.push(Page.Daily) })
		}
	}
}

fun paletteName(palette: String, style: String): String = when {
	palette.isEmpty() -> tr("Wallpaper colours")
	else -> listOf(palette.replaceFirstChar { it.uppercase() }, style).filter { it.isNotEmpty() }.joinToString(" · ")
}

@Composable
private fun Tag(text: String) {
	Text(
		text, Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 10.dp, vertical = 4.dp),
		color = Color.White, style = Theme.text(12f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis,
	)
}

/** Studio's lists: wallpapers, styles, motion, cursor, icons of the PC. */
@Composable
fun StudioListPage(app: App, nav: Nav, kind: StudioKind) {
	val repo = app.repo
	val pc = repo.pc()?.takeIf { it.linked }
	var again by remember { mutableIntStateOf(0) }
	val action = when (kind) {
		StudioKind.Wallpapers -> "themes"
		StudioKind.Styles -> "styles"
		StudioKind.Motion -> "motions"
		StudioKind.Cursor, StudioKind.Icons -> "dress"
	}
	val data = studio(app, pc?.id, action, again, 90)
	Screen {
		dev.pshell.lib.ui.BackHeader(tr(kind.title), nav::pop)
		if (pc == null) {
			Empty(kind.icon, tr("No PC is connected"))
			return@Screen
		}
		if (data == null) {
			Empty(kind.icon, tr("Asking %s", pc.name))
			return@Screen
		}
		when (kind) {
			StudioKind.Wallpapers -> {
				val current = data["current"].str
				data["themes"].list.chunked(2).forEach { row ->
					Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						for (theme in row) {
							val on = current.isNotEmpty() && current.startsWith(theme["path"].str)
							Column(Modifier.weight(1f).clickable { studioDo(app, pc, "apply", obj("path" to theme["path"].str), "${theme["name"].str} on ${pc.name}") { again++ } }) {
								Picture(
									blobImage(app, pc.id, theme["preview"].str, 400),
									Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(16.dp)).then(if (on) Modifier.border(2.dp, Theme.colors.primary, RoundedCornerShape(16.dp)) else Modifier),
								)
								Text(theme["name"].str, Modifier.padding(start = 4.dp, top = 4.dp), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
							}
						}
						if (row.size == 1) Box(Modifier.weight(1f))
					}
				}
			}
			StudioKind.Styles -> Card(tight = true) {
				for (branch in data["branches"].list.filter { it["compatible"].bool }.distinctBy { it["name"].str }) {
					val on = branch["current"].bool
					ListRow("brush", branch["name"].str, iconColor = if (on) Theme.colors.primary else Theme.colors.fg, onClick = {
						studioDo(app, pc, "style", obj("branch" to branch["branch"].str), "Switched to ${branch["name"].str}", 90) { again++ }
					}) { if (on) Glyph("check", 18f, Theme.colors.primary) }
				}
			}
			StudioKind.Motion -> Card(tight = true) {
				for (motion in data["motions"].list.map { it.str }) {
					val on = motion == data["current"].str
					val icon = when (motion.substringBefore(':')) {
						"style" -> "palette_swatch_outline"
						"shader" -> "blur"
						else -> "animation_play"
					}
					ListRow(icon, motion.substringAfter(':'), iconColor = if (on) Theme.colors.primary else Theme.colors.fg, onClick = {
						studioDo(app, pc, "motion", obj("id" to motion), tr("%s on %s", motion.substringAfter(':'), pc.name), 60) { again++ }
					}) { if (on) Glyph("check", 18f, Theme.colors.primary) }
				}
			}
			StudioKind.Cursor -> Card(tight = true) {
				for (theme in data["cursors"].list) {
					val on = theme["id"].str == data["current"]["cursor"].str
					Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable {
							studioDo(app, pc, "wear", obj("cursor" to theme["id"].str), "${theme["name"].str} on ${pc.name}", 120) { again++ }
						}.padding(horizontal = 10.dp, vertical = 9.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
					) {
						Picture(blobImage(app, pc.id, theme["preview"].str, 96), Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)))
						Text(theme["name"].str, Modifier.weight(1f), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1)
						if (on) Glyph("check", 18f, Theme.colors.primary)
					}
				}
			}
			StudioKind.Icons -> Card(tight = true) {
				for (theme in data["icons"].list) {
					val on = theme["id"].str == data["current"]["icon"].str || theme["id"].str == data["current"]["icons"].str
					Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable {
							studioDo(app, pc, "wear", obj("icons" to theme["id"].str), "${theme["name"].str} on ${pc.name}", 120) { again++ }
						}.padding(horizontal = 10.dp, vertical = 9.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
					) {
						for (sample in theme["samples"].list.take(3)) Picture(blobImage(app, pc.id, sample.str, 64), Modifier.size(26.dp), fallback = Color.Transparent)
						Text(theme["name"].str, Modifier.weight(1f).padding(start = 6.dp), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1)
						if (on) Glyph("check", 18f, Theme.colors.primary)
					}
				}
			}
		}
	}
}

/** Mockup screen 9: today's picture of every source, on a PC or the phone, and each device's daily one. */
@Composable
fun DailyPage(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val pc = repo.pc(pcs)?.takeIf { it.linked }
	var again by remember { mutableIntStateOf(0) }
	var fetch by remember { mutableStateOf(false) }
	val data = studio(app, pc?.id, "dailies", again, if (fetch) 200 else 40, obj("fetch" to fetch))
	val (list, auto) = Daily.of(data)
	var provider by remember { mutableStateOf("") }
	val chosen = list.firstOrNull { it.provider == provider } ?: list.firstOrNull { it.current } ?: list.firstOrNull { it.title.isNotEmpty() } ?: list.firstOrNull()
	var phoneAuto by remember { mutableStateOf(repo.prefs.getString(DailyWorker.PHONE_AUTO, "").orEmpty()) }
	Screen {
		dev.pshell.lib.ui.BackHeader(tr("Picture of the day"), nav::pop, action = if (pc != null) dev.pshell.lib.ui.HeaderAction("refresh") { fetch = true; again++ } else null)
		if (pc == null) {
			Empty("white_balance_sunny", tr("No PC is connected"))
			return@Screen
		}
		ChipRow {
			for (daily in list) Pill(daily.name, on = daily.provider == chosen?.provider) { provider = daily.provider }
		}
		if (data == null || chosen == null) {
			Empty("white_balance_sunny", if (fetch) tr("Fetching") else "Asking ${pc.name}")
			return@Screen
		}
		Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface)) {
			Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
				Picture(blobImage(app, pc.id, chosen.preview.ifEmpty { chosen.picture }), Modifier.fillMaxSize())
				if (chosen.date.isNotEmpty()) Box(Modifier.align(Alignment.TopStart).padding(10.dp)) { Tag(chosen.date) }
				if (chosen.video) Box(Modifier.align(Alignment.Center)) { Glyph("play", 36f, Color.White) }
			}
			Column(Modifier.padding(16.dp)) {
				Text(chosen.title.ifEmpty { tr("Nothing from %s yet", chosen.name) }, color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
				val line = listOf(chosen.detail.takeIf { it != chosen.title }.orEmpty(), chosen.credit).filter { it.isNotEmpty() }.joinToString(" · ")
				if (line.isNotEmpty()) Muted(line, Modifier.padding(top = 2.dp))
				if (chosen.title.isNotEmpty()) Row(Modifier.padding(top = 12.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (one in pcs.filter { it.linked }) Btn(one.name, {
						studioDo(app, one, "daily", obj("provider" to chosen.provider), tr("%s on %s", chosen.name, one.name), 240) { again++ }
					}, primary = one.id == pc.id, icon = pcIcon(one), height = 38.dp, padding = 14.dp)
					if (!chosen.video) Btn(tr("Phone"), {
						app.scope.launch {
							try {
								repo.say(tr("Fetching %s", chosen.name))
								DailyWorker.setOnPhone(app, pc.id, chosen.provider)
								repo.say(tr("%s on the phone", chosen.name))
							} catch (failure: Exception) {
								repo.say(repo.describe(failure))
							}
						}
					}, primary = false, icon = "cellphone", height = 38.dp, padding = 14.dp)
				}
			}
		}
		Card(tight = true) {
			SwitchRow(tr("Every day on %s", pc.name), auto == chosen.provider, line = if (auto.isNotEmpty() && auto != chosen.provider) Daily.name(auto) else chosen.name) { on ->
				repo.act(pc.id, "studio", "dailyAuto", obj("provider" to if (on) chosen.provider else ""), then = { again++ })
			}
			if (!chosen.video) SwitchRow(tr("Every day on the phone"), phoneAuto == chosen.provider, line = if (phoneAuto.isNotEmpty() && phoneAuto != chosen.provider) Daily.name(phoneAuto) else chosen.name) { on ->
				phoneAuto = if (on) chosen.provider else ""
				repo.prefs.edit().putString(DailyWorker.PHONE_AUTO, phoneAuto).remove(DailyWorker.PHONE_DONE).apply()
				DailyWorker.schedule(app, on)
			}
		}
	}
}
