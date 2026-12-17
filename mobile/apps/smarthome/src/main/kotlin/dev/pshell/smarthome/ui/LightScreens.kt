package dev.pshell.smarthome.ui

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.link.PcState
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.ColorOrder
import dev.pshell.smarthome.data.Colors
import dev.pshell.smarthome.data.Effects
import dev.pshell.smarthome.data.Lighting
import dev.pshell.smarthome.data.Libraries
import dev.pshell.smarthome.data.Rgb
import dev.pshell.smarthome.data.Scene
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

// ── Light: the lights as tiles in their colours, or the scenes ─────────────

@Composable
fun LightScreen(app: App, nav: Nav) {
	val repo = app.repo
	val scenes by repo.scenes.collectAsState()
	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { repo.refresh() }) {
			dev.pshell.lib.ui.PageHeader(tr("Light"), actions = listOf(
				if (nav.scenes) dev.pshell.lib.ui.HeaderAction("plus") { nav.draft = null; nav.push(Page.SceneEdit("")) }
				else dev.pshell.lib.ui.HeaderAction("lightbulb_off_outline") { repo.launch { repo.allLightsOff() } },
			))
			dev.pshell.lib.ui.ChipRow(Modifier.padding(bottom = 12.dp)) {
				dev.pshell.lib.ui.KitChip(tr("Lights"), on = !nav.scenes) { nav.scenes = false }
				dev.pshell.lib.ui.KitChip(tr("Scenes"), on = nav.scenes) { nav.scenes = true }
			}
			if (nav.scenes) SceneList(app, nav) else Lights(app, nav, scenes.scenes, scenes.active)
		}
	}
}

/** `.fab` */
@Composable
fun Fab(text: String, icon: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.padding(end = 18.dp, bottom = 18.dp).height(56.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary).clickable(onClick = onClick)
			.padding(horizontal = 20.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 22f, Theme.colors.onPrimary)
		Text(text, color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
	}
}

@Composable
private fun Lights(app: App, nav: Nav, scenes: List<Scene>, active: Set<String>) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val strips by repo.strips.collectAsState()
	val details by repo.details.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	val palette = Theme.colors
	// every strip on screen gets its own socket at home
	DisposableEffect(home.strips.map { it.id }) {
		home.strips.forEach { repo.watch(it.id) }
		onDispose { home.strips.forEach { repo.unwatch(it.id) } }
	}
	SceneBar(app, scenes, active)
	if (home.strips.isNotEmpty()) {
		Label(tr("LED strips"))
		Grid(home.strips) { node, modifier ->
			val look = stripLook(node, strips[node.id], details[node.id]?.effects.orEmpty(), palette)
			LightTile(
				node.name, "led_strip_variant", look.value, look.colours, look.on, look.brightness, modifier, valueIcon = look.valueIcon,
				onMore = { nav.push(Page.Strip(node.id)) }, onToggle = { repo.toggleStrip(node.id) },
			) { fraction, _ -> repo.stripBrightness(node.id, fraction) }
		}
	}
	val lighting = remember(pcs) { repo.lightingPcs() }
	if (lighting.isNotEmpty()) {
		Label("PC")
		Grid(lighting, wide = { true }) { item, modifier -> PcTile(app, nav, item, modifier) }
	}
	if (home.loaded && home.strips.isEmpty() && lighting.isEmpty()) Quiet(tr("No lights"))
}

@Composable
private fun PcTile(app: App, nav: Nav, pc: PcState, modifier: Modifier) {
	val repo = app.repo
	val lighting by remember(pc.id) { repo.lighting(pc.id) }.collectAsState(null)
	val look = pcLook(lighting, Theme.colors)
	val scope = rememberCoroutineScope()
	LightTile(
		tr("PC lighting · %s", pc.name), "monitor", look.value, look.colours, look.on, look.brightness, modifier, height = 84.dp, valueIcon = look.valueIcon,
		onMore = { nav.push(Page.PcLighting(pc.id)) },
		onToggle = {
			val now = lighting ?: return@LightTile
			val back = repo.prefs.getString("pc-mode-${pc.id}", "wallpaper") ?: "wallpaper"
			if (now.mode != "off") repo.prefs.edit().putString("pc-mode-${pc.id}", now.mode).apply()
			scope.launch { repo.pcMode(pc.id, now.devices, if (now.mode == "off") back else "off") }
		},
	)
}

@Composable
private fun SceneList(app: App, nav: Nav) {
	val repo = app.repo
	val scenes by repo.scenes.collectAsState()
	val home by repo.home.collectAsState()
	val version by repo.series.version.collectAsState()
	val gamesVersion by repo.games.version.collectAsState()
	LaunchedEffect(Unit) { repo.pullLibraries() }
	val names = remember(version, gamesVersion) {
		(Libraries.series(repo.series.all()) + Libraries.games(repo.games.all())).associate { it.key to it.name } + ("live" to tr("Live streams"))
	}
	val all = home.strips.size + repo.lightingPcs().size
	if (scenes.scenes.isEmpty()) {
		Quiet(tr("No scenes"))
		return
	}
	Card(tight = true) {
		for (scene in scenes.scenes) {
			val w = scene.whenever
			val icon = when {
				w.series.isNotEmpty() || w.anySeries -> "play_circle_outline"
				w.games.isNotEmpty() || w.anyGame -> "gamepad_variant"
				w.sunset -> "weather_sunset_down"
				w.timed -> "clock_outline"
				else -> null
			}
			ListRow(
				scene.icon, scene.name,
				subtitle = {
					if (icon != null) Glyph(icon, 13f, Theme.colors.muted)
					Sub(Scene.describe(scene, names::get, all))
				},
				onClick = { repo.launch { repo.applyScene(scene.id) } },
				iconColor = if (scene.id in scenes.active) Theme.colors.primary else Theme.colors.fg,
				end = { Box(Modifier.size(36.dp).clip(CircleShape).clickable { nav.draft = null; nav.push(Page.SceneEdit(scene.id)) }, contentAlignment = Alignment.Center) { Glyph("pencil_outline", 20f, Theme.colors.faint) } },
			)
		}
	}
	Gap(70.dp)
}

// ── a strip ───────────────────────────────────────────────────────────────

@Composable
fun StripScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val strips by repo.strips.collectAsState()
	val details by repo.details.collectAsState()
	val node = home.node(id) ?: run { Body { dev.pshell.lib.ui.BackHeader(tr("Strip"), nav::pop); Quiet(tr("Gone")) }; return }
	val state = strips[id]
	val detail = details[id]
	val palette = Theme.colors
	LaunchedEffect(id) { repo.loadDetail(id) }
	DisposableEffect(id) {
		repo.watch(id)
		repo.prefs.edit().putString("widget-strip", id).apply()
		onDispose { repo.unwatch(id) }
	}
	var slot by remember { mutableIntStateOf(0) }
	var picking by remember { mutableStateOf(false) }
	var moreFollows by remember { mutableStateOf(false) }
	val main = state?.main
	val look = stripLook(node, state, detail?.effects.orEmpty(), palette)
	Body {
		dev.pshell.lib.ui.BackHeader(node.name, nav::pop, action = dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.StripSetup(id)) })
		LightTile(
			"${pct(state?.bri ?: 0)}", null, if (look.on) tr("%s · tap to turn off", look.value.substringAfter(" · ")) else tr("Off"),
			look.colours, look.on, look.brightness, Modifier.padding(bottom = 12.dp), height = 70.dp, dragHint = true,
			onToggle = { repo.toggleStrip(id) },
		) { fraction, _ -> repo.stripBrightness(id, fraction) }
		Card(modifier = Modifier) {
			// the three colour slots of the main segment, then quick colours, then the wheel
			val col = (main?.col.orEmpty() + List(3) { Rgb.Black }).take(3)
			Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
				col.forEachIndexed { index, rgb ->
					Dot(if (rgb.black) Theme.colors.surface3 else rgb.color(), 40.dp, slot == index) {
						if (slot == index) picking = true else slot = index
					}
				}
				Box(Modifier.width(1.dp).height(28.dp).background(Theme.colors.line))
				for (rgb in listOf(palette.primary.rgb(), palette.blue.rgb())) Dot(rgb.color(), 40.dp) { setSlot(app, id, col, slot, rgb) }
				Box(Modifier.size(40.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { picking = true }, contentAlignment = Alignment.Center) {
					Glyph("palette_outline", 20f, Theme.colors.muted)
				}
			}
			if (detail != null) {
				Sec(tr("Most used"), "history")
				val top = Effects.mostUsed(detail.effects, detail.used, main?.fx)
				Grid(top) { fx, modifier ->
					val on = fx == main?.fx
					Column(
						modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
							.clickable { repo.setSegment(id, mapOf("fx" to fx)) }.padding(horizontal = 10.dp, vertical = 9.dp),
					) {
						Text(Effects.name(detail.effects[fx]), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Swatch(fxColours(detail.effects[fx], look.colours), Modifier.fillMaxWidth().padding(top = 7.dp))
					}
				}
				Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
					Pill(tr("All effects · %d", detail.effects.count { it != "RSVD" && it != "-" })) { nav.push(Page.Effects(id, 0)) }
					Pill(tr("Palettes")) { nav.push(Page.Effects(id, 1)) }
					Pill(tr("Presets")) { nav.push(Page.Effects(id, 2)) }
				}
			}
			KvSlider(tr("Speed"), (main?.sx ?: 128) / 255f, "${((main?.sx ?: 128) * 100 / 255.0).roundToInt()}") { repo.setSegment(id, mapOf("sx" to (it * 255).roundToInt())) }
			KvSlider(tr("Intensity"), (main?.ix ?: 128) / 255f, "${((main?.ix ?: 128) * 100 / 255.0).roundToInt()}") { repo.setSegment(id, mapOf("ix" to (it * 255).roundToInt())) }
		}
		if (detail != null && detail.sources.isNotEmpty()) {
			Label(tr("Follows"))
			val sorted = detail.sources.sortedByDescending { detail.links.follows(it) }
			val shown = if (moreFollows) sorted else sorted.take(3)
			Mini {
				shown.forEachIndexed { index, source ->
					MiniRow(source.name, icon = source.icon, first = index == 0) {
						Switch(detail.links.follows(source), 0.75f) { on -> repo.launch { repo.setLinks(id, followBody(detail.links, source, on)) } }
					}
				}
				if (!moreFollows && sorted.size > 3) MiniRow(tr("%d more", sorted.size - 3), icon = "plus", muted = true, onClick = { moreFollows = true })
			}
		}
	}
	if (picking) {
		val col = (main?.col.orEmpty() + List(3) { Rgb.Black }).take(3)
		ColourSheet(tr("Colour %d", slot + 1), col[slot].takeIf { !it.black } ?: Rgb.White, quickColours(palette), { picking = false }) { rgb ->
			setSlot(app, id, (repo.strip(id)?.main?.col.orEmpty() + List(3) { Rgb.Black }).take(3), slot, rgb)
		}
	}
}

private fun setSlot(app: App, id: String, col: List<Rgb>, slot: Int, rgb: Rgb) {
	val next = col.toMutableList().also { it[slot] = rgb }
	app.repo.setSegment(id, mapOf("col" to next))
}

private fun followBody(links: dev.pshell.smarthome.data.Links, source: dev.pshell.smarthome.data.Source, on: Boolean): JsonObject =
	if (source.kind == "base") jsonOf("base" to if (on) source.id else null)
	else jsonOf("on" to if (on) (links.on + source.id).distinct() else links.on - source.id)

/** a hint of how an effect looks, from the strip's own colours (`.fxc i.p`) */
private fun fxColours(name: String, colours: List<Color>): List<Color> {
	val base = colours.ifEmpty { listOf(Color.White) }
	return when {
		name.startsWith("Solid") -> listOf(base[0])
		name.startsWith("Breathe") || name.startsWith("Fade") -> listOf(Color(0xFF222222), base[0], Color(0xFF222222))
		name.startsWith("Rainbow") || name.startsWith("Colorloop") -> listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta)
		else -> base
	}
}

// ── strip setup and the colour check ──────────────────────────────────────

@Composable
fun StripSetupScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val details by repo.details.collectAsState()
	val strips by repo.strips.collectAsState()
	val node = home.node(id)
	var config by remember { mutableStateOf<JsonObject?>(null) }
	var edit by remember { mutableStateOf<String?>(null) }
	val scope = rememberCoroutineScope()
	LaunchedEffect(id) {
		if (details[id] == null) repo.loadDetail(id)
		config = repo.stripConfig(id)
	}
	DisposableEffect(id) {
		repo.watch(id)
		onDispose { repo.unwatch(id) }
	}
	fun save(change: JsonObject) = scope.launch {
		if (repo.setStripConfig(id, change)) {
			config = JsonObject(config.orEmpty() + change)
			delay(1500)
			repo.stripConfig(id)?.let { config = it }
		}
	}
	Body {
		dev.pshell.lib.ui.BackHeader(tr("%s · setup", node?.name ?: tr("Strip")), nav::pop)
		ColourCheck(app, id, config?.get("order")?.num?.toInt()) { order -> save(jsonOf("order" to order)) }
		Grp(tr("Strip"))
		Mini {
			MiniRow(tr("LEDs"), config["count"].num?.toInt()?.toString() ?: "–", first = true, onClick = { edit = "count" })
			MiniRow(tr("Colour order"), ColorOrder.name(config["order"].num?.toInt()), onClick = { edit = "order" })
			MiniRow(tr("Max power"), config["maxpwr"].num?.toInt()?.let { if (it == 0) tr("Off") else "$it mA" } ?: "–", onClick = { edit = "maxpwr" })
			MiniRow(tr("Transition"), config["transition"].num?.let { "%.1f s".format(it / 10) } ?: "–", onClick = { edit = "transition" })
			MiniRow(tr("On at power-up")) { Switch(config["boot_on"].bool, 0.75f) { save(jsonOf("boot_on" to it)) } }
			MiniRow(tr("Segments"), "${strips[id]?.segs?.size ?: 1}")
		}
		Grp(tr("Device"))
		Mini {
			MiniRow(tr("Name"), config["name"].str.ifEmpty { node?.name ?: "" }, first = true, onClick = { edit = "name" })
			MiniRow(tr("Address"), node?.host ?: "")
			MiniRow(tr("Identify"), onClick = { scope.launch { repo.stripAction(id, "identify") } }) { Glyph("crosshairs_gps", 18f, Theme.colors.muted) }
			MiniRow(tr("Restart"), onClick = { scope.launch { if (repo.stripAction(id, "restart")) repo.say(tr("Restarting")) } }) { Glyph("refresh", 18f, Theme.colors.muted) }
		}
	}
	edit?.let { key ->
		if (key == "order") {
			dev.pshell.lib.ui.KitSheet({ edit = null }, tr("Colour order")) {
				ColorOrder.NAMES.forEachIndexed { code, name ->
					ListRow("palette_outline", name, onClick = { edit = null; save(jsonOf("order" to code)) }) {
						if (config["order"].num?.toInt() == code) Glyph("check", 20f, Theme.colors.primary)
					}
				}
			}
			return@let
		}
		val title = mapOf("count" to tr("LEDs"), "maxpwr" to tr("Max power (mA)"), "transition" to tr("Transition (s)"), "name" to tr("Name"))[key] ?: key
		val current = when (key) {
			"transition" -> config[key].num?.let { "%.1f".format(it / 10) } ?: ""
			"name" -> config["name"].str
			else -> config[key].num?.toInt()?.toString() ?: ""
		}
		var text by remember(key) { mutableStateOf(current) }
		dev.pshell.lib.ui.ConfirmSheet(title, tr("Save"), {
			edit = null
			val value: Any? = when (key) {
				"name" -> text.trim().takeIf { it.isNotEmpty() }
				"transition" -> text.replace(',', '.').toDoubleOrNull()?.let { (it * 10).roundToInt() }
				else -> text.trim().toIntOrNull()
			}
			if (value != null) save(jsonOf(key to value))
		}, { edit = null }) {
			Field(text, { text = it }, title, keyboard = if (key == "name") KeyboardType.Text else KeyboardType.Decimal)
		}
	}
}

/**
 * `Check colours` (mockup screen 4): the strip shows pure red, green, blue in
 * turn; the user taps what they see; the colour order follows from that.
 */
@Composable
private fun ColourCheck(app: App, id: String, order: Int?, onOrder: (Int) -> Unit) {
	val repo = app.repo
	var step by remember { mutableIntStateOf(-1) }
	var seen by remember { mutableStateOf(mapOf<Char, Char>()) }
	var result by remember { mutableStateOf<String?>(null) }
	val before = remember { mutableStateOf<StripBackup?>(null) }
	val sent = mapOf('R' to Rgb(255, 0, 0), 'G' to Rgb(0, 255, 0), 'B' to Rgb(0, 0, 255))
	val names = mapOf('R' to "red", 'G' to "green", 'B' to "blue")
	fun restore() {
		before.value?.let { repo.setStrip(id, it.state) }
		before.value = null
	}
	DisposableEffect(Unit) { onDispose { if (step >= 0) restore() } }
	Card {
		Text(tr("Check colours"), color = Theme.colors.fg, style = Theme.text(15f, 700))
		if (step < 0) {
			Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
				Text(result ?: tr("Colour order %s", ColorOrder.name(order)), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f))
				Btn(tr("Start"), {
					if (order == null) return@Btn
					before.value = repo.strip(id)?.let { StripBackup.of(it) }
					seen = emptyMap()
					result = null
					step = 0
					repo.testColour(id, sent.getValue('R'))
				}, primary = false, height = 36.dp, size = 13f, padding = 14.dp, enabled = order != null)
			}
			return@Card
		}
		val showing = ColorOrder.STEPS[step]
		Text(tr("The strip shows %s. Which colour do you see?", names[showing]?.let { tr(it) }), Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
		Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
			for ((answer, colour) in listOf('R' to Color(0xFFFF2A2A), 'G' to Color(0xFF2AFF4A), 'B' to Color(0xFF3F5CFF), 'Y' to Color(0xFFFFE02A))) {
				Dot(colour, 46.dp, seen[showing] == answer) {
					val next = seen + (showing to answer)
					seen = next
					if (step < 2) {
						step += 1
						repo.testColour(id, sent.getValue(ColorOrder.STEPS[step]))
					} else {
						step = -1
						restore()
						val derived = order?.let { ColorOrder.derive(it, next) }
						result = when {
							derived == null -> tr("The colour order cannot fix this")
							derived == order -> tr("Colours are right")
							else -> tr("Colour order %s", ColorOrder.name(derived)).also { onOrder(derived) }
						}
					}
				}
			}
		}
		val preview = order?.let { o -> if (seen.size == 3) ColorOrder.derive(o, seen) else null }
		Text(tr("Step %d of 3", step + 1) + (preview?.let { tr(" · colour order becomes %s", ColorOrder.name(it)) } ?: ""),
			Modifier.fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(12f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
	}
}

/** what the strip showed before the colour check, to put back */
private class StripBackup(val state: JsonObject) {
	companion object {
		fun of(state: dev.pshell.smarthome.data.StripState): StripBackup {
			val main = state.main
			return StripBackup(jsonOf("on" to state.on, "bri" to state.bri, "seg" to listOfNotNull(main?.let {
				mapOf("id" to it.id, "fx" to it.fx, "pal" to it.pal, "sx" to it.sx, "ix" to it.ix, "col" to it.col.ifEmpty { listOf(Rgb.White) }, "start" to it.start, "stop" to it.stop)
			})))
		}
	}
}

// ── all effects, palettes, presets ────────────────────────────────────────

@Composable
fun EffectsScreen(app: App, nav: Nav, id: String, tab: Int) {
	val repo = app.repo
	val details by repo.details.collectAsState()
	val strips by repo.strips.collectAsState()
	val detail = details[id]
	val main = strips[id]?.main
	var which by remember { mutableIntStateOf(tab) }
	var query by remember { mutableStateOf("") }
	var naming by remember { mutableStateOf(false) }
	LaunchedEffect(id) { if (detail == null) repo.loadDetail(id) }
	DisposableEffect(id) {
		repo.watch(id)
		onDispose { repo.unwatch(id) }
	}
	Body {
		dev.pshell.lib.ui.BackHeader(listOf(tr("Effect"), tr("Palette"), tr("Presets"))[which], nav::pop, action = if (which == 2) dev.pshell.lib.ui.HeaderAction("plus") { naming = true } else null)
		if (which != 2) Field(query, { query = it }, if (which == 0) tr("Search %s effects", detail?.effects?.size ?: "") else tr("Search palettes"), icon = "magnify")
		Gap(10.dp)
		Segmented(listOf(tr("Effects"), tr("Palettes"), tr("Presets")), which, Modifier.padding(bottom = 10.dp)) { which = it }
		if (detail == null) return@Body
		Card(tight = true) {
			when (which) {
				0 -> for (fx in Effects.search(detail.effects, query)) EffectRow(Effects.name(detail.effects[fx]), fx == main?.fx) { repo.setSegment(id, mapOf("fx" to fx)) }
				1 -> for (pal in Effects.search(detail.palettes, query)) EffectRow(detail.palettes[pal], pal == main?.pal) { repo.setSegment(id, mapOf("pal" to pal)) }
				else -> if (detail.presets.isEmpty()) Quiet(tr("No presets")) else for (preset in detail.presets) EffectRow(preset.name, strips[id]?.ps == preset.id) { repo.setStrip(id, jsonOf("ps" to preset.id)) }
			}
		}
	}
	if (naming) {
		var name by remember { mutableStateOf("") }
		dev.pshell.lib.ui.ConfirmSheet(tr("Save as preset"), tr("Save"), {
			naming = false
			if (name.isNotBlank()) repo.launch { repo.savePreset(id, name.trim()) }
		}, { naming = false }) { Field(name, { name = it }, tr("Name")) }
	}
}

@Composable
private fun EffectRow(name: String, on: Boolean, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (on) Theme.colors.primarySoft else Color.Transparent).clickable(onClick = onClick)
			.padding(horizontal = 14.dp, vertical = 13.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(name, Modifier.weight(1f), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (on) Glyph("check", 18f, Theme.colors.primary)
	}
}

// ── PC lighting (OpenRGB) ─────────────────────────────────────────────────

private val KIND_ICONS = mapOf(
	"keyboard" to "keyboard", "gpu" to "expansion_card", "fans" to "fan", "strip" to "led_strip_variant",
	"memory" to "memory", "mouse" to "mouse", "headset" to "headphones", "light" to "lightbulb",
)

@Composable
fun PcLightingScreen(app: App, nav: Nav, pc: String) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val choices = remember(pcs) { repo.lightingPcs() }
	var current by remember { mutableStateOf(pc) }
	val lighting by remember(current) { if (current.isEmpty()) flowOf(null) else repo.lighting(current) }.collectAsState(null)
	val scope = rememberCoroutineScope()
	Body {
		dev.pshell.lib.ui.BackHeader(tr("PC lighting"), nav::pop, action = dev.pshell.lib.ui.HeaderAction("refresh") { scope.launch { repo.pcCall(current, "lighting", "scan") } })
		if (choices.size > 1) Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (choice in choices) Pill(choice.name, choice.id == current, if (choice.kind == "laptop") "laptop" else "monitor") { current = choice.id }
		}
		val now = lighting
		if (now == null) {
			Quiet(if (choices.none { it.id == current }) tr("Not reachable") else "…")
			return@Body
		}
		if (!now.enabled) {
			Quiet(tr("Off on the PC"))
			return@Body
		}
		for (device in now.devices) LightingDevice(device, Theme.colors) { mode -> scope.launch { repo.pcCall(current, "lighting", "mode", jsonOf("id" to device.id, "mode" to mode)) } }
		if (now.devices.isEmpty()) Quiet(if (now.scanning) tr("Searching") else tr("No devices"))
		Label(tr("Live"))
		Card {
			Text(tr("Screen"), color = Theme.colors.muted, style = Theme.text(12.5f))
			Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (output in now.outputs) Pill(output, output == now.output) { scope.launch { repo.pcCall(current, "lighting", "output", jsonOf("name" to output)) } }
			}
			KvSlider("FPS", (now.fps - 5) / 55f, "${now.fps}") { scope.launch { repo.pcCall(current, "lighting", "fps", jsonOf("fps" to (5 + it * 55).roundToInt())) } }
			KvSlider(tr("Smoothing"), now.smoothing.toFloat(), "%.1f".format(now.smoothing)) { scope.launch { repo.pcCall(current, "lighting", "smoothing", jsonOf("value" to (it * 10).roundToInt() / 10.0)) } }
		}
	}
}

@Composable
private fun LightingDevice(device: dev.pshell.smarthome.data.RgbDevice, palette: dev.pshell.lib.ui.Palette, onMode: (String) -> Unit) {
	Card {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
				Glyph(KIND_ICONS[device.kind] ?: "led_strip_variant", 21f, if (device.present) Theme.colors.fg else Theme.colors.faint)
			}
			Column(Modifier.weight(1f)) {
				Text(device.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (!device.present) Sub(tr("Not found"))
			}
		}
		if (device.mode != "off") Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
			for (c in listOf(palette.primary, palette.pink, palette.blue, palette.cyan)) Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(c))
		}
		val modes = listOf("wallpaper", "live", "off")
		Segmented(modes.map { tr(MODE_NAMES.getValue(it)) }, modes.indexOf(device.mode).coerceAtLeast(0), Modifier.padding(top = 10.dp), icons = modes.map { MODE_ICONS.getValue(it) }) { onMode(modes[it]) }
	}
}
