package dev.pshell.core.widget

import androidx.compose.ui.unit.Dp
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.layout.height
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

import dev.pshell.lib.ui.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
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
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.core.R
import dev.pshell.core.ToPcActivity
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.Sample
import dev.pshell.lib.core.get
import dev.pshell.lib.core.As
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/**
 * The home screen widgets (docs/mockups/redesign/netcore-widgets.html): the
 * PCs with wake or lock, the server's memory, temperature and disk, and
 * clipboard or files to the PC, one layout per size. They draw what the app
 * last heard (kept in the preferences) and ask core again when they update.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

	private fun prefs(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

	fun savePcs(context: Context, pcs: List<Pc>) {
		val text = JsonObject(mapOf("devices" to JsonArray(pcs.map {
			JsonObject(mapOf("id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name), "kind" to JsonPrimitive(it.kind),
				"online" to JsonPrimitive(it.online), "waking" to JsonPrimitive(it.waking), "access" to JsonPrimitive(it.access)))
		}))).toString()
		if (prefs(context).getString("pcs", null) == text) return
		prefs(context).edit().putString("pcs", text).apply()
		scope.launch { runCatching { PcsWidget().updateAll(context) } }
	}

	fun saveSample(context: Context, sample: Sample?) {
		sample ?: return
		val text = JsonObject(mapOf(
			"mem" to JsonPrimitive(sample.memFill), "temp" to JsonPrimitive(sample.temp), "disk" to JsonPrimitive(sample.diskFill),
		)).toString()
		if (prefs(context).getString("sample", null) == text) return
		prefs(context).edit().putString("sample", text).apply()
		scope.launch { runCatching { NetcoreWidget().updateAll(context) } }
	}

	fun pcs(context: Context): List<Pc> = Pc.list(dev.pshell.lib.core.parseJson(prefs(context).getString("pcs", null) ?: "{}"))

	/** RAM, temperature and SSD as numbers, null where unknown. */
	fun numbers(context: Context): Triple<Float?, Double?, Float?> {
		val json = dev.pshell.lib.core.parseJson(prefs(context).getString("sample", null) ?: "{}")
		return Triple(json["mem"].let { (it as? JsonPrimitive)?.content?.toFloatOrNull() }, json["temp"].let { (it as? JsonPrimitive)?.content?.toDoubleOrNull() },
			json["disk"].let { (it as? JsonPrimitive)?.content?.toFloatOrNull() })
	}

	/** Fresh numbers from core with the device token (no session needed). */
	suspend fun refresh(app: App) {
		if (app.core.deviceToken == null) return
		withTimeoutOrNull(8000) {
			runCatching { savePcs(app, Pc.list(app.core.call("GET", "/api/power", auth = As.Device))) }
			runCatching { saveSample(app, Sample.of(app.core.call("GET", "/api/health/now", auth = As.Device)["sample"])) }
		}
	}
}

private fun openApp(context: Context) = actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

private fun colors(app: App) = WColors(app.palette.value, AppAccent.Netcore)

private fun stateColor(colors: WColors, pc: Pc) = when {
	pc.online -> colors.green
	pc.waking -> colors.amber
	else -> colors.faint
}

private fun stateText(pc: Pc) = when {
	pc.online -> "Awake"
	pc.waking -> "Waking"
	else -> "Asleep"
}

private fun powerAction(pc: Pc) = actionRunCallback<PcAction>(actionParametersOf(PcAction.id to pc.id, PcAction.action to if (pc.online) "lock" else "wake"))

/** wake (asleep) or lock (awake) as a square key */
@Composable
private fun PowerKey(colors: WColors, pc: Pc, size: Dp) {
	if (!pc.steer) return
	val context = LocalContext.current
	val color = if (pc.online) colors.accent else colors.green
	Box(GlanceModifier.size(size).clickable(powerAction(pc)), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Rounded, size, if (pc.online) color else color.copy(alpha = 0.18f))), null, GlanceModifier.size(size))
		WGlyph(if (pc.online) "lock_outline" else "power", size * 0.5f, if (pc.online) colors.onAccent else color)
	}
}

// ── PCs ─────────────────────────────────────────────────────────────────────
/** The first PC's key (1×1), its name and key (2×1), its state large (2×2), two in a row (4×1), a list (4×2). */
class PcsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		Widgets.refresh(app)
		val pcs = Widgets.pcs(context)
		val colors = colors(app)
		provideContent { PcsContent(colors, pcs, openApp(context)) }
	}
}

@Composable
private fun PcsContent(colors: WColors, pcs: List<Pc>, open: androidx.glance.action.Action) {
	val first = pcs.firstOrNull { it.online } ?: pcs.firstOrNull()
	when (WSize.current) {
		WSize.S11 -> WSurface(colors, if (first?.online == true) WLook.Tone else WLook.Card, WShape.Round, onClick = first?.takeIf { it.steer }?.let(::powerAction) ?: open, padding = 8.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
				WGlyph(if (first?.online == true) "lock_outline" else "power", 28.dp, if (first?.online == true) colors.accent else colors.green)
			}
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = open, padding = 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Spacer(GlanceModifier.width(8.dp))
				Column(GlanceModifier.defaultWeight()) {
					WText(first?.name ?: "PCs", colors.fg, 14f, bold = true)
					if (first != null) WText(stateText(first), stateColor(colors, first), 12f)
				}
				if (first != null) PowerKey(colors, first, 40.dp)
			}
		}
		WSize.S22 -> WSurface(colors, if (first?.online == true) WLook.Tone else WLook.Card, onClick = open, padding = 14.dp) {
			WLabel(first?.name ?: "PCs", colors.muted, if (first?.kind == "laptop") "laptop" else "monitor")
			Spacer(GlanceModifier.defaultWeight())
			if (first != null) {
				WText(stateText(first), stateColor(colors, first).takeIf { first.online } ?: colors.fg, 20f, bold = true)
				if (pcs.size > 1) WText("${pcs.size - 1} more", colors.muted, 12f)
				Spacer(GlanceModifier.height(8.dp))
				PowerKey(colors, first, 42.dp)
			} else WText("No PCs", colors.muted, 13f)
		}
		else -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
			val shown = if (WSize.current == WSize.S41) pcs.take(2) else pcs.take(4)
			if (WSize.current == WSize.S41) Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				for ((index, pc) in shown.withIndex()) {
					if (index > 0) Spacer(GlanceModifier.width(10.dp))
					Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(pc.name, colors.fg, 13.5f, bold = true)
							WText(stateText(pc), stateColor(colors, pc), 11.5f)
						}
						PowerKey(colors, pc, 34.dp)
					}
				}
			} else {
				WLabel("PCs", colors.muted, "devices")
				for (pc in shown) {
					Spacer(GlanceModifier.height(6.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph(if (pc.kind == "laptop") "laptop" else "monitor", 20.dp, if (pc.online) colors.accent else colors.faint)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(pc.name, colors.fg, 14f, bold = true)
							WText(stateText(pc), stateColor(colors, pc), 11.5f)
						}
						PowerKey(colors, pc, 34.dp)
					}
				}
			}
		}
	}
}

class PcAction : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		val pc = parameters[id] ?: return
		runCatching {
			if (parameters[action] == "lock") app.core.call("POST", "/api/power/$pc/command", JsonObject(mapOf("action" to JsonPrimitive("lock"))), As.Device)
			else app.core.call("POST", "/api/power/$pc/wake", JsonObject(mapOf("login" to JsonPrimitive(true), "stream" to JsonPrimitive(false))), As.Device)
		}
		Widgets.refresh(app)
		PcsWidget().updateAll(context)
	}

	companion object {
		val id = ActionParameters.Key<String>("id")
		val action = ActionParameters.Key<String>("action")
	}
}

class PcsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PcsWidget()
}

// ── netcore (the server) ────────────────────────────────────────────────────
/** Memory as a ring (1×1), a line (2×1), the temperature large (2×2), three numbers (4×1), three bars (4×2). */
class NetcoreWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		Widgets.refresh(app)
		val numbers = Widgets.numbers(context)
		val colors = colors(app)
		provideContent { NetcoreContent(colors, numbers, openApp(context)) }
	}
}

@Composable
private fun NetcoreContent(colors: WColors, numbers: Triple<Float?, Double?, Float?>, open: androidx.glance.action.Action) {
	val context = LocalContext.current
	val (mem, temp, disk) = numbers
	val hot = (temp ?: 0.0) >= 70
	val full = (disk ?: 0f) >= 0.9f
	val memText = mem?.let { "${(it * 100).roundToInt()}%" } ?: "–"
	val tempText = temp?.let { "${it.roundToInt()}°" } ?: "–"
	val diskText = disk?.let { "${(it * 100).roundToInt()}%" } ?: "–"
	val tempColor = if (hot) colors.amber else null
	@Composable
	fun Value(value: String, label: String, color: Color?, look: WLook, modifier: GlanceModifier) {
		Column(modifier) {
			WNumber(value, 20f, color ?: colors.content(look))
			WText(label, colors.secondary(look), 11f)
		}
	}
	@Composable
	fun BarRow(label: String, value: String, fill: Float, color: Color) {
		Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			WText(label, colors.muted, 11.5f, modifier = GlanceModifier.width(40.dp))
			Image(ImageProvider(Pics.bar(context, fill, 150.dp, 7.dp, color, colors.track)), null, GlanceModifier.defaultWeight().height(7.dp))
			WText(value, colors.fg, 12.5f, bold = true, modifier = GlanceModifier.width(46.dp))
		}
	}
	when (WSize.current) {
		WSize.S11 -> WSurface(colors, WLook.Ink, WShape.Round, onClick = open, padding = 8.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
				Image(ImageProvider(Pics.ring(context, listOf((mem ?: 0f) to colors.accent), 56.dp, 6.dp, colors.track)), null, GlanceModifier.size(56.dp))
				WNumber(mem?.let { "${(it * 100).roundToInt()}" } ?: "–", 15f, colors.content(WLook.Ink))
			}
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = open, padding = 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Spacer(GlanceModifier.width(8.dp))
				WGlyph("server_network", 22.dp, colors.accent)
				Spacer(GlanceModifier.width(10.dp))
				Column(GlanceModifier.defaultWeight()) {
					WText("$memText · $tempText", tempColor ?: colors.fg, 14f, bold = true)
					WText("netcore", colors.muted, 11.5f)
				}
			}
		}
		WSize.S22 -> WSurface(colors, WLook.Ink, onClick = open, padding = 14.dp) {
			WLabel("netcore", colors.secondary(WLook.Ink), "server_network")
			Spacer(GlanceModifier.defaultWeight())
			WNumber(tempText, 40f, tempColor ?: colors.content(WLook.Ink))
			WText("Temp", colors.secondary(WLook.Ink), 11.5f)
			Spacer(GlanceModifier.height(6.dp))
			Row(GlanceModifier.fillMaxWidth()) {
				Value(memText, "RAM", null, WLook.Ink, GlanceModifier.defaultWeight())
				Value(diskText, "SSD", if (full) colors.amber else null, WLook.Ink, GlanceModifier.defaultWeight())
			}
		}
		WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				WGlyph("server_network", 24.dp, colors.accent)
				Spacer(GlanceModifier.width(14.dp))
				Value(memText, "RAM", null, WLook.Card, GlanceModifier.defaultWeight())
				Value(tempText, "Temp", tempColor, WLook.Card, GlanceModifier.defaultWeight())
				Value(diskText, "SSD", if (full) colors.amber else null, WLook.Card, GlanceModifier.defaultWeight())
			}
		}
		else -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
			WLabel("netcore", colors.muted, "server_network")
			Spacer(GlanceModifier.defaultWeight())
			BarRow("RAM", memText, mem ?: 0f, colors.accent)
			Spacer(GlanceModifier.height(8.dp))
			BarRow("Temp", tempText, ((temp ?: 0.0) / 100.0).toFloat(), tempColor ?: colors.accent)
			Spacer(GlanceModifier.height(8.dp))
			BarRow("SSD", diskText, disk ?: 0f, if (full) colors.amber else colors.accent)
		}
	}
}

class NetcoreWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = NetcoreWidget()
}

// ── Clipboard to PC and Send to PC ──────────────────────────────────────────
/** One tap that opens [ToPcActivity] with [action]: a cookie or circle (1×1), a pill with its name (2×1 and wider). */
abstract class ToPcWidget(private val icon: String, private val label: String, private val action: String, private val solid: Boolean) : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val colors = colors(context.applicationContext as App)
		val intent = Intent(context, ToPcActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
		provideContent {
			val look = if (solid) WLook.Solid else WLook.Tone
			val fg = if (solid) colors.onAccent else colors.accent
			if (WSize.current == WSize.S11) WSurface(colors, look, if (solid) WShape.Cookie else WShape.Round, onClick = actionStartActivity(intent), padding = 6.dp) {
				Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(icon, 28.dp, fg) }
			} else WSurface(colors, look, WShape.Pill, onClick = actionStartActivity(intent), padding = 10.dp) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
					Spacer(GlanceModifier.width(8.dp))
					WGlyph(icon, 24.dp, fg)
					Spacer(GlanceModifier.width(10.dp))
					WText(label, if (solid) colors.onAccent else colors.fg, 14.5f, bold = true)
				}
			}
		}
	}
}

class ClipboardWidget : ToPcWidget("content_paste", "Clipboard", ToPcActivity.ACTION_CLIPBOARD, true)

class SendWidget : ToPcWidget("file_send_outline", "Send to PC", ToPcActivity.ACTION_FILES, false)

class ClipboardWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ClipboardWidget()
}

class SendWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = SendWidget()
}
