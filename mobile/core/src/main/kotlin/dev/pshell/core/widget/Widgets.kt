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
import androidx.compose.ui.graphics.compositeOver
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

	/** Draws all of netcore's widgets again (the language or the look changed). */
	fun redraw(context: Context) {
		scope.launch {
			runCatching { PcsWidget().updateAll(context) }
			runCatching { NetcoreWidget().updateAll(context) }
			runCatching { ClipboardWidget().updateAll(context) }
			runCatching { SendWidget().updateAll(context) }
		}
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
	pc.online -> tr("Awake")
	pc.waking -> tr("Waking")
	else -> tr("Asleep")
}

private fun powerAction(pc: Pc) = actionRunCallback<PcAction>(actionParametersOf(PcAction.id to pc.id, PcAction.action to if (pc.online) "lock" else "wake"))

/** wake (asleep) or lock (awake) as a key */
@Composable
private fun PowerKey(colors: WColors, pc: Pc, size: Dp = 44.dp) {
	if (!pc.steer) return
	if (pc.online) Key("lock_outline", colors.accent, colors.onAccent, powerAction(pc), size)
	else Key("power", colors.green.copy(alpha = 0.2f), colors.green, powerAction(pc), size)
}

private fun pcIcon(pc: Pc?) = if (pc?.kind == "laptop") "laptop" else "monitor"

// ── PCs ─────────────────────────────────────────────────────────────────────
/** docs/mockups/redesign/netcore-widgets.html › PCs: 1×1 · 2×1 · 3×1 · 5×1 · 2×2 · 3×2 · 5×2 */
class PcsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		Widgets.refresh(app)
		val pcs = Widgets.pcs(context)
		val colors = colors(app)
		provideContent { PcsContent(colors, pcs, openApp(context)) }
	}
}

@Composable
private fun PcRow(colors: WColors, pc: Pc, look: WLook) {
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Tile(pcIcon(pc), if (pc.online) colors.accent else colors.faint, 34.dp)
		HGap(10.dp)
		Column(GlanceModifier.defaultWeight()) {
			WText(pc.name, colors.content(look), 14.5f, bold = true)
			WText(stateText(pc), if (pc.online || pc.waking) stateColor(colors, pc) else colors.secondary(look), 12f, bold = pc.online)
		}
		PowerKey(colors, pc, 36.dp)
	}
}

@Composable
private fun PcsContent(colors: WColors, pcs: List<Pc>, open: androidx.glance.action.Action) {
	val first = pcs.firstOrNull { it.online } ?: pcs.firstOrNull()
	val others = pcs.size - 1
	if (first == null) {
		Line(colors, WLook.Card, open, tr("No PCs"), lead = { Tile("devices", colors.faint) })
		return
	}
	val stateSub = stateText(first)
	val subColor = if (first.online || first.waking) stateColor(colors, first) else null
	when (WSize.current) {
		WSize.S11, WSize.S12 -> Single(if (first.online) colors.accent else colors.green.copy(alpha = 0.22f).compositeOverSurface(colors), WShape.Round, first.takeIf { it.steer }?.let(::powerAction) ?: open) {
			WGlyph(if (first.online) "lock_outline" else "power", 26.dp, if (first.online) colors.onAccent else colors.green)
		}
		WSize.S21 -> Line(colors, WLook.Card, open, first.name, stateSub, subColor, end = { PowerKey(colors, first, 36.dp) })
		WSize.S31 -> Line(colors, WLook.Card, open, first.name, stateSub, subColor, lead = { Tile(pcIcon(first), if (first.online) colors.accent else colors.faint) }, end = { PowerKey(colors, first) })
		WSize.S41 -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				for ((index, pc) in pcs.take(2).withIndex()) {
					if (index > 0) HGap(12.dp)
					Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						Tile(pcIcon(pc), if (pc.online) colors.accent else colors.faint, 34.dp)
						HGap(8.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(pc.name, colors.fg, 14f, bold = true)
							WText(stateText(pc), if (pc.online) colors.green else colors.muted, 11.5f, bold = pc.online)
						}
						PowerKey(colors, pc, 36.dp)
					}
				}
			}
		}
		WSize.S22, WSize.S32 -> {
			val look = if (first.online) WLook.Tone else WLook.Card
			val wide = WSize.current == WSize.S32
			WSurface(colors, look, WShape.Rounded, null, open, 14.dp) {
				Head(pcIcon(first), first.name, colors.secondary(look))
				Fill()
				Hero(stateSub, if (wide) 32f else 24f, if (first.online) colors.green else colors.content(look))
				Fill()
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					if (wide && first.steer) {
						if (first.online) WideKey("lock_outline", tr("Lock"), colors.accent, colors.onAccent, powerAction(first))
						else WideKey("power", tr("Wake"), colors.green, colors.palette.bg, powerAction(first))
					} else PowerKey(colors, first)
					Spacer(GlanceModifier.defaultWeight())
					if (others > 0) WText(if (wide) pcs.filter { it != first }.joinToString(" · ") { "${it.name} ${stateText(it).lowercase(Lang.locale)}" } else "+$others", colors.secondary(look), 12f)
				}
			}
		}
		else -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 14.dp) {
			Head("devices", "PCs", colors.muted) { WText(tr("%d of %d awake", pcs.count { it.online }, pcs.size), colors.muted, 12f) }
			Fill()
			val shown = if (WSize.current == WSize.S42) pcs.take(2) else pcs.take(4)
			for ((index, pc) in shown.withIndex()) {
				if (index > 0) Gap(8.dp)
				PcRow(colors, pc, WLook.Card)
			}
			Fill()
		}
	}
}

private fun androidx.compose.ui.graphics.Color.compositeOverSurface(colors: WColors) = this.compositeOver(colors.palette.surface)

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
/** docs/mockups/redesign/netcore-widgets.html › netcore: the temperature leads, RAM and SSD beside it */
class NetcoreWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
	val diskColor = if (full) colors.amber else null
	@Composable
	fun BarRow(label: String, value: String, fill: Float, color: Color) {
		Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			WText(label, colors.muted, 12f, modifier = GlanceModifier.width(44.dp))
			Bar(fill, color, colors.track, 200.dp, 6.dp, GlanceModifier.defaultWeight())
			WText(value, colors.fg, 13.5f, bold = true, modifier = GlanceModifier.width(48.dp).padding(start = 8.dp))
		}
	}
	when (WSize.current) {
		WSize.S11, WSize.S12 -> Single(colors.palette.surface, WShape.Round, open) {
			Image(ImageProvider(Pics.ring(context, listOf((mem ?: 0f) to colors.accent), 46.dp, 5.dp, colors.track)), null, GlanceModifier.size(46.dp))
			WNumber(mem?.let { "${(it * 100).roundToInt()}" } ?: "–", 14f, colors.fg)
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 12.dp) {
			Head("server_network", "netcore", colors.muted)
			Fill()
			Hero(tempText, 26f, tempColor ?: colors.fg, 12.dp)
		}
		WSize.S31 -> Line(colors, WLook.Card, open, "$tempText · $memText", "RAM $memText · SSD $diskText", lead = { Tile("server_network", colors.accent) })
		WSize.S41 -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Tile("server_network", colors.accent)
				HGap(14.dp)
				Value(tempText, tr("Temp"), tempColor ?: colors.fg, colors.muted, modifier = GlanceModifier.defaultWeight())
				Value(memText, "RAM", colors.fg, colors.muted, modifier = GlanceModifier.defaultWeight())
				Value(diskText, "SSD", diskColor ?: colors.fg, colors.muted, modifier = GlanceModifier.defaultWeight())
			}
		}
		WSize.S22, WSize.S32 -> {
			val ink = colors.content(WLook.Ink)
			val inkMuted = colors.secondary(WLook.Ink)
			val wide = WSize.current == WSize.S32
			WSurface(colors, WLook.Ink, WShape.Rounded, null, open, 14.dp) {
				Head("server_network", "netcore", inkMuted)
				Fill()
				Hero(tempText, 44f, tempColor ?: ink)
				Fill()
				Row(GlanceModifier.fillMaxWidth()) {
					Column(GlanceModifier.defaultWeight()) {
						WNumber(memText, 15f, ink)
						if (wide) Bar(mem ?: 0f, colors.accent, colors.track, 70.dp, 6.dp, GlanceModifier.fillMaxWidth())
						WText("RAM", inkMuted, 11f)
					}
					HGap(10.dp)
					Column(GlanceModifier.defaultWeight()) {
						WNumber(diskText, 15f, diskColor ?: ink)
						if (wide) Bar(disk ?: 0f, diskColor ?: colors.accent, colors.track, 70.dp, 6.dp, GlanceModifier.fillMaxWidth())
						WText("SSD", inkMuted, 11f)
					}
				}
			}
		}
		else -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 14.dp) {
			Head("server_network", "netcore", colors.muted)
			Fill()
			BarRow(tr("Temp"), tempText, ((temp ?: 0.0) / 100.0).toFloat(), tempColor ?: colors.accent)
			Gap(8.dp)
			BarRow("RAM", memText, mem ?: 0f, colors.accent)
			Gap(8.dp)
			BarRow("SSD", diskText, disk ?: 0f, diskColor ?: colors.accent)
			Fill()
		}
	}
}

class NetcoreWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = NetcoreWidget()
}

// ── Clipboard to PC and Send to PC ──────────────────────────────────────────
/** One tap that opens [ToPcActivity] with [action]: 1×1 · 2×1 · 3×1 · 5×1 (docs/mockups/redesign/netcore-widgets.html). */
abstract class ToPcWidget(private val icon: String, private val label: String, private val short: String, private val action: String, private val solid: Boolean) : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		val colors = colors(app)
		val pc = Widgets.pcs(context).firstOrNull { it.online }?.name
		val intent = Intent(context, ToPcActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
		val go = actionStartActivity(intent)
		provideContent {
			val look = if (solid) WLook.Solid else WLook.Tone
			val fg = if (solid) colors.onAccent else colors.accent
			when (WSize.current) {
				// the two 1×1 actions (Clipboard, Send) are a pair: the same filled round button, only the icon differs
				WSize.S11, WSize.S12 -> Single(colors.accent, WShape.Round, go) {
					WGlyph(icon, 28.dp, colors.onAccent)
				}
				WSize.S21, WSize.S22 -> WSurface(colors, look, WShape.Rounded, null, go, 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph(icon, 22.dp, fg)
						HGap(8.dp)
						WText(tr(short), colors.content(look), 15f, bold = true)
					}
				}
				WSize.S31, WSize.S32 -> Line(colors, look, go, tr(label), pc?.let { tr("to %s", it) }, lead = { Tile(icon, if (solid) colors.onAccent else colors.accent) })
				else -> Line(colors, look, go, tr(label), pc?.let { tr("to %s", it) } ?: tr("to the PC"), lead = { Tile(icon, if (solid) colors.onAccent else colors.accent) },
					end = { Key("arrow_right", if (solid) colors.onAccent else colors.accent, if (solid) colors.accent else colors.onAccent, go) })
			}
		}
	}
}

class ClipboardWidget : ToPcWidget("content_paste", "Clipboard", "Clipboard", ToPcActivity.ACTION_CLIPBOARD, true)

class SendWidget : ToPcWidget("file_send_outline", "Send to PC", "Send", ToPcActivity.ACTION_FILES, false)

class ClipboardWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ClipboardWidget()
}

class SendWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = SendWidget()
}
