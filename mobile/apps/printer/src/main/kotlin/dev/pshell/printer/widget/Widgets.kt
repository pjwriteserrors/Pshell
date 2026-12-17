package dev.pshell.printer.widget

import dev.pshell.lib.ui.tr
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
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.printer.App
import dev.pshell.printer.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The home screen widget: the spool in the printer. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { FilamentWidget().updateAll(app) }
		}
	}

	/** [ask]: filament (the tab), weigh, load, swap */
	fun open(context: Context, ask: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, if (ask == "filament" || ask == "weigh") "filament" else "print")
			.apply { if (ask != "filament") putExtra(MainActivity.EXTRA_ASK, ask) }
}

private fun app(context: Context) = context.applicationContext as App

private fun colors(app: App, palette: Palette) = WColors(palette, AppAccent.Files)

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
			fun open(node: String) = actionStartActivity(Widgets.open(context, node))
			val size = WSize.current
			if (size == WSize.S22 || size == WSize.S32 || size == WSize.S42) {
				val look = WLook.Ink
				Panel(c.fill(look), open("filament")) {
					Head(tr("In the printer"), c.secondary(look), "printer_3d", c.accent)
					Fill()
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SpoolRing(context, c, spool, 58.dp) }
					Fill()
					Row(verticalAlignment = Alignment.Bottom) {
						Hero(spool?.left?.roundToInt()?.toString() ?: "–", 28f, c.content(look), 90.dp)
						Spacer(GlanceModifier.width(3.dp))
						WText("g", c.secondary(look), 12f, bold = true)
					}
					WText(spool?.label ?: if (f == null) tr("Filament") else tr("None"), c.secondary(look), 12.5f)
				}
				return@provideContent
			}
			val (title, sub, button) = when {
				waiting != null -> Triple(tr("Load %s", f.spool(waiting.spool)?.label ?: tr("a spool")), tr("%1\$s · layer %2\$d", plan.name, waiting.layer), "play" to open("load"))
				next != null -> Triple(
					tr("Swap %s", dev.pshell.printer.data.Filament.countdown(dev.pshell.printer.data.Filament.secondsUntil(next, System.currentTimeMillis()))),
					tr("%1\$s · layer %2\$d", plan.name, next.layer), "skip_next" to open("swap"),
				)
				else -> Triple(
					spool?.let { "${it.label} · ${it.left.roundToInt()} g" } ?: if (f == null) tr("Filament") else tr("None in the printer"),
					f?.let { stock -> listOfNotNull(tr("Stock · %s", dev.pshell.printer.data.Filament.weight(stock.stock.grams)), stock.spools.firstOrNull { it.low }?.let { tr("%s low", it.label) }).joinToString(" · ") }.orEmpty(),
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
private fun SpoolRing(context: Context, c: WColors, spool: dev.pshell.printer.data.Spool?, size: Dp) {
	val colour = spool?.let { Color(it.colour) } ?: c.faint
	Image(ImageProvider(Pics.ring(context, listOf((spool?.percent ?: 0.0).toFloat() to colour), size, size * 0.17f, c.track)), null, GlanceModifier.size(size))
}

class FilamentWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = FilamentWidget()
}

