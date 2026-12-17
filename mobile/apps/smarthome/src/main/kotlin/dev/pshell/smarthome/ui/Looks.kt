package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.ui.graphics.Color
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Palette
import dev.pshell.smarthome.data.Colors
import dev.pshell.smarthome.data.Effects
import dev.pshell.smarthome.data.Lighting
import dev.pshell.smarthome.data.Node
import dev.pshell.smarthome.data.Plug
import dev.pshell.smarthome.data.Rgb
import dev.pshell.smarthome.data.SceneLight
import dev.pshell.smarthome.data.StripState
import kotlin.math.roundToInt

/** What a light looks like on its tile: its colours (none = off), how bright, the line under its name. */
data class Look(val colours: List<Color>, val on: Boolean, val brightness: Float, val value: String, val valueIcon: String? = null)

/** icons of the sources a strip follows (wled.py SOURCES) */
val SOURCE_ICONS = mapOf(
	"music" to "music_note", "screen" to "television_ambient_light", "game" to "gamepad_variant", "wallpaper" to "palette_swatch_outline",
	"energy" to "lightning_bolt",
)
val SOURCE_NAMES = mapOf("music" to "Music", "screen" to "Screen colours", "game" to "Games", "wallpaper" to "Wallpaper colours", "energy" to "Power use")

fun pct(bri: Int?) = "${((bri ?: 0) * 100 / 255.0).roundToInt()} %"

/** The strip's real colours: the main segment's three slots (black ones left out), else what it follows. */
fun stripLook(node: Node, state: StripState?, effects: List<String>, palette: Palette): Look {
	val on = state?.on ?: node.view["on"].bool
	val bri = state?.bri ?: node.view["bri"].num?.toInt() ?: 0
	val layer = node.view["layer"].str.ifEmpty { null }
	val main = state?.main
	val fxName = node.view["fx"].str.ifEmpty { null } ?: main?.fx?.let { effects.getOrNull(it) }?.let(Effects::name)
	var colours = main?.col.orEmpty().filter { !it.black }.map { it.color() }
	if (layer in setOf("music", "screen")) colours = listOf(palette.blue, palette.pink, palette.primary)
	else if (colours.isEmpty() && on) colours = listOf(palette.primary, palette.pink)
	if (!(node.view["online"].bool || state != null)) return Look(emptyList(), false, 0f, tr("Offline"))
	if (!on) return Look(emptyList(), false, bri / 255f, tr("Off"))
	val what = layer?.let { SOURCE_NAMES[it]?.let(::tr) ?: it.replaceFirstChar(Char::uppercase) } ?: fxName ?: tr("Solid")
	return Look(colours, true, bri / 255f, "${pct(bri)} · $what", layer?.let { SOURCE_ICONS[it] })
}

fun pcLook(lighting: Lighting?, palette: Palette): Look {
	if (lighting == null) return Look(emptyList(), false, 0f, tr("Not reachable"))
	val present = lighting.devices.count { it.present }
	val mode = lighting.mode
	if (mode == "off") return Look(emptyList(), false, 0f, trn(present, "Off · %d device", "Off · %d devices"))
	return Look(listOf(palette.primary, palette.pink, palette.blue), true, 1f, MODE_NAMES[mode]?.let(::tr).orEmpty().ifEmpty { mode } + " · " + trn(present, "%d device", "%d devices"), if (mode == "live") "television_ambient_light" else null)
}

val MODE_NAMES = mapOf("wallpaper" to "Wallpaper", "live" to "Live", "off" to "Off")
val MODE_ICONS = mapOf("wallpaper" to "palette_swatch_outline", "live" to "television_ambient_light", "off" to "power")

fun plugLook(plug: Plug): Look = when {
	!plug.online -> Look(emptyList(), false, 0f, tr("Offline"))
	plug.on == false -> Look(emptyList(), false, 0f, tr("Off"))
	else -> Look(listOf(Color(0xFFD99A3A), Color(0xFF8A5A1A)), true, 1f, watts(plug.reading?.power))
}

fun watts(value: Double?): String = when {
	value == null -> tr("On")
	value >= 1000 -> "%.1f kW".format(value / 1000)
	else -> "${value.roundToInt()} W"
}

fun kwh(value: Double): String = if (value >= 10) "${value.roundToInt()} kWh" else "%.1f kWh".format(value)

fun euros(value: Double?): String = value?.let { if (it >= 100) "${it.roundToInt()} €" else "%.2f €".format(it).replace(".00 €", " €") } ?: "–"

fun eurosShort(value: Double?): String = value?.let { "${it.roundToInt()} €" } ?: "–"

/** an icon for a device by its name and kind, for nodes that bring none that fits */
fun deviceIcon(node: Node): String = when {
	node.strip -> "led_strip_variant"
	node.ui == "washer" -> "washing_machine"
	node.ui == "vacuum" -> "robot_vacuum"
	else -> node.icon.ifEmpty { "devices" }
}

/** what a node says next to its name (`.kid span`) */
fun nodeState(node: Node, state: StripState?): String? = when {
	node.strip -> state?.let { if (it.on) pct(it.bri) else tr("Off") }
	node.ui == "washer" -> node.head?.get("state")?.str?.takeIf { node.busy }?.let { tr("Running") }
	node.busy -> tr("Running")
	else -> node.head?.get("state")?.str?.takeIf { it.isNotEmpty() && it != "unknown" && it != "unavailable" }?.let { value ->
		listOf(value.replaceFirstChar(Char::uppercase), node.head["unit"].str).filter { it.isNotEmpty() }.joinToString(" ")
	}
}

/** a light of a scene in words (`.inc span`) */
fun sceneLightText(light: SceneLight, effects: List<String>): String = when {
	light.kind == "pc" -> MODE_NAMES[light.mode]?.let(::tr) ?: tr("Off")
	!light.on -> tr("Off")
	light.follow != null -> SOURCE_NAMES[light.follow]?.let(::tr) ?: light.follow
	else -> listOfNotNull(light.fx?.let { effects.getOrNull(it) }?.let(Effects::name) ?: light.fx?.let { tr("Effect %d", it) }, light.col.firstOrNull()?.hex, light.bri?.let(::pct)).joinToString(" · ")
}

fun sceneLightColour(light: SceneLight, palette: Palette): Color = when {
	light.kind == "pc" -> if (light.mode == "off") palette.surface3 else palette.primary
	!light.on -> palette.surface3
	else -> light.col.firstOrNull { !it.black }?.color() ?: palette.primary
}

/** a few colours to pick from at once: whites, the wheel's main hues, the wallpaper's */
fun quickColours(palette: Palette): List<Rgb> = listOf(
	Colors.kelvin(2700), Rgb(255, 255, 255), Rgb(255, 0, 0), Rgb(255, 120, 0), Rgb(255, 220, 0), Rgb(0, 255, 0),
	Rgb(0, 255, 255), Rgb(0, 0, 255), Rgb(150, 0, 255), Rgb(255, 0, 160),
) + listOf(palette.primary, palette.pink, palette.blue).map { Rgb((it.red * 255).roundToInt(), (it.green * 255).roundToInt(), (it.blue * 255).roundToInt()) }

fun Color.rgb() = Rgb((red * 255).roundToInt(), (green * 255).roundToInt(), (blue * 255).roundToInt())
