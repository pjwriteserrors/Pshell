package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Gap
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.Effects
import dev.pshell.smarthome.data.Libraries
import dev.pshell.smarthome.data.Pickable
import dev.pshell.smarthome.data.Rgb
import dev.pshell.smarthome.data.Scene
import dev.pshell.smarthome.data.SceneLight
import dev.pshell.smarthome.data.When
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

val SCENE_ICONS = listOf(
	"weather_night", "movie_open_outline", "white_balance_sunny", "lightbulb_off_outline", "gamepad_variant", "book_open_variant",
	"sofa_outline", "bed_outline", "silverware_fork_knife", "party_popper", "music_note", "lightbulb_group_outline",
)

/** A light the scene can take: what it is called and how it is in the scene by default. */
private data class Candidate(val kind: String, val target: String, val name: String)

@Composable
private fun candidates(app: App): List<Candidate> {
	val home by app.repo.home.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	return remember(home, pcs) {
		home.strips.map { Candidate("wled", it.id, it.name) } +
			app.repo.lightingPcs().map { Candidate("pc", it.id, tr("PC lighting · %s", it.name)) }
	}
}

/** Mockup screen 6: a new scene or one to change. */
@Composable
fun SceneEditScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val scenes by repo.scenes.collectAsState()
	val details by repo.details.collectAsState()
	if (nav.draft == null) nav.draft = scenes.scenes.firstOrNull { it.id == id } ?: Scene.blank()
	val draft = nav.draft ?: return
	val all = candidates(app)
	val names = all.associate { it.target to it.name }
	val scope = rememberCoroutineScope()
	var editing by remember { mutableStateOf<SceneLight?>(null) }
	var adding by remember { mutableStateOf(false) }
	var icons by remember { mutableStateOf(false) }
	var time by remember { mutableStateOf<Int?>(null) }
	var days by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	val version by repo.series.version.collectAsState()
	val gamesVersion by repo.games.version.collectAsState()
	LaunchedEffect(Unit) { repo.pullLibraries() }
	val libraryNames = remember(version, gamesVersion) {
		(Libraries.series(repo.series.all()) + Libraries.games(repo.games.all())).associate { it.key to it.name } + ("live" to tr("Live streams"))
	}
	fun change(next: Scene) {
		nav.draft = next
	}
	fun leave() {
		nav.draft = null
		nav.pop()
	}
	val w = draft.whenever
	Body {
		Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("close", ::leave)
			Text(if (draft.id.isEmpty()) tr("New scene") else draft.name.ifEmpty { tr("Scene") }, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(22f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Btn(tr("Save"), {
				scope.launch { if (repo.saveScene(draft.copy(name = draft.name.trim()))) leave() }
			}, height = 38.dp, size = 14f, padding = 16.dp, enabled = draft.name.isNotBlank() && draft.lights.isNotEmpty())
		}
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Box(Modifier.size(48.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { icons = true }, contentAlignment = Alignment.Center) {
				Glyph(draft.icon, 22f, Theme.colors.primary)
			}
			Field(draft.name, { change(draft.copy(name = it.take(40))) }, tr("Name"), Modifier.weight(1f))
		}
		Gap(10.dp)
		Btn(tr("Take lights as they are now"), { scope.launch { repo.capture().takeIf { it.isNotEmpty() }?.let { change(draft.copy(lights = it)) } } },
			Modifier.fillMaxWidth().padding(bottom = 12.dp), primary = false, icon = "content_save_outline")
		Card(modifier = Modifier) {
			for (light in draft.lights) {
				val effects = details[light.target]?.effects.orEmpty()
				IncRow(sceneLightColour(light, Theme.colors), names[light.target] ?: light.target, sceneLightText(light, effects)) { editing = light }
			}
			val missing = all.filter { c -> draft.lights.none { it.target == c.target } }
			if (missing.isNotEmpty()) IncRow(null, tr("Add light"), missing.take(3).joinToString(", ") { it.name }) { adding = true }
		}
		Label(tr("Starts"))
		Mini {
			MiniRow(tr("Time"), if (w.timed) "${if (w.sunset) tr("Sunset") else w.from} – ${w.to}" else null, icon = "clock_outline", first = true, onClick = { if (w.timed) time = 0 }) {
				Switch(w.timed, 0.75f) { on -> change(draft.copy(whenever = if (on) w.copy(from = "21:30", to = "23:30") else w.copy(from = null, to = null))) }
			}
			if (w.timed) MiniRow("", first = false) {
				Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Pill(tr("Mo–Fr"), w.days.sorted() == When.WORKDAYS && !w.sunset) { change(draft.copy(whenever = w.copy(days = When.WORKDAYS, from = if (w.sunset) "21:30" else w.from))) }
					Pill(tr("Every day"), w.days.sorted() == When.ALL_DAYS && !w.sunset) { change(draft.copy(whenever = w.copy(days = When.ALL_DAYS, from = if (w.sunset) "21:30" else w.from))) }
					Pill(tr("From sunset"), w.sunset) { change(draft.copy(whenever = w.copy(from = if (w.sunset) "21:30" else "sunset"))) }
					val custom = w.days.sorted() != When.WORKDAYS && w.days.sorted() != When.ALL_DAYS
					Pill(if (custom) When.days(w.days) else tr("Days"), custom) { days = true }
				}
			}
			MiniRow(tr("Series"), icon = "television_play") {
				Switch(w.anySeries || w.series.isNotEmpty(), 0.75f) { on -> change(draft.copy(whenever = w.copy(anySeries = on, series = emptyList()))) }
			}
			if (w.anySeries || w.series.isNotEmpty()) PickedRow(w.series, libraryNames, tr("Any series")) { nav.push(Page.Pick(false)) }
			MiniRow(tr("Games"), if (w.anyGame && w.games.isEmpty()) tr("Any game") else null, icon = "gamepad_variant") {
				Switch(w.anyGame || w.games.isNotEmpty(), 0.75f) { on -> change(draft.copy(whenever = w.copy(anyGame = on, games = emptyList()))) }
			}
			if (w.games.isNotEmpty() || w.anyGame) PickedRow(w.games, libraryNames, null) { nav.push(Page.Pick(true)) }
			MiniRow(tr("Back afterwards"), icon = "refresh") { Switch(draft.back, 0.75f) { change(draft.copy(back = it)) } }
		}
		if (draft.id.isNotEmpty()) Row(Modifier.padding(top = 4.dp)) { Pill(tr("Delete"), icon = "delete_outline") { deleting = true } }
	}
	editing?.let { light ->
		SceneLightSheet(app, light, names[light.target] ?: light.target, { editing = null }, { removed ->
			change(draft.copy(lights = draft.lights.filter { it.target != light.target }))
			editing = null
			if (!removed) Unit
		}) { next ->
			change(draft.copy(lights = draft.lights.map { if (it.target == light.target) next else it }))
			editing = next
		}
	}
	if (adding) dev.pshell.lib.ui.KitSheet({ adding = false }, tr("Add light")) {
		for (c in all.filter { c -> draft.lights.none { it.target == c.target } }) {
			ListRow(if (c.kind == "wled") "led_strip_variant" else "monitor", c.name, onClick = {
				adding = false
				val light = defaultLight(app, c)
				change(draft.copy(lights = draft.lights + light))
				editing = light
			})
		}
	}
	if (icons) dev.pshell.lib.ui.KitSheet({ icons = false }, tr("Icon")) {
		FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
			for (icon in SCENE_ICONS) Box(
				Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(if (icon == draft.icon) Theme.colors.primarySoft else Theme.colors.surface2)
					.clickable { change(draft.copy(icon = icon)); icons = false },
				contentAlignment = Alignment.Center,
			) { Glyph(icon, 24f, if (icon == draft.icon) Theme.colors.primary else Theme.colors.fg) }
		}
	}
	if (days) dev.pshell.lib.ui.KitSheet({ days = false }, tr("Days")) {
		Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			When.DAY_NAMES.forEachIndexed { day, name ->
				Pill(tr(name), day in w.days) {
					val next = if (day in w.days) w.days - day else (w.days + day).sorted()
					if (next.isNotEmpty()) change(draft.copy(whenever = w.copy(days = next)))
				}
			}
		}
	}
	time?.let { TimeRange(w, { time = null }) { from, to -> change(draft.copy(whenever = w.copy(from = if (w.sunset) "sunset" else from, to = to))); time = null } }
	if (deleting) dev.pshell.lib.ui.ConfirmSheet(tr("Delete %s?", draft.name), tr("Delete"), {
		deleting = false
		scope.launch { if (repo.deleteScene(draft.id)) leave() }
	}, { deleting = false })
}

/** the chosen series or games as chips, + to pick more */
@Composable
private fun PickedRow(keys: List<String>, names: Map<String, String>, any: String?, onAdd: () -> Unit) {
	Column {
		Box(Modifier.fillMaxWidth().padding(vertical = 0.dp))
		Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp, start = 28.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			if (keys.isEmpty() && any != null) Pill(any, true) { onAdd() }
			for (key in keys) Pill(names[key] ?: key, true) { onAdd() }
			Pill("", icon = "plus") { onAdd() }
		}
	}
}

/** `.inc`: a light of the scene */
@Composable
private fun IncRow(colour: Color?, name: String, sub: String, onClick: () -> Unit) {
	Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 9.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		if (colour != null) Box(Modifier.size(26.dp).clip(CircleShape).background(colour))
		else Box(Modifier.size(26.dp).clip(CircleShape).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph("plus", 15f, Theme.colors.muted) }
		Column(Modifier.weight(1f)) {
			Text(name, color = if (colour == null) Theme.colors.muted else Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(sub, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (colour != null) Glyph("chevron_right", 18f, Theme.colors.faint)
	}
}

/** a light as it is now, to start from when it is added */
private fun defaultLight(app: App, c: Candidate): SceneLight {
	val repo = app.repo
	val empty = JsonObject(emptyMap())
	return when (c.kind) {
		"wled" -> {
			val state = repo.strip(c.target)
			val main = state?.main
			SceneLight("wled", c.target, state?.on ?: true, state?.bri ?: 128, main?.col.orEmpty().take(3), main?.fx ?: 0, main?.pal, null, null, empty)
		}
		else -> SceneLight("pc", c.target, true, null, emptyList(), null, null, null, "wallpaper", empty)
	}
}

/** one light of a scene: on, brightness, colour or what it follows */
@Composable
private fun SceneLightSheet(app: App, light: SceneLight, name: String, onDismiss: () -> Unit, onRemove: (Boolean) -> Unit, onChange: (SceneLight) -> Unit) {
	val details by app.repo.details.collectAsState()
	LaunchedEffect(light.target) { if (light.kind == "wled" && details[light.target] == null) app.repo.loadDetail(light.target) }
	var wheel by remember { mutableStateOf(false) }
	dev.pshell.lib.ui.KitSheet(onDismiss) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Box(Modifier.weight(1f)) { SheetTitle(name) }
			if (light.kind != "pc") Switch(light.on) { onChange(light.copy(on = it)) }
		}
		when (light.kind) {
			"pc" -> {
				val modes = listOf("wallpaper", "live", "off")
				Segmented(modes.map { tr(MODE_NAMES.getValue(it)) }, modes.indexOf(light.mode ?: "off").coerceAtLeast(0), icons = modes.map { MODE_ICONS.getValue(it) }) {
					onChange(light.copy(mode = modes[it], on = modes[it] != "off"))
				}
			}
			else -> if (light.on) {
				KvSlider(tr("Brightness"), (light.bri ?: 128) / 255f, pct(light.bri ?: 128)) { onChange(light.copy(bri = (it * 255).roundToInt().coerceIn(1, 255))) }
				if (light.kind == "wled") {
					val detail = details[light.target]
					Sec(tr("Colour"), "palette_outline")
					Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						for (rgb in quickColours(Theme.colors).take(10)) Dot(rgb.color(), 34.dp, light.follow == null && light.col.firstOrNull() == rgb) {
							onChange(light.copy(col = listOf(rgb) + light.col.drop(1), follow = null))
						}
						Box(Modifier.size(34.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { wheel = true }, contentAlignment = Alignment.Center) { Glyph("palette_outline", 18f, Theme.colors.muted) }
					}
					if (detail != null) {
						Sec(tr("Effect"), "history")
						Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
							for (fx in Effects.mostUsed(detail.effects, detail.used, light.fx, 8)) Pill(Effects.name(detail.effects[fx]), light.follow == null && light.fx == fx) { onChange(light.copy(fx = fx, follow = null)) }
						}
						Sec(tr("Follows"), "link_variant")
						Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
							for (source in detail.sources.filter { it.kind == "base" }) Pill(source.name, light.follow == source.id, source.icon) {
								onChange(light.copy(follow = if (light.follow == source.id) null else source.id))
							}
						}
					}
				}
			}
		}
		Gap(16.dp)
		Pill(tr("Remove"), icon = "delete_outline") { onRemove(true) }
	}
	if (wheel) ColourSheet(tr("Colour"), light.col.firstOrNull() ?: Rgb.White, quickColours(Theme.colors), { wheel = false }) { rgb ->
		onChange(light.copy(col = listOf(rgb) + light.col.drop(1), follow = null))
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeRange(w: When, onDismiss: () -> Unit, onDone: (String, String) -> Unit) {
	fun parts(text: String?, default: Pair<Int, Int>) = text?.split(":")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: default
	val (fh, fm) = parts(w.from?.takeIf { it != "sunset" }, 21 to 30)
	val (th, tm) = parts(w.to, 23 to 30)
	val from = rememberTimePickerState(fh, fm, true)
	val to = rememberTimePickerState(th, tm, true)
	val colors = TimePickerDefaults.colors(
		timeSelectorSelectedContainerColor = Theme.colors.primarySoft, timeSelectorUnselectedContainerColor = Theme.colors.surface2,
		timeSelectorSelectedContentColor = Theme.colors.primary, timeSelectorUnselectedContentColor = Theme.colors.fg,
	)
	dev.pshell.lib.ui.ConfirmSheet(tr("Time"), tr("Done"), { onDone("%02d:%02d".format(from.hour, from.minute), "%02d:%02d".format(to.hour, to.minute)) }, onDismiss) {
		if (!w.sunset) {
			Sub(tr("From"))
			TimeInput(from, colors = colors)
		}
		Sub(tr("To"))
		TimeInput(to, colors = colors)
	}
}

/** Mockup screen 6b: the series of Streams or the games of Games a scene starts with. */
@Composable
fun PickScreen(app: App, nav: Nav, games: Boolean) {
	val repo = app.repo
	val draft = nav.draft ?: run { nav.pop(); return }
	var tab by remember { mutableStateOf(games) }
	var query by remember { mutableStateOf("") }
	val version by repo.series.version.collectAsState()
	val gamesVersion by repo.games.version.collectAsState()
	LaunchedEffect(Unit) { repo.pullLibraries() }
	val list = remember(tab, version, gamesVersion) {
		if (tab) Libraries.games(repo.games.all()) else Libraries.series(repo.series.all()) + Pickable("live", tr("Twitch: any live stream"), tr("Streams"))
	}
	val w = draft.whenever
	val chosen = if (tab) w.games else w.series
	Body {
		Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left", nav::pop)
			Text(if (tab) tr("Games") else tr("Series"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(22f, 700))
			Btn(tr("Done"), nav::pop, height = 38.dp, size = 14f, padding = 16.dp)
		}
		Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Pill(tr("Series"), !tab) { tab = false }
			Pill(tr("Games"), tab) { tab = true }
		}
		Field(query, { query = it }, if (tab) tr("Search your games") else tr("Search your series"), icon = "magnify")
		Gap(14.dp)
		val shown = list.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
		if (shown.isEmpty()) {
			Quiet(if (list.isEmpty()) tr("Nothing synced yet") else tr("Nothing found"))
			return@Body
		}
		Card(tight = true) {
			for (item in shown) {
				val on = item.key in chosen
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (on) Theme.colors.primarySoft else Color.Transparent).clickable {
						val next = if (on) chosen - item.key else chosen + item.key
						nav.draft = draft.copy(whenever = if (tab) w.copy(games = next, anyGame = next.isEmpty() && w.anyGame) else w.copy(series = next, anySeries = next.isEmpty() && w.anySeries))
					}.padding(horizontal = 10.dp, vertical = 11.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
						Glyph(if (tab) "gamepad_variant" else if (item.key == "live") "broadcast" else "television_play", 20f, Theme.colors.muted)
					}
					Column(Modifier.weight(1f)) {
						Text(item.name, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						if (item.sub.isNotEmpty()) Sub(item.sub)
					}
					if (on) Glyph("check", 20f, Theme.colors.primary)
				}
			}
		}
	}
}
