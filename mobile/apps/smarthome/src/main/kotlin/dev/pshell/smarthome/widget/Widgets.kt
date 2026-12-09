package dev.pshell.smarthome.widget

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
			for (widget in listOf(ScenesWidget(), LightWidget(), PowerWidget(), WasherWidget(), AllOffWidget(), VacuumWidget())) runCatching { widget.updateAll(app) }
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
private fun fill(colours: List<Color>, fill: Float, width: Int = 400, height: Int = 160): ImageProvider {
	val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
	val right = (width * fill.coerceIn(0.02f, 1f))
	val list = colours.ifEmpty { listOf(Color.Gray) }.map { it.toArgb() }.let { if (it.size == 1) it + it else it }
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, width.toFloat(), 0f, list.toIntArray(), null, Shader.TileMode.CLAMP); alpha = 230 }
	Canvas(bitmap).drawRect(RectF(0f, 0f, right, height.toFloat()), paint)
	return ImageProvider(bitmap)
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

// ── scenes, 4×1 ────────────────────────────────────────────────────────────
class ScenesWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val scenes = app.repo.scenes.collectAsState().value
			Row(GlanceModifier.fillMaxSize()) {
				val list = scenes.scenes.take(4)
				if (list.isEmpty()) Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "light")))) { Text("No scenes", style = style(palette.muted, 13f)) }
				list.forEachIndexed { index, scene ->
					val on = scene.id in scenes.active
					if (index > 0) Spacer(GlanceModifier.width(8.dp))
					Box(
						GlanceModifier.defaultWeight().fillMaxHeight().background(provider(if (on) palette.primarySoft.copy(alpha = 0.35f) else palette.widget)).cornerRadius(20.dp)
							.clickable(actionRunCallback<ApplyScene>(actionParametersOf(SCENE to scene.id))),
						contentAlignment = Alignment.Center,
					) {
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							Image(glyph(context, scene.icon, 24.dp, if (on) palette.primary else palette.fg), scene.name, GlanceModifier.size(24.dp))
							Text(scene.name, style = style(if (on) palette.primary else palette.fg, 11.5f, bold = true), maxLines = 1)
						}
					}
				}
			}
		}
	}
}

// ── a light, 2×1: tap = on/off ─────────────────────────────────────────────
class LightWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val home = app.repo.home.collectAsState().value
			val strips = app.repo.strips.collectAsState().value
			val node = Widgets.strip(app.repo)?.let(home::node)
			if (node == null) {
				Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "light")))) { Text("No strip", style = style(palette.muted, 13f)) }
				return@provideContent
			}
			val look = stripLook(node, strips[node.id], emptyList(), palette)
			Box(
				GlanceModifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp)
					.clickable(actionRunCallback<ToggleStrip>(actionParametersOf(NODE to node.id))),
			) {
				if (look.on) Image(fill(look.colours, look.brightness), null, GlanceModifier.fillMaxSize().cornerRadius(26.dp), contentScale = ContentScale.FillBounds)
				val fg = if (look.on) Color.White else palette.muted
				Column(GlanceModifier.fillMaxSize().padding(14.dp)) {
					Image(glyph(context, "led_strip_variant", 22.dp, fg), null, GlanceModifier.size(22.dp))
					Spacer(GlanceModifier.defaultWeight())
					Text(node.name, style = style(fg, 14f, bold = true), maxLines = 1)
					Text(if (look.on) "${(look.brightness * 100).roundToInt()} %" else "Off", style = style(fg, 12f), maxLines = 1)
				}
			}
		}
	}
}

// ── power and cost, 2×2 ────────────────────────────────────────────────────
class PowerWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val p = app.repo.home.collectAsState().value.provider
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "energy")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "lightning_bolt", "Power")
					Text(if (p.now >= 1000) "%.1f kW".format(p.now / 1000) else "${p.now.roundToInt()} W", style = style(palette.fg, 26f, bold = true), maxLines = 1)
					Spacer(GlanceModifier.defaultWeight())
					Text("${eurosShort(p.cost)} this month", style = style(palette.fg, 13.5f), maxLines = 1)
					Text("forecast ${eurosShort(p.forecastCost)}", style = style(palette.muted, 12f), maxLines = 1)
				}
			}
		}
	}
}

// ── the washer, 2×1 ────────────────────────────────────────────────────────
class WasherWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val washer = app.repo.home.collectAsState().value.washers.firstOrNull()
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "devices", washer?.let { "washer" }, washer?.id)))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "washing_machine", "Washer")
					val head = washer?.head
					val text = when {
						washer == null -> "–"
						washer.busy -> head["state"].str.takeIf { head["unit"].str == "min" }?.let { "$it min" } ?: "Running"
						else -> "Ready"
					}
					Text(text, style = style(palette.fg, 22f, bold = true), maxLines = 1)
				}
			}
		}
	}
}

// ── all off, 1×1 ───────────────────────────────────────────────────────────
class AllOffWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			Small(context, palette, "lightbulb_off_outline", "All off", GlanceModifier.clickable(actionRunCallback<AllOff>()))
		}
	}
}

// ── clean, 1×1 ─────────────────────────────────────────────────────────────
class VacuumWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val vacuum = app.repo.home.collectAsState().value.vacuums.firstOrNull()
			val action = if (vacuum == null) actionStartActivity(Widgets.open(context, "devices")) else actionRunCallback<StartVacuum>(actionParametersOf(NODE to vacuum.id))
			Small(context, palette, "robot_vacuum", "Clean", GlanceModifier.clickable(action))
		}
	}
}

@Composable
private fun Small(context: Context, palette: Palette, icon: String, label: String, modifier: GlanceModifier) {
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp), contentAlignment = Alignment.Center) {
		Column(horizontalAlignment = Alignment.CenterHorizontally) {
			Image(glyph(context, icon, 26.dp, palette.primary), label, GlanceModifier.size(26.dp))
			Text(label, style = style(palette.fg, 11.5f), maxLines = 1)
		}
	}
}

class ScenesWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ScenesWidget()
}

class LightWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = LightWidget()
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
