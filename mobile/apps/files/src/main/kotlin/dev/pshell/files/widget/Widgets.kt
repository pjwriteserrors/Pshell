package dev.pshell.files.widget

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
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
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
import dev.pshell.files.App
import dev.pshell.files.MainActivity
import dev.pshell.files.data.Format
import dev.pshell.files.data.Kind
import dev.pshell.files.data.Repo
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen widgets (mockup screen 9): a shelf, the downloads live, recent transfers. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { ShelfWidget().updateAll(app) }
			runCatching { DownloadsWidget().updateAll(app) }
			runCatching { TransfersWidget().updateAll(app) }
		}
	}

	fun open(context: Context, tab: String, add: Boolean = false): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, tab).putExtra(MainActivity.EXTRA_ADD, add)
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

/** `.wt`: the widget's small title with its icon (and an action at the end) */
@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String, end: String? = null, endIntent: Intent? = null) {
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, GlanceModifier.defaultWeight(), style = style(palette.muted, 12f), maxLines = 1)
		if (end != null && endIntent != null) Image(glyph(context, end, 18.dp, palette.fg), null, GlanceModifier.size(18.dp).clickable(actionStartActivity(endIntent)))
	}
}

class ShelfWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val shelves = app.repo.shelves.collectAsState().value
			val shelf = shelves.open.firstOrNull()
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.TAB_SHELVES))),
			) {
				Title(context, palette, "tray_full", shelf?.name ?: "Shelf", "plus", Widgets.open(context, MainActivity.TAB_SHELVES, add = true))
				Spacer(GlanceModifier.height(8.dp))
				for (item in shelf?.items.orEmpty().take(5)) {
					val icon = when (item.kind) {
						"link" -> "link_variant"
						"text" -> "text_box_outline"
						else -> Kind.of(item.label, "").icon
					}
					Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
						Image(glyph(context, icon, 16.dp, if (item.kind == "link") palette.blue else palette.muted), null, GlanceModifier.size(16.dp))
						Spacer(GlanceModifier.width(8.dp))
						Text(item.label, style = style(palette.fg, 13f), maxLines = 1)
					}
				}
			}
		}
	}
}

class DownloadsWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val summary = app.repo.summary.collectAsState().value
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.TAB_DOWNLOADS))),
			) {
				Title(context, palette, "download_outline", "Downloads")
				Spacer(GlanceModifier.height(4.dp))
				Text(Format.speed(if (summary.running > 0) summary.speed else 0.0), style = style(palette.fg, 22f, true), maxLines = 1)
				if (summary.running > 0) {
					Text(summary.name, style = style(palette.fg, 12.5f), maxLines = 1)
					Text(listOf("${(summary.fraction * 100).toInt()} %", Format.eta(summary.eta)).filter { it.isNotEmpty() }.joinToString(" · "), style = style(palette.muted, 12f), maxLines = 1)
					Spacer(GlanceModifier.height(6.dp))
					LinearProgressIndicator(summary.fraction, GlanceModifier.fillMaxWidth().height(5.dp), color = ColorProvider(palette.primary), backgroundColor = ColorProvider(palette.surface3))
				} else Text("Nothing running", style = style(palette.muted, 12f), maxLines = 1)
			}
		}
	}
}

class TransfersWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val mine = app.repo.transfers.recent.collectAsState().value
			val views = app.repo.pcsViews.collectAsState().value
			val pcs = app.core.pcs.collectAsState().value
			val lines = Repo.recent(views, pcs.associate { it.id to it.name }, mine, 3)
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.TAB_TRANSFERS))),
			) {
				Title(context, palette, "swap_horizontal", "Transfers")
				Spacer(GlanceModifier.height(6.dp))
				for (line in lines) {
					Column(GlanceModifier.padding(vertical = 2.dp)) {
						Text(line.label, style = style(palette.fg, 13f, true), maxLines = 1)
						Text("${line.from} → ${line.to} · ${Format.time(line.at)}", style = style(if (line.failed) palette.red else palette.muted, 12f), maxLines = 1)
					}
				}
			}
		}
	}
}

class ShelfWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ShelfWidget()
}

class DownloadsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = DownloadsWidget()
}

class TransfersWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TransfersWidget()
}
