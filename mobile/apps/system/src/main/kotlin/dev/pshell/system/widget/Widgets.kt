package dev.pshell.system.widget

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.compositeOver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.pshell.lib.link.PcState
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
import dev.pshell.system.App
import dev.pshell.system.MainActivity
import dev.pshell.system.data.Format
import dev.pshell.system.data.Snap
import dev.pshell.system.data.Waiting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The home screen widgets (docs/mockups/redesign/system-widgets.html): a
 * PC's load and the updates of all PCs, one layout per size.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { PcWidget().updateAll(app) }
			runCatching { UpdatesWidget().updateAll(app) }
		}
	}

	fun open(context: Context, tab: String, pc: String = ""): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, tab).putExtra(MainActivity.EXTRA_PC, pc)

	/** the PC a widget shows, by its id; "" the first one */
	fun pcOf(context: Context, widget: Int): String =
		context.getSharedPreferences("system-widgets", Context.MODE_PRIVATE).getString("pc-$widget", "").orEmpty()

	/** the last CPU values of [snap]'s PC for the widget's line (kept as the snapshots come) */
	fun history(context: Context, snap: Snap): List<Float> {
		val prefs = context.getSharedPreferences("system-widgets", Context.MODE_PRIVATE)
		val key = "cpu-${snap.pc}"
		val last = prefs.getLong("$key-at", 0)
		var values = prefs.getString(key, "").orEmpty().split(',').mapNotNull { it.toFloatOrNull() }
		if (snap.at > last) {
			values = (values + snap.cpu).takeLast(24)
			prefs.edit().putString(key, values.joinToString(",")).putLong("$key-at", snap.at).apply()
		}
		return values
	}

	fun setPc(context: Context, widget: Int, pc: String) =
		context.getSharedPreferences("system-widgets", Context.MODE_PRIVATE).edit().putString("pc-$widget", pc).apply()
}

/** The next PC on a tap of the widget's name. */
class NextPc : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		val widget = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
		val pcs = app.core.pcs.value.map { it.id }.ifEmpty { app.repo.snaps.value.keys.toList() }
		if (pcs.isEmpty()) return
		val now = Widgets.pcOf(context, widget).takeIf { it in pcs } ?: pcs.first()
		Widgets.setPc(context, widget, pcs[(pcs.indexOf(now) + 1) % pcs.size])
		PcWidget().update(context, glanceId)
	}
}

/** One PC (docs/mockups/redesign/system-widgets.html › PC load): CPU leads; amber only for heat; a tap on the name goes to the next PC. */
class PcWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		val widget = GlanceAppWidgetManager(context).getAppWidgetId(id)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snaps = app.repo.snaps.collectAsState().value
			val pcs = app.core.pcs.collectAsState().value
			val chosen = Widgets.pcOf(context, widget)
			val snap: Snap? = snaps[chosen] ?: pcs.firstNotNullOfOrNull { snaps[it.id] } ?: snaps.values.firstOrNull()
			val state = pcs.firstOrNull { it.id == snap?.pc }
			val colors = WColors(palette, AppAccent.System)
			val history = snap?.let { Widgets.history(context, it) }.orEmpty()
			PcContent(colors, snap, state, history, Widgets.open(context, MainActivity.TAB_MONITOR, snap?.pc.orEmpty()))
		}
	}
}

@Composable
private fun PcContent(colors: WColors, snap: Snap?, state: PcState?, history: List<Float>, open: Intent) {
	val context = LocalContext.current
	val size = WSize.current
	val hot = (snap?.temp ?: 0.0) >= 85
	val ring = if (hot) colors.amber else colors.accent
	val name = state?.name ?: snap?.name ?: tr("PC")
	val icon = if ((state?.kind ?: snap?.kind) == "laptop") "laptop" else "monitor"
	val cpu = snap?.let { (it.cpu * 100).roundToInt() }
	val mem = snap?.let { Format.kib(it.memUsed) } ?: "–"
	val temp = snap?.temp?.let { "${it.roundToInt()}°" } ?: "–"
	val gpu = snap?.gpu?.let { "${(it * 100).roundToInt()}%" } ?: "–"
	val tempColor = if (hot) colors.amber else colors.fg
	val go = actionStartActivity(open)
	val next = actionRunCallback<NextPc>(actionParametersOf())
	@Composable
	fun CpuRing(side: Dp, stroke: Dp, text: Float) {
		Box(GlanceModifier.size(side), contentAlignment = Alignment.Center) {
			Image(ImageProvider(Pics.ring(context, listOf((snap?.cpu ?: 0f) to ring), side, stroke, colors.track)), null, GlanceModifier.size(side))
			WNumber("${cpu ?: "–"}", text, colors.fg)
		}
	}
	@Composable
	fun Spark(width: Dp, height: Dp, modifier: GlanceModifier) {
		// a line needs a few points: two make a straight ramp that says nothing
		if (history.size >= 4) Image(ImageProvider(Pics.line(context, history, width, height, ring)), null, modifier.height(height), contentScale = ContentScale.FillBounds)
		else Spacer(modifier.height(height))
	}
	if (snap == null) {
		if (size == WSize.S11 || size == WSize.S12) Single(colors.palette.surface, WShape.Round, go) { WGlyph("chart_line", 24.dp, colors.muted) }
		else Line(colors, WLook.Card, go, name, tr("No numbers yet"), lead = { Tile("chart_line", colors.faint) })
		return
	}
	when (size) {
		WSize.S11, WSize.S12 -> Single(colors.palette.surface, WShape.Round, go) {
			Image(ImageProvider(Pics.ring(context, listOf(snap.cpu to ring), 46.dp, 5.dp, colors.track)), null, GlanceModifier.size(46.dp))
			WNumber("$cpu", 15f, colors.fg)
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Rounded, null, go, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				CpuRing(44.dp, 5.dp, 14f)
				HGap(10.dp)
				Column(GlanceModifier.defaultWeight().clickable(next)) {
					WText(name, colors.fg, 14f, bold = true)
					WText(temp, if (hot) colors.amber else colors.muted, 12f, bold = hot)
				}
			}
		}
		WSize.S31 -> Line(colors, WLook.Card, go, name, "$mem · $temp" + (snap.gpu?.let { " · GPU $gpu" } ?: ""), if (hot) colors.amber else null, lead = { CpuRing(48.dp, 5.dp, 15f) })
		WSize.S41 -> WSurface(colors, WLook.Card, WShape.Rounded, null, go, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Box(GlanceModifier.clickable(next)) { Tile(icon, colors.accent) }
				HGap(14.dp)
				Value("$cpu%", "CPU", colors.fg, colors.muted, modifier = GlanceModifier.defaultWeight())
				Value(mem.substringBefore(' '), "RAM ${mem.substringAfter(' ', "")}".trim(), colors.fg, colors.muted, modifier = GlanceModifier.defaultWeight())
				Value(temp, tr("Temp"), tempColor, colors.muted, modifier = GlanceModifier.defaultWeight())
				Value(gpu, "GPU", colors.fg, colors.muted, modifier = GlanceModifier.defaultWeight())
			}
		}
		WSize.S22, WSize.S32 -> {
			val wide = size == WSize.S32
			WSurface(colors, WLook.Card, WShape.Rounded, null, go, 14.dp) {
				Box(GlanceModifier.clickable(next)) { Head(icon, name, colors.muted) }
				Fill()
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Hero("$cpu%", 44f, if (hot) colors.amber else colors.fg, share = if (wide) 0.55f else 1f)
					if (wide) {
						HGap(10.dp)
						Spark(90.dp, 34.dp, GlanceModifier.defaultWeight())
					}
				}
				if (!wide) WText("CPU", colors.muted, 11.5f)
				Fill()
				Row(GlanceModifier.fillMaxWidth()) {
					Value(mem.substringBefore(' '), if (wide) "RAM ${mem.substringAfter(' ', "")}".trim() else mem.substringAfter(' ', "GB"), colors.fg, colors.muted, 15f, GlanceModifier.defaultWeight())
					Value(temp, tr("Temp"), tempColor, colors.muted, 15f, GlanceModifier.defaultWeight())
					if (wide) Value(gpu, "GPU", colors.fg, colors.muted, 15f, GlanceModifier.defaultWeight())
				}
			}
		}
		else -> WSurface(colors, WLook.Card, WShape.Rounded, null, go, 14.dp) {
			Box(GlanceModifier.clickable(next)) {
				Head(icon, name, colors.muted) {
					val stale = System.currentTimeMillis() - snap.at > 20 * 60_000
					if (hot) WText(tr("Hot"), colors.amber, 12f, bold = true) else if (stale) WText(Format.ago(snap.at / 1000), colors.muted, 11f)
				}
			}
			Fill()
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				Hero("$cpu%", 44f, if (hot) colors.amber else colors.fg, share = 0.4f)
				HGap(4.dp)
				WText("CPU", colors.muted, 12f)
				HGap(14.dp)
				Spark(180.dp, 40.dp, GlanceModifier.defaultWeight())
			}
			Fill()
			Row(GlanceModifier.fillMaxWidth()) {
				Value(mem, "RAM", colors.fg, colors.muted, 15f, GlanceModifier.defaultWeight())
				Value(temp, tr("Temp"), tempColor, colors.muted, 15f, GlanceModifier.defaultWeight())
				Value(gpu, "GPU", colors.fg, colors.muted, 15f, GlanceModifier.defaultWeight())
			}
		}
	}
}

/** Every PC's updates (docs/mockups/redesign/system-widgets.html › Updates): the count leads, Arch news in amber. */
class UpdatesWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val waiting = app.repo.waiting.collectAsState().value.values.sortedBy { it.name.lowercase() }
			UpdatesContent(WColors(palette, AppAccent.System), waiting, Widgets.open(context, MainActivity.TAB_UPDATES))
		}
	}
}

@Composable
private fun UpdatesContent(colors: WColors, waiting: List<Waiting>, open: Intent) {
	val context = LocalContext.current
	val total = waiting.sumOf { it.count }
	val news = waiting.any { it.news }
	val go = actionStartActivity(open)
	val per = waiting.filter { it.count > 0 }.joinToString(" · ") { "${it.name} ${it.count}" }.ifEmpty { tr("All up to date") }
	val title = if (total == 0) tr("Up to date") else trn(total, "%d update", "%d updates")
	val icon = if (total > 0) "update" else "check_circle_outline"
	@Composable
	fun Split(width: Dp) {
		val parts = waiting.filter { it.count > 0 }
		if (parts.isEmpty()) return
		Row(GlanceModifier.fillMaxWidth().height(8.dp)) {
			parts.forEachIndexed { index, one ->
				if (index > 0) HGap(3.dp)
				val share = one.count.toFloat() / total
				Image(ImageProvider(Pics.bar(context, 1f, width * share, 8.dp, if (index == 0) colors.accent else colors.accent.copy(alpha = 0.45f), colors.track)), null,
					GlanceModifier.width(width * share).height(8.dp), contentScale = ContentScale.FillBounds)
			}
		}
	}
	when (WSize.current) {
		WSize.S11, WSize.S12 -> Single(if (total > 0) colors.accent else colors.green.copy(alpha = 0.22f).compositeOver(colors.palette.surface), WShape.Cookie, go) {
			if (total > 0) WNumber("$total", 18f, colors.onAccent) else WGlyph("check", 24.dp, colors.green)
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Rounded, null, go, 12.dp) {
			Head(icon, tr("Updates"), colors.muted)
			Fill()
			Hero("$total", 26f, if (total > 0) colors.fg else colors.green, 12.dp)
		}
		WSize.S31 -> Line(colors, WLook.Card, go, title, per, lead = { Tile(icon, if (total > 0) colors.accent else colors.green) })
		WSize.S41 -> Line(colors, WLook.Card, go, title, per, lead = { Tile(icon, if (total > 0) colors.accent else colors.green) },
			end = { if (news) WText(tr("Arch news"), colors.amber, 12f, bold = true) })
		WSize.S22, WSize.S32 -> {
			val look = if (total > 0) WLook.Ink else WLook.Card
			// by the real width: a "2×2" on a wide grid has the room of a 3×2 elsewhere
			val wide = androidx.glance.LocalSize.current.width >= 175.dp
			WSurface(colors, look, WShape.Rounded, null, go, 14.dp) {
				Head("update", tr("Updates"), colors.secondary(look))
				Fill()
				Hero("$total", 44f, if (total > 0) colors.content(look) else colors.green)
				// Arch news under the count, never beside the label where it collides
				if (news && wide) WText(tr("Arch news"), colors.amber, 12f, bold = true)
				Fill()
				if (wide) {
					Split(150.dp)
					Gap(6.dp)
				}
				WText(per, colors.secondary(look), if (wide) 12f else 11f, maxLines = 2)
			}
		}
		else -> WSurface(colors, WLook.Card, WShape.Rounded, null, go, 14.dp) {
			Row(GlanceModifier.fillMaxSize()) {
				Column(GlanceModifier.width(110.dp).fillMaxHeight()) {
					Head("update", tr("Updates"), colors.muted)
					Fill()
					Hero("$total", 44f, if (total > 0) colors.fg else colors.green, share = 0.35f)
					if (news) WText(tr("Arch news"), colors.amber, 12f, bold = true)
				}
				HGap(14.dp)
				Column(GlanceModifier.defaultWeight().fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
					for (one in waiting.take(4)) Row(GlanceModifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
						WText(one.name, colors.fg, 14f, modifier = GlanceModifier.defaultWeight())
						WText("${one.count}", if (one.count > 0) colors.accent else colors.muted, 14f, bold = true)
					}
					if (waiting.isEmpty()) WText(tr("All up to date"), colors.muted, 12.5f)
				}
			}
		}
	}
}

class PcWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PcWidget()
}

class UpdatesWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = UpdatesWidget()
}
