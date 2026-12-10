package dev.pshell.system.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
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
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.system.App
import dev.pshell.system.MainActivity
import dev.pshell.system.data.Format
import dev.pshell.system.data.Snap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The home screen widgets (mockup screen 10): a PC's numbers, the updates of all PCs. */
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

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
private fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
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

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

/** `.two div`: a value over its label */
@Composable
private fun Value(palette: Palette, value: String, label: String, modifier: GlanceModifier, color: Color = palette.fg) {
	Column(modifier) {
		Text(value, style = style(color, 18f, true), maxLines = 1)
		Text(label, style = style(palette.muted, 11f), maxLines = 1)
	}
}

/** The next PC on a tap of the widget's title. */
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

/** One PC: CPU, RAM, temperature, GPU; small as a 2×2, a row when wide. A tap on its name goes to the next PC. */
class PcWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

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
			val wide = LocalSize.current.width > LocalSize.current.height * 1.8f
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.TAB_MONITOR, snap?.pc.orEmpty()))),
			) {
				Row(GlanceModifier.fillMaxWidth().clickable(actionRunCallback<NextPc>(actionParametersOf())), verticalAlignment = Alignment.CenterVertically) {
					Image(glyph(context, if ((state?.kind ?: snap?.kind) == "laptop") "laptop" else "monitor", 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
					Spacer(GlanceModifier.width(6.dp))
					Text(state?.name ?: snap?.name ?: "PC", GlanceModifier.defaultWeight(), style = style(palette.muted, 12f), maxLines = 1)
					val stale = snap != null && System.currentTimeMillis() - snap.at > 20 * 60_000
					if (stale) Text(Format.ago(snap!!.at / 1000), style = style(palette.muted, 11f), maxLines = 1)
				}
				Spacer(GlanceModifier.height(8.dp))
				if (snap == null) {
					Text("Open System once", style = style(palette.muted, 12f), maxLines = 2)
					return@Column
				}
				val hot = (snap.temp ?: 0.0) >= 85
				val cpu = "${(snap.cpu * 100).roundToInt()} %"
				val mem = Format.kib(snap.memUsed)
				val temp = snap.temp?.let { "${it.roundToInt()}°" } ?: "–"
				val gpu = snap.gpu?.let { "${(it * 100).roundToInt()} %" } ?: "–"
				if (wide) Row(GlanceModifier.fillMaxWidth()) {
					Value(palette, cpu, "CPU", GlanceModifier.defaultWeight())
					Value(palette, mem, "RAM", GlanceModifier.defaultWeight())
					Value(palette, temp, "Temp", GlanceModifier.defaultWeight(), if (hot) palette.amber else palette.fg)
					Value(palette, gpu, "GPU", GlanceModifier.defaultWeight())
				} else {
					Row(GlanceModifier.fillMaxWidth()) {
						Value(palette, cpu, "CPU", GlanceModifier.defaultWeight())
						Value(palette, mem.substringBefore(' '), mem.substringAfter(' '), GlanceModifier.defaultWeight())
					}
					Spacer(GlanceModifier.height(8.dp))
					Row(GlanceModifier.fillMaxWidth()) {
						Value(palette, temp, "Temp", GlanceModifier.defaultWeight(), if (hot) palette.amber else palette.fg)
						Value(palette, gpu, "GPU", GlanceModifier.defaultWeight())
					}
				}
			}
		}
	}
}

/** Every PC's updates in all, each PC's count, whether Arch news wait. */
class UpdatesWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val waiting = app.repo.waiting.collectAsState().value.values.sortedBy { it.name.lowercase() }
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.TAB_UPDATES))),
			) {
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Image(glyph(context, "update", 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
					Spacer(GlanceModifier.width(6.dp))
					Text("Updates", style = style(palette.muted, 12f), maxLines = 1)
				}
				Spacer(GlanceModifier.height(4.dp))
				Text("${waiting.sumOf { it.count }}", style = style(palette.fg, 30f, true), maxLines = 1)
				Text(waiting.joinToString(" · ") { "${it.name} ${it.count}" }, style = style(palette.muted, 12f), maxLines = 2)
				if (waiting.any { it.news }) {
					Spacer(GlanceModifier.height(6.dp))
					Text("Arch news", style = style(palette.amber, 12f), maxLines = 1)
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
