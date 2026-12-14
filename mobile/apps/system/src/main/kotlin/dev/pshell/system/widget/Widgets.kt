package dev.pshell.system.widget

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

/** a value over its label (`.two div`) */
@Composable
private fun Value(value: String, label: String, color: Color, muted: Color, modifier: GlanceModifier = GlanceModifier, size: Float = 20f) {
	Column(modifier) {
		WNumber(value, size, color)
		WText(label, muted, 11f)
	}
}

/**
 * One PC: the CPU as a ring (1×1), a line (2×1), CPU large with RAM,
 * temperature and GPU (2×2), all four in a strip (4×1), CPU large with
 * the others as bars (4×2). Amber only for heat; a tap on the name goes to
 * the next PC.
 */
class PcWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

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
			PcContent(colors, snap, state, Widgets.open(context, MainActivity.TAB_MONITOR, snap?.pc.orEmpty()))
		}
	}
}

@Composable
private fun PcContent(colors: WColors, snap: Snap?, state: PcState?, open: Intent) {
	val context = LocalContext.current
	val size = WSize.current
	val hot = (snap?.temp ?: 0.0) >= 85
	val look = if (size == WSize.S11) WLook.Ink else WLook.Card
	val fg = colors.content(look)
	val muted = colors.secondary(look)
	val ring = if (hot) colors.amber else colors.accent
	val name = state?.name ?: snap?.name ?: "PC"
	val icon = if ((state?.kind ?: snap?.kind) == "laptop") "laptop" else "monitor"
	val cpu = snap?.let { (it.cpu * 100).roundToInt() }
	val mem = snap?.let { Format.kib(it.memUsed) } ?: "–"
	val temp = snap?.temp?.let { "${it.roundToInt()}°" } ?: "–"
	val gpu = snap?.gpu?.let { "${(it * 100).roundToInt()}%" } ?: "–"
	val stale = snap != null && System.currentTimeMillis() - snap.at > 20 * 60_000
	val next = actionRunCallback<NextPc>(actionParametersOf())
	WSurface(colors, look, if (size == WSize.S11) WShape.Round else WShape.Rounded, onClick = actionStartActivity(open), padding = if (size == WSize.S11) 8.dp else 14.dp) {
		if (snap == null) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("chart_line", 28.dp, muted) }
			return@WSurface
		}
		when (size) {
			WSize.S11 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
				Image(ImageProvider(Pics.ring(context, listOf((snap.cpu) to ring), 56.dp, 6.dp, colors.track)), null, GlanceModifier.size(56.dp))
				WNumber("$cpu", 17f, fg)
			}
			WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Box(contentAlignment = Alignment.Center) {
					Image(ImageProvider(Pics.ring(context, listOf(snap.cpu to ring), 50.dp, 6.dp, colors.track)), null, GlanceModifier.size(50.dp))
					WNumber("$cpu", 15f, fg)
				}
				Spacer(GlanceModifier.width(10.dp))
				Column(GlanceModifier.defaultWeight().clickable(next)) {
					WText(name, fg, 13.5f, bold = true)
					WText("$mem · $temp", if (hot) colors.amber else muted, 12f)
				}
			}
			WSize.S41 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Column(GlanceModifier.clickable(next)) {
					WGlyph(icon, 18.dp, colors.accent)
					WText(name, muted, 11f)
				}
				Spacer(GlanceModifier.width(12.dp))
				Value("$cpu%", "CPU", fg, muted, GlanceModifier.defaultWeight())
				Value(mem, "RAM", fg, muted, GlanceModifier.defaultWeight())
				Value(temp, "Temp", if (hot) colors.amber else fg, muted, GlanceModifier.defaultWeight())
				Value(gpu, "GPU", fg, muted, GlanceModifier.defaultWeight())
			}
			WSize.S42 -> {
				Row(GlanceModifier.fillMaxWidth().clickable(next), verticalAlignment = Alignment.CenterVertically) {
					WLabel(name, muted, icon)
					Spacer(GlanceModifier.defaultWeight())
					if (hot) WText("Hot", colors.amber, 12f, bold = true) else if (stale) WText(Format.ago(snap.at / 1000), muted, 11f)
				}
				Spacer(GlanceModifier.height(6.dp))
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Column(GlanceModifier.defaultWeight()) {
						WNumber("$cpu%", 44f, fg)
						WText("CPU", muted, 11.5f)
					}
					Column(GlanceModifier.defaultWeight()) {
						Bars("RAM", mem, null, colors, fg, muted)
						Spacer(GlanceModifier.height(6.dp))
						Bars("Temp", temp, ((snap.temp ?: 0.0) / 100.0).toFloat(), colors, if (hot) colors.amber else fg, muted, if (hot) colors.amber else colors.accent)
						Spacer(GlanceModifier.height(6.dp))
						Bars("GPU", gpu, snap.gpu, colors, fg, muted)
					}
				}
			}
			else -> {
				Row(GlanceModifier.fillMaxWidth().clickable(next), verticalAlignment = Alignment.CenterVertically) {
					WLabel(name, muted, icon)
					Spacer(GlanceModifier.defaultWeight())
					if (stale) WText(Format.ago(snap.at / 1000), muted, 11f)
				}
				Spacer(GlanceModifier.defaultWeight())
				WNumber("$cpu%", 38f, fg)
				WText("CPU", muted, 11.5f)
				Spacer(GlanceModifier.height(6.dp))
				Row(GlanceModifier.fillMaxWidth()) {
					Value(mem.substringBefore(' '), "RAM ${mem.substringAfter(' ', "")}".trim(), fg, muted, GlanceModifier.defaultWeight(), 15f)
					Value(temp, "Temp", if (hot) colors.amber else fg, muted, GlanceModifier.defaultWeight(), 15f)
				}
			}
		}
	}
}

/** a value with a thin bar under it (4×2) */
@Composable
private fun Bars(label: String, value: String, fill: Float?, colors: WColors, fg: Color, muted: Color, bar: Color = colors.accent) {
	val context = LocalContext.current
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		WText(label, muted, 11.5f, modifier = GlanceModifier.width(40.dp))
		WText(value, fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
	}
	if (fill != null) Image(ImageProvider(Pics.bar(context, fill, 120.dp, 5.dp, bar, colors.track)), null, GlanceModifier.fillMaxWidth().height(5.dp))
}

/**
 * Every PC's updates: the count on the accent (1×1), a line (2×1), the
 * count large with each PC (2×2), a strip (4×1), the count with a row per
 * PC (4×2). Arch news show as an amber line.
 */
class UpdatesWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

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
	val size = WSize.current
	val total = waiting.sumOf { it.count }
	val news = waiting.any { it.news }
	val look = when {
		size == WSize.S11 && total > 0 -> WLook.Solid
		size == WSize.S22 && total > 0 -> WLook.Ink
		else -> WLook.Card
	}
	val fg = colors.content(look)
	val muted = colors.secondary(look)
	WSurface(colors, look, if (size == WSize.S11) WShape.Cookie else if (size == WSize.S21) WShape.Pill else WShape.Rounded, onClick = actionStartActivity(open), padding = if (size == WSize.S11) 6.dp else 14.dp) {
		when (size) {
			WSize.S11 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
				if (total > 0) WNumber("$total", 24f, fg) else WGlyph("check", 28.dp, colors.green)
			}
			WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				WGlyph(if (total > 0) "update" else "check_circle_outline", 24.dp, if (total > 0) colors.accent else colors.green)
				Spacer(GlanceModifier.width(10.dp))
				WNumber("$total", 24f, fg)
				Spacer(GlanceModifier.width(6.dp))
				WText(if (news) "News" else "Updates", if (news) colors.amber else muted, 12f, bold = news)
			}
			WSize.S41 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				WGlyph("update", 22.dp, colors.accent)
				Spacer(GlanceModifier.width(10.dp))
				WNumber("$total", 26f, fg)
				Spacer(GlanceModifier.width(12.dp))
				WText(waiting.joinToString("  ·  ") { "${it.name} ${it.count}" }, muted, 12.5f, modifier = GlanceModifier.defaultWeight())
				if (news) WText("Arch news", colors.amber, 12f, bold = true)
			}
			WSize.S42 -> Row(GlanceModifier.fillMaxSize()) {
				Column(GlanceModifier.width(110.dp)) {
					WLabel("Updates", muted, "update")
					Spacer(GlanceModifier.defaultWeight())
					WNumber("$total", 46f, fg)
					if (news) WText("Arch news", colors.amber, 12f, bold = true)
				}
				Column(GlanceModifier.defaultWeight()) {
					for (one in waiting.take(4)) Row(GlanceModifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
						WText(one.name, fg, 13.5f, modifier = GlanceModifier.defaultWeight())
						WText("${one.count}", if (one.count > 0) colors.accent else muted, 13.5f, bold = true)
					}
					if (waiting.isEmpty()) WText("All up to date", muted, 12.5f)
				}
			}
			else -> {
				WLabel("Updates", muted, "update")
				Spacer(GlanceModifier.defaultWeight())
				WNumber("$total", 46f, fg)
				WText(waiting.joinToString(" · ") { "${it.name} ${it.count}" }, muted, 12f, maxLines = 2)
				if (news) WText("Arch news", colors.amber, 12f, bold = true)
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
