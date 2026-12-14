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
			for (widget in listOf(ScenesWidget(), LightWidget(), PowerWidget(), MeterWidget(), WasherWidget(), AllOffWidget(), VacuumWidget())) runCatching { widget.updateAll(app) }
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

/** a light's fill as a picture: its colours across, [fill] of the width */
private fun fillBitmap(colours: List<Color>, fill: Float, width: Int = 400, height: Int = 400): Bitmap {
	val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
	val right = (width * fill.coerceIn(0.02f, 1f))
	val list = colours.ifEmpty { listOf(Color.Gray) }.map { it.toArgb() }.let { if (it.size == 1) it + it else it }
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, width.toFloat(), 0f, list.toIntArray(), null, Shader.TileMode.CLAMP); alpha = 230 }
	val canvas = Canvas(bitmap)
	canvas.drawColor(0xFF2A2420.toInt())
	canvas.drawRect(RectF(0f, 0f, right, height.toFloat()), paint)
	return bitmap
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

@Composable
private fun Surface(palette: Palette, modifier: GlanceModifier = GlanceModifier, padding: Dp = 14.dp, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(padding)) { content() }
}

@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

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

/** a scene as its shape: the cookie while it is on, a squircle otherwise */
@Composable
private fun SceneShape(context: Context, colors: WColors, icon: String, name: String?, on: Boolean, size: Dp, action: androidx.glance.action.Action) {
	Column(GlanceModifier.clickable(action), horizontalAlignment = Alignment.CenterHorizontally) {
		Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
			Image(
				ImageProvider(Pics.shape(context, if (on) WShape.Cookie else WShape.Rounded, size, if (on) colors.accent else colors.palette.surface2)),
				null, GlanceModifier.size(size),
			)
			WGlyph(icon, size * 0.42f, if (on) colors.onAccent else colors.fg)
		}
		if (name != null) {
			Spacer(GlanceModifier.height(4.dp))
			WText(name, if (on) colors.accent else colors.fg, 11.5f, bold = true)
		}
	}
}

// ── scenes ─────────────────────────────────────────────────────────────────
class ScenesWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val scenes = app.repo.scenes.collectAsState().value
			val list = scenes.scenes
			val openLight = actionStartActivity(Widgets.open(context, "light"))
			if (list.isEmpty()) {
				WSurface(c, onClick = openLight) { WText("No scenes", c.muted, 13f) }
				return@provideContent
			}
			fun apply(id: String) = actionRunCallback<ApplyScene>(actionParametersOf(SCENE to id))
			when (val size = WSize.current) {
				WSize.S11 -> {
					val scene = list.firstOrNull { it.id in scenes.active } ?: list.first()
					val on = scene.id in scenes.active
					WSurface(c, if (on) WLook.Solid else WLook.Glass, WShape.Cookie, onClick = apply(scene.id), padding = 0.dp) {
						Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(scene.icon, 30.dp, if (on) c.onAccent else c.fg) }
					}
				}
				else -> WSurface(c, WLook.Glass, padding = 10.dp) {
					val count = when (size) {
						WSize.S21 -> 2
						WSize.S22 -> 4
						else -> 4
					}
					val shown = list.take(count)
					val big = size.rows >= 2 && size.wide
					if (big) {
						val active = list.firstOrNull { it.id in scenes.active }
						WLabel(active?.let { "On · ${it.name}" } ?: "Scenes", c.muted, "lightbulb_group_outline")
						Spacer(GlanceModifier.defaultWeight())
					}
					val rows = if (size == WSize.S22) shown.chunked(2) else listOf(shown)
					for (row in rows) {
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							for (scene in row) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
								SceneShape(context, c, scene.icon, if (size.rows >= 2) scene.name else null, scene.id in scenes.active, if (big) 58.dp else 46.dp, apply(scene.id))
							}
						}
					}
				}
			}
		}
	}
}

// ── a light: tap = on/off, in the strip's own colours ──────────────────────
class LightWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val home = app.repo.home.collectAsState().value
			val strips = app.repo.strips.collectAsState().value
			val node = Widgets.strip(app.repo)?.let(home::node)
			if (node == null) {
				WSurface(c, onClick = actionStartActivity(Widgets.open(context, "light"))) { WText("No strip", c.muted, 13f) }
				return@provideContent
			}
			val look = stripLook(node, strips[node.id], emptyList(), palette)
			val toggle = actionRunCallback<ToggleStrip>(actionParametersOf(NODE to node.id))
			val size = WSize.current
			val art = if (look.on) fillBitmap(look.colours, if (size == WSize.S11) 1f else look.brightness) else null
			val fg = if (look.on) Color.White else c.muted
			WSurface(c, if (look.on) WLook.Art else WLook.Glass, if (size == WSize.S11) WShape.Round else WShape.Rounded, art = art, onClick = toggle, padding = if (size == WSize.S11) 0.dp else 14.dp) {
				when (size) {
					WSize.S11 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("led_strip_variant", 28.dp, fg) }
					WSize.S41 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("led_strip_variant", 24.dp, fg)
						Spacer(GlanceModifier.width(12.dp))
						WText(node.name, fg, 15f, bold = true, modifier = GlanceModifier.defaultWeight())
						if (look.on) WNumber("${(look.brightness * 100).roundToInt()}%", 22f, fg) else WText("Off", fg, 14f)
					}
					else -> {
						WGlyph("led_strip_variant", 22.dp, fg)
						Spacer(GlanceModifier.defaultWeight())
						if (size == WSize.S22 && look.on) WNumber("${(look.brightness * 100).roundToInt()}%", 32f, fg)
						WText(node.name, fg, 14f, bold = true)
						if (size != WSize.S22 || !look.on) WText(if (look.on) "${(look.brightness * 100).roundToInt()} %" else "Off", fg, 12f)
					}
				}
			}
		}
	}
}

// ── power and cost ─────────────────────────────────────────────────────────
private fun power(watts: Double) = if (watts >= 1000) "%.1f".format(watts / 1000) to "kW" else "${watts.roundToInt()}" to "W"

class PowerWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val p = app.repo.home.collectAsState().value.provider
			val open = actionStartActivity(Widgets.open(context, "energy"))
			val (value, unit) = power(p.now)
			when (val size = WSize.current) {
				WSize.S11 -> WSurface(c, WLook.Solid, WShape.Round, onClick = open, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							WNumber(value, 20f, c.onAccent)
							WText(unit, c.onAccent, 10f)
						}
					}
				}
				WSize.S21, WSize.S41 -> WSurface(c, WLook.Glass, WShape.Pill, onClick = open, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("lightning_bolt", 22.dp, c.accent)
						Spacer(GlanceModifier.width(8.dp))
						WNumber(value, 22f, c.fg)
						Spacer(GlanceModifier.width(3.dp))
						WText(unit, c.muted, 12f)
						Spacer(GlanceModifier.defaultWeight())
						if (size == WSize.S41) WText("${eurosShort(p.cost)} this month", c.muted, 13f)
					}
				}
				else -> {
					val look = if (size == WSize.S22) WLook.Tone else WLook.Card
					WSurface(c, look, onClick = open) {
						WLabel("Power now", c.secondary(look), "lightning_bolt")
						Row(verticalAlignment = Alignment.Bottom) {
							WNumber(value, if (size == WSize.S22) 34f else 40f, c.content(look))
							Spacer(GlanceModifier.width(3.dp))
							WText(unit, c.secondary(look), 13f)
						}
						Spacer(GlanceModifier.defaultWeight())
						WText("${eurosShort(p.cost)} this month", c.content(look), 13.5f, bold = true)
						val forecast = p.forecastCost
						if (forecast != null && forecast > 0 && size.wide) {
							Spacer(GlanceModifier.height(6.dp))
							Image(ImageProvider(Pics.bar(context, ((p.cost ?: 0.0) / forecast).toFloat(), 260.dp, 8.dp, c.accent, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp), contentScale = ContentScale.FillBounds)
							Spacer(GlanceModifier.height(4.dp))
						}
						WText("forecast ${eurosShort(forecast)}", c.secondary(look), 12f)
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
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = colors(app, palette)
			val washer = app.repo.home.collectAsState().value.washers.firstOrNull()
			val open = actionStartActivity(Widgets.open(context, "devices", washer?.let { "washer" }, washer?.id))
			val head = washer?.head
			val minutes = head?.takeIf { washer.busy && it["unit"].str == "min" }?.get("state")?.str
			val text = when {
				washer == null -> "–"
				minutes != null -> minutes
				washer.busy -> "Running"
				else -> "Ready"
			}
			val running = washer?.busy == true
			when (WSize.current) {
				WSize.S11 -> WSurface(c, if (running) WLook.Solid else WLook.Glass, WShape.Round, onClick = open, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						if (minutes != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
							WNumber(minutes, 20f, c.onAccent)
							WText("min", c.onAccent, 10f)
						} else WGlyph("washing_machine", 28.dp, if (running) c.onAccent else c.green)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Glass, WShape.Pill, onClick = open, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("washing_machine", 22.dp, if (running) c.accent else c.green)
						Spacer(GlanceModifier.width(10.dp))
						Column {
							WText("Washer", c.muted, 11.5f)
							WText(if (minutes != null) "$minutes min" else text, c.fg, 15f, bold = true)
						}
					}
				}
				else -> WSurface(c, if (running) WLook.Ink else WLook.Card, onClick = open) {
					val look = if (running) WLook.Ink else WLook.Card
					WLabel(head?.get("name")?.str?.takeIf { running && it.isNotEmpty() } ?: "Washer", c.secondary(look), "washing_machine")
					Spacer(GlanceModifier.defaultWeight())
					if (minutes != null) Row(verticalAlignment = Alignment.Bottom) {
						WNumber(minutes, 40f, c.content(look))
						Spacer(GlanceModifier.width(4.dp))
						WText("min", c.secondary(look), 13f)
					} else WText(text, if (running) c.content(look) else c.green, 22f, bold = true)
				}
			}
		}
	}
}

// ── all off ────────────────────────────────────────────────────────────────
class AllOffWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val c = colors(app, app.palette.collectAsState().value)
			Action(context, c, "lightbulb_off_outline", "All lights off", actionRunCallback<AllOff>())
		}
	}
}

// ── clean ──────────────────────────────────────────────────────────────────
class VacuumWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val c = colors(app, app.palette.collectAsState().value)
			val vacuum = app.repo.home.collectAsState().value.vacuums.firstOrNull()
			val action = if (vacuum == null) actionStartActivity(Widgets.open(context, "devices")) else actionRunCallback<StartVacuum>(actionParametersOf(NODE to vacuum.id))
			val label = if (vacuum?.busy == true) vacuum.head["state"].str.replaceFirstChar(Char::uppercase).ifEmpty { "Cleaning" } else "Clean"
			Action(context, c, "robot_vacuum", label, action)
		}
	}
}

/** a one-tap action: the cookie at 1×1, a pill from 2×1 */
@Composable
private fun Action(context: Context, c: WColors, icon: String, label: String, action: androidx.glance.action.Action) {
	if (WSize.current == WSize.S11) WSurface(c, WLook.Solid, WShape.Cookie, onClick = action, padding = 0.dp) {
		Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(icon, 30.dp, c.onAccent) }
	} else WSurface(c, WLook.Solid, WShape.Pill, onClick = action, padding = 0.dp) {
		Row(GlanceModifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 24.dp, c.onAccent)
			Spacer(GlanceModifier.width(10.dp))
			WText(label, c.onAccent, 15f, bold = true)
		}
	}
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
