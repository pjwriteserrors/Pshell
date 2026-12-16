package dev.pshell.smarthome.widget

import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WNumber
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.smarthome.App
import dev.pshell.smarthome.MainActivity
import dev.pshell.smarthome.data.MeterEntry
import dev.pshell.smarthome.data.Repo
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.smarthome.ui.eurosShort
import dev.pshell.smarthome.ui.stripLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The home screen widgets (mockup screen 16): scenes, a light, power and cost, the washer, all off, clean. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(ScenesWidget(), LightWidget(), PowerWidget(), MeterWidget(), WasherWidget(), AllOffWidget(), VacuumWidget(), FilamentWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, tab: String, page: String? = null, node: String? = null): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, tab).apply { if (page != null) putExtra(MainActivity.EXTRA_PAGE, page).putExtra(MainActivity.EXTRA_NODE, node.orEmpty()) }

	/** the strip of the light widget: the one opened last, else the first */
	fun strip(repo: Repo): String? = repo.prefs.getString("widget-strip", null)?.takeIf { repo.home.value.node(it) != null } ?: repo.home.value.strips.firstOrNull()?.id
}

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.92f
		this.color = color.toArgb()
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	Canvas(bitmap).drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

private val SCENE = ActionParameters.Key<String>("scene")
private val NODE = ActionParameters.Key<String>("node")

class ApplyScene : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val repo = app(context).repo
		parameters[SCENE]?.let { repo.applyScene(it) }
		Widgets.update(context)
	}
}

class ToggleStrip : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val repo = app(context).repo
		parameters[NODE]?.let { id -> kotlinx.coroutines.withContext(Dispatchers.Main) { repo.toggleStrip(id) } }
		delay(1500)
		Widgets.update(context)
	}
}

class AllOff : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val repo = app(context).repo
		kotlinx.coroutines.withContext(Dispatchers.Main) { repo.allLightsOff() }
		delay(1500)
		Widgets.update(context)
	}
}

class StartVacuum : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val repo = app(context).repo
		val id = parameters[NODE] ?: return
		if (repo.act { repo.call("POST", "/api/smarthome/nodes/${Repo.enc(id)}/vacuum/call", jsonOf("service" to "vacuum.start")) } != null) repo.say("Cleaning")
		Widgets.update(context)
	}
}

private fun colors(app: App, palette: Palette) = WColors(palette, AppAccent.SmartHome)

/** the average of a light's colours (its text colour follows it) */
private fun average(list: List<Color>): Color = if (list.isEmpty()) Color.Gray else Color(list.map { it.red }.average().toFloat(), list.map { it.green }.average().toFloat(), list.map { it.blue }.average().toFloat())

/** a scene button: the cookie while it is on, a squircle otherwise; its name under it where there is room */
@Composable
private fun SceneButton(c: WColors, icon: String, name: String?, on: Boolean, size: Dp, action: androidx.glance.action.Action) {
	Column(GlanceModifier.clickable(action), horizontalAlignment = Alignment.CenterHorizontally) {
		if (on) CookieButton(icon, c.accent, c.onAccent, size)
		else RoundButton(icon, c.palette.surface2, c.fg, size, squircle = true)
		if (name != null) {
			Spacer(GlanceModifier.height(5.dp))
			WText(name, if (on) c.accent else c.fg, 11.5f, bold = true)
		}
	}
}

// ── scenes ─────────────────────────────────────────────────────────────────
class ScenesWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val scenes = app.repo.scenes.collectAsState().value
			val list = scenes.scenes
			val openLight = actionStartActivity(Widgets.open(context, "light"))
			val size = WSize.current
			if (list.isEmpty()) {
				// a designed empty state: the icon, one short line, and the way to make one
				val size0 = WSize.current
				if (size0 == WSize.S11) {
					Panel(palette.surface, openLight, shape = WShape.Cookie, padding = 0.dp) {
						Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("lightbulb_group_outline", 28.dp, c.accent) }
					}
				} else if (size0.rows == 1) {
					Panel(palette.surface, openLight, padding = 12.dp) {
						Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
							RoundButton("lightbulb_group_outline", c.accent.copy(alpha = 0.18f), c.accent, 42.dp)
							Spacer(GlanceModifier.width(12.dp))
							Column(GlanceModifier.defaultWeight()) {
								WText("No scenes", c.fg, 14f, bold = true)
								if (size0 != WSize.S21) WText("Make one in Light", c.muted, 12f)
							}
						}
					}
				} else {
					Panel(palette.surface, openLight) {
						Head("Scenes", c.muted, "lightbulb_group_outline", c.accent)
						Fill()
						Column(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
							RoundButton("lightbulb_group_outline", c.accent.copy(alpha = 0.18f), c.accent, 52.dp)
							Spacer(GlanceModifier.height(10.dp))
							WText("No scenes yet", c.fg, 15f, bold = true)
							if (size0.wide) WText("Save the lights as a scene in the app", c.muted, 12f)
							Spacer(GlanceModifier.height(10.dp))
							Chip("Open", c.accent, c.onAccent, openLight)
						}
						Fill()
					}
				}
				return@provideContent
			}
			fun apply(id: String) = actionRunCallback<ApplyScene>(actionParametersOf(SCENE to id))
			val active = list.firstOrNull { it.id in scenes.active }
			when (size) {
				WSize.S11 -> {
					val scene = active ?: list.first()
					val on = scene.id in scenes.active
					Panel(if (on) c.accent else palette.surface, apply(scene.id), shape = WShape.Cookie, padding = 0.dp) {
						Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(scene.icon, 30.dp, if (on) c.onAccent else c.fg) }
					}
				}
				WSize.S21, WSize.S31, WSize.S41 -> Panel(palette.surface, padding = 10.dp) {
					val count = when (size) { WSize.S21 -> 2; WSize.S31 -> 3; else -> 4 }
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (size == WSize.S41) {
							Column(GlanceModifier.defaultWeight().padding(start = 6.dp)) {
								Head("Scenes", c.muted, "lightbulb_group_outline", c.accent)
								Spacer(GlanceModifier.height(3.dp))
								WText(active?.name ?: "None on", c.fg, 15f, bold = true)
							}
						}
						for (scene in list.take(count)) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
							SceneButton(c, scene.icon, null, scene.id in scenes.active, 48.dp, apply(scene.id))
						}
					}
				}
				else -> Panel(palette.surface) {
					val perRow = when (size) { WSize.S22 -> 2; WSize.S32 -> 3; else -> 4 }
					val rows = if (size.rows >= 3 || size == WSize.S22 || size == WSize.S32) 2 else 1
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Head("Scenes", c.muted, "lightbulb_group_outline", c.accent)
						Spacer(GlanceModifier.defaultWeight())
						if (active != null && size.wide) WText("On · ${active.name}", c.accent, 12f, bold = true)
					}
					for (row in list.take(perRow * rows).chunked(perRow)) {
						Fill()
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							for (scene in row) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
								SceneButton(c, scene.icon, if (size.wide) scene.name else null, scene.id in scenes.active, if (size.wide) 52.dp else 44.dp, apply(scene.id))
							}
							repeat(perRow - row.size) { Spacer(GlanceModifier.defaultWeight()) }
						}
					}
					Fill()
				}
			}
		}
	}
}

// ── a light: lit in its own colours, tap = on/off ──────────────────────────
class LightWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val home = app.repo.home.collectAsState().value
			val strips = app.repo.strips.collectAsState().value
			val node = Widgets.strip(app.repo)?.let(home::node)
			if (node == null) {
				Panel(palette.surface, actionStartActivity(Widgets.open(context, "light"))) {
					Head("Light", c.muted, "led_strip_variant", c.accent)
					Fill()
					WText("No strip", c.fg, 14f, bold = true)
				}
				return@provideContent
			}
			val look = stripLook(node, strips[node.id], emptyList(), palette)
			val toggle = actionRunCallback<ToggleStrip>(actionParametersOf(NODE to node.id))
			val on = look.on
			val colours = look.colours.ifEmpty { listOf(c.accent) }
			val fill = if (on) average(colours) else palette.surface
			val fg = if (on) onFill(fill) else c.fg
			val soft = fg.copy(alpha = 0.7f)
			val percent = "${(look.brightness * 100).roundToInt()}%"
			val what = if (on) look.value.substringAfter(" · ", "") else look.value
			val name = node.name.removePrefix("WLED-").removePrefix("WLED ").ifEmpty { node.name }
			val switchTrack = if (on) fg else palette.surface3
			val switchKnob = if (on) fill else c.muted
			val size = WSize.current
			Panel(fill, toggle, colours = if (on) colours else null, shape = if (size == WSize.S11) WShape.Round else WShape.Rounded, padding = if (size.rows == 1) 12.dp else 14.dp) {
				when (size) {
					WSize.S11 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							WGlyph("led_strip_variant", 22.dp, fg)
							if (on) WText(percent, fg, 11f, bold = true)
						}
					}
					WSize.S21 -> {
						Head(name, soft, "led_strip_variant", fg)
						Fill()
						Hero(if (on) percent else "Off", 24f, fg, inner(12.dp))
					}
					WSize.S31, WSize.S41 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("led_strip_variant", 24.dp, fg)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(name, fg, 14.5f, bold = true)
							WText(if (!on) "Off" else if (size == WSize.S31) look.value else what, soft, 12f)
						}
						if (size == WSize.S41 && on) {
							Hero(percent, 26f, fg, 80.dp)
							Spacer(GlanceModifier.width(10.dp))
						}
						Switch(on, switchTrack, switchKnob)
					}
					else -> {
						// 2×2 has no room for the name beside the switch: it goes under the number
						val narrow = size == WSize.S22
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WGlyph("led_strip_variant", 18.dp, fg)
							Spacer(GlanceModifier.width(6.dp))
							if (narrow) Spacer(GlanceModifier.defaultWeight()) else WText(name, fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
							Switch(on, switchTrack, switchKnob)
						}
						Fill()
						if (on) Hero(percent, if (narrow) 40f else 52f, fg, inner(14.dp)) else Hero("Off", 36f, c.muted, inner(14.dp))
						if (narrow) WText(name, fg, 13f, bold = true)
						else if (what.isNotEmpty() && on) WText(what, soft, 12.5f)
						Spacer(GlanceModifier.height(10.dp))
						// soft: a deeper shade of the light itself on a lighter one, not a black slab
						Bar(if (on) look.brightness else 0f, inner(14.dp), lerp(fill, fg, 0.42f), lerp(fill, fg, 0.14f), 8.dp)
					}
				}
			}
		}
	}
}

// ── power and cost ─────────────────────────────────────────────────────────
private fun power(watts: Double) = if (watts >= 1000) "%.1f".format(watts / 1000) to "kW" else "${watts.roundToInt()}" to "W"

class PowerWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val p = app.repo.home.collectAsState().value.provider
			val open = actionStartActivity(Widgets.open(context, "energy"))
			val (value, unit) = power(p.now)
			val forecast = p.forecastCost
			val share = if (forecast != null && forecast > 0) ((p.cost ?: 0.0) / forecast).toFloat() else 0f
			val size = WSize.current
			when (size) {
				WSize.S11 -> Panel(c.accent, open, shape = WShape.Round, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							Hero(value, 20f, c.onAccent, 46.dp)
							WText(unit, c.onAccent, 10f, bold = true)
						}
					}
				}
				WSize.S21 -> InfoLine(palette.surface, "Power", c.muted, "lightning_bolt", c.accent, open) {
					Row(verticalAlignment = Alignment.Bottom) {
						Hero(value, 24f, c.fg, 70.dp)
						Spacer(GlanceModifier.width(3.dp))
						WText(unit, c.muted, 12f, bold = true)
					}
				}
				WSize.S31, WSize.S41 -> Panel(palette.surface, open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundButton("lightning_bolt", c.accent, c.onAccent, 44.dp)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							Row(verticalAlignment = Alignment.Bottom) {
								WNumber(value, 22f, c.fg)
								Spacer(GlanceModifier.width(3.dp))
								WText(unit, c.muted, 12f, bold = true)
							}
							WText("${eurosShort(p.cost)} this month", c.muted, 12f)
						}
						if (size == WSize.S41 && forecast != null) Column(horizontalAlignment = Alignment.End) {
							WText("forecast", c.muted, 11f)
							WText(eurosShort(forecast), c.fg, 15f, bold = true)
						}
					}
				}
				else -> Panel(if (size == WSize.S22) c.fill(WLook.Ink) else palette.surface, open) {
					val ink = size == WSize.S22
					val fg = if (ink) c.content(WLook.Ink) else c.fg
					val soft = if (ink) c.secondary(WLook.Ink) else c.muted
					Head("Power now", soft, "lightning_bolt", c.accent)
					Fill()
					if (size == WSize.S42) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
						Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.Bottom) {
							Hero(value, 52f, fg, 140.dp)
							Spacer(GlanceModifier.width(4.dp))
							WText(unit, soft, 15f, bold = true)
						}
						Column(horizontalAlignment = Alignment.End) {
							WText("this month", soft, 11.5f)
							WNumber(eurosShort(p.cost), 26f, fg)
						}
					} else Row(verticalAlignment = Alignment.Bottom) {
						Hero(value, if (size == WSize.S22) 40f else 48f, fg, inner(14.dp) - 30.dp)
						Spacer(GlanceModifier.width(4.dp))
						WText(unit, soft, 14f, bold = true)
					}
					Fill()
					if (size != WSize.S42) WText("${eurosShort(p.cost)} month", fg, 13f, bold = true)
					if (forecast != null) {
						Spacer(GlanceModifier.height(6.dp))
						Bar(share, inner(14.dp), c.accent, c.track)
						Spacer(GlanceModifier.height(4.dp))
						WText("forecast ${eurosShort(forecast)}", soft, 11.5f)
					}
				}
			}
		}
	}
}

// ── the meter: today's estimate, the billing year's back payment, a reading ──
class MeterWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val meter = app.repo.home.collectAsState().value.provider.meter
			val reading = actionStartActivity(Widgets.open(context, "energy", "reading"))
			val now = meter?.now?.let { (if (it != meter.last?.kwh) "≈ " else "") + MeterEntry.kwh(it) } ?: "–"
			val back = meter?.year?.back
			val year = back?.let { if (it > 0) "${eurosShort(it)} short" else "${eurosShort(-it)} credit" }
			when (WSize.current) {
				WSize.S21, WSize.S11 -> WSurface(c, WLook.Glass, WShape.Pill, onClick = reading, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("meter_electric_outline", 22.dp, c.accent)
						Spacer(GlanceModifier.width(8.dp))
						WNumber(now, 20f, c.fg)
						Spacer(GlanceModifier.width(3.dp))
						WText("kWh", c.muted, 12f)
					}
				}
				else -> {
					val look = if (WSize.current == WSize.S22) WLook.Tone else WLook.Card
					WSurface(c, look, onClick = actionStartActivity(Widgets.open(context, "energy"))) {
						WLabel("Meter", c.secondary(look), "meter_electric_outline")
						Row(verticalAlignment = Alignment.Bottom) {
							WNumber(now, if (WSize.current == WSize.S22) 26f else 34f, c.content(look))
							Spacer(GlanceModifier.width(3.dp))
							WText("kWh", c.secondary(look), 13f)
						}
						if (year != null) WText(year, c.content(look), 13.5f, bold = true)
						Spacer(GlanceModifier.defaultWeight())
						Row(
							GlanceModifier.fillMaxWidth().height(38.dp).background(provider(c.accent)).cornerRadius(19.dp).clickable(reading),
							verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally,
						) {
							WGlyph("plus", 18.dp, c.onAccent)
							Spacer(GlanceModifier.width(6.dp))
							WText("Reading", c.onAccent, 14f, bold = true)
						}
					}
				}
			}
		}
	}
}

// ── the washer: minutes left, green when done ──────────────────────────────
class WasherWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val washer = app.repo.home.collectAsState().value.washers.firstOrNull()
			val open = actionStartActivity(Widgets.open(context, "devices", washer?.let { "washer" }, washer?.id))
			val head = washer?.head
			val minutes = head?.takeIf { washer.busy && it["unit"].str == "min" }?.get("state")?.str
			val running = washer?.busy == true
			val state = when {
				washer == null -> "No washer"
				minutes != null -> "$minutes min left"
				running -> "Running"
				else -> "Done"
			}
			val program = head?.get("name")?.str?.takeIf { running && it.isNotEmpty() }
			val size = WSize.current
			when (size) {
				WSize.S11 -> Panel(if (running) c.accent else c.green, open, shape = WShape.Round, padding = 4.dp) {
					val fg = if (running) c.onAccent else onFill(c.green)
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						if (minutes != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
							Hero(minutes, 20f, fg, 46.dp)
							WText("min", fg, 10f, bold = true)
						} else WGlyph(if (running) "washing_machine" else "check", 28.dp, fg)
					}
				}
				WSize.S21 -> InfoLine(palette.surface, "Washer", c.muted, "washing_machine", if (running) c.accent else c.green, open) {
					if (minutes != null) Row(verticalAlignment = Alignment.Bottom) {
						Hero(minutes, 24f, c.fg, 60.dp)
						Spacer(GlanceModifier.width(3.dp))
						WText("min", c.muted, 12f, bold = true)
					} else Hero(if (running) "Running" else if (washer == null) "–" else "Done", 20f, if (running) c.fg else c.green, inner(12.dp))
				}
				WSize.S31, WSize.S41 -> Panel(palette.surface, open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundButton(if (running) "washing_machine" else "check", if (running) c.accent else c.green, if (running) c.onAccent else onFill(c.green), 44.dp)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText("Washer", c.muted, 11.5f)
							WText(state, c.fg, 15f, bold = true)
						}
						if (size == WSize.S41 && program != null) WText(program, c.muted, 12.5f)
					}
				}
				else -> {
					val look = if (running) WLook.Ink else WLook.Card
					Panel(if (running) c.fill(WLook.Ink) else palette.surface, open) {
						Head(program ?: "Washer", c.secondary(look), "washing_machine", c.accent)
						Fill()
						if (minutes != null) Row(verticalAlignment = Alignment.Bottom) {
							Hero(minutes, 48f, c.content(look), inner(14.dp) - 40.dp)
							Spacer(GlanceModifier.width(4.dp))
							WText("min", c.secondary(look), 14f, bold = true)
						} else Hero(if (running) "Running" else if (washer == null) "–" else "Done", 34f, if (running) c.content(look) else c.green, inner(14.dp))
						Fill()
						WText(if (minutes != null) "left" else if (running) "" else "Ready to empty", c.secondary(look), 12.5f)
					}
				}
			}
		}
	}
}

// ── all off ────────────────────────────────────────────────────────────────
class AllOffWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val c = colors(app, app.palette.collectAsState().value)
			OneTap(c, "lightbulb_off_outline", "All off", "lights", actionRunCallback<AllOff>())
		}
	}
}

// ── clean ──────────────────────────────────────────────────────────────────
class VacuumWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val c = colors(app, app.palette.collectAsState().value)
			val vacuum = app.repo.home.collectAsState().value.vacuums.firstOrNull()
			val action = if (vacuum == null) actionStartActivity(Widgets.open(context, "devices")) else actionRunCallback<StartVacuum>(actionParametersOf(NODE to vacuum.id))
			val busy = vacuum?.busy == true
			val label = if (busy) vacuum!!.head["state"].str.replaceFirstChar(Char::uppercase).ifEmpty { "Cleaning" } else "Clean"
			OneTap(c, "robot_vacuum", label, if (busy) "running" else vacuum?.name ?: "robot", action)
		}
	}
}

/** a one-tap action: the cookie at 1×1; from 2×1 an accent button with its name */
@Composable
private fun OneTap(c: WColors, icon: String, label: String, sub: String, action: androidx.glance.action.Action) {
	val size = WSize.current
	if (size == WSize.S11) Panel(c.accent, action, shape = WShape.Cookie, padding = 0.dp) {
		Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(icon, 30.dp, c.onAccent) }
	} else if (size == WSize.S21) ActionTile(icon, label, c.accent, c.onAccent, action)
	else Panel(c.palette.surface, action, padding = 10.dp) {
		Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
			CookieButton(icon, c.accent, c.onAccent, 48.dp)
			Spacer(GlanceModifier.width(10.dp))
			Column(GlanceModifier.defaultWeight()) {
				WText(label, c.fg, 15f, bold = true)
				WText(sub, c.muted, 12f)
			}
		}
	}
}

// ── filament ───────────────────────────────────────────────────────────────
/**
 * The spool in the printer (2×2); 4×1 while printing the swap counting down
 * (the button opens the swap on the printer page), a swap that waits, or idle
 * the spool, the stock and weighing.
 */
class FilamentWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val f = app.repo.filament.collectAsState().value
			val printer = app.repo.printerServer.collectAsState().value
			val spool = f?.inPrinter
			val plan = f?.plan?.takeIf { printer?.printing == true }
			val waiting = plan?.waiting
			val next = plan?.next
			val current = plan?.let { f.spool(it.current) } ?: spool
			fun open(node: String) = actionStartActivity(Widgets.open(context, "home", "printer", node))
			val size = WSize.current
			if (size == WSize.S22 || size == WSize.S32 || size == WSize.S42) {
				val look = WLook.Ink
				Panel(c.fill(look), open("filament")) {
					Head("In the printer", c.secondary(look), "printer_3d", c.accent)
					Fill()
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SpoolRing(context, c, spool, 58.dp) }
					Fill()
					Row(verticalAlignment = Alignment.Bottom) {
						Hero(spool?.left?.roundToInt()?.toString() ?: "–", 28f, c.content(look), 90.dp)
						Spacer(GlanceModifier.width(3.dp))
						WText("g", c.secondary(look), 12f, bold = true)
					}
					WText(spool?.label ?: if (f == null) "Filament" else "None", c.secondary(look), 12.5f)
				}
				return@provideContent
			}
			val (title, sub, button) = when {
				waiting != null -> Triple("Load ${f.spool(waiting.spool)?.label ?: "a spool"}", "${plan.name} · layer ${waiting.layer}", "play" to open("load"))
				next != null -> Triple(
					"Swap ${dev.pshell.smarthome.data.Filament.countdown(dev.pshell.smarthome.data.Filament.secondsUntil(next, System.currentTimeMillis()))}",
					"${plan.name} · layer ${next.layer}", "skip_next" to open("swap"),
				)
				else -> Triple(
					spool?.let { "${it.label} · ${it.left.roundToInt()} g" } ?: if (f == null) "Filament" else "None in the printer",
					f?.let { stock -> listOfNotNull("Stock ${dev.pshell.smarthome.data.Filament.weight(stock.stock.grams)}", stock.spools.firstOrNull { it.low }?.let { "${it.label} low" }).joinToString(" · ") }.orEmpty(),
					"scale_balance" to open("weigh"),
				)
			}
			Panel(palette.surface, open("filament"), padding = 10.dp) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
					SpoolRing(context, c, current, 46.dp)
					Spacer(GlanceModifier.width(10.dp))
					Column(GlanceModifier.defaultWeight()) {
						WText(title, if (waiting != null) c.amber else c.fg, 14.5f, bold = true)
						if (sub.isNotEmpty() && size != WSize.S21) WText(sub, c.muted, 12f)
					}
					if (size != WSize.S21) {
						Spacer(GlanceModifier.width(8.dp))
						val urgent = waiting != null || next != null
						RoundButton(button.first, if (urgent) c.accent else palette.surface2, if (urgent) c.onAccent else c.fg, 42.dp, button.second)
					}
				}
			}
		}
	}
}

/** the spool in its colour, filled as far as it is full */
@Composable
private fun SpoolRing(context: Context, c: WColors, spool: dev.pshell.smarthome.data.Spool?, size: Dp) {
	val colour = spool?.let { Color(it.colour) } ?: c.faint
	Image(ImageProvider(Pics.ring(context, listOf((spool?.percent ?: 0.0).toFloat() to colour), size, size * 0.17f, c.track)), null, GlanceModifier.size(size))
}

class FilamentWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = FilamentWidget()
}

class ScenesWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ScenesWidget()
}

class LightWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = LightWidget()
}

class MeterWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = MeterWidget()
}

class PowerWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PowerWidget()
}

class WasherWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WasherWidget()
}

class AllOffWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = AllOffWidget()
}

class VacuumWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = VacuumWidget()
}
