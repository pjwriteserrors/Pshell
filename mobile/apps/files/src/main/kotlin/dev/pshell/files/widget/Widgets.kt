package dev.pshell.files.widget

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
import androidx.glance.layout.Box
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

private fun itemIcon(kind: String, label: String) = when (kind) {
	"link" -> "link_variant"
	"text" -> "text_box_outline"
	else -> Kind.of(label, "").icon
}

@Composable
private fun Tile(icon: String, size: Dp, fill: Color, tint: Color, action: androidx.glance.action.Action? = null) {
	val context = androidx.glance.LocalContext.current
	Box(GlanceModifier.size(size).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Rounded, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.48f, tint)
	}
}

/** the open shelf: 1×1 cookie add, 2×2 item grid, 4×1 row of items, 4×2 grid with names */
class ShelfWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Files)
			val shelf = app.repo.shelves.collectAsState().value.open.firstOrNull()
			val items = shelf?.items.orEmpty()
			val open = actionStartActivity(Widgets.open(context, MainActivity.TAB_SHELVES))
			val add = actionStartActivity(Widgets.open(context, MainActivity.TAB_SHELVES, add = true))
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = add, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("tray_arrow_down", 30.dp, colors.onAccent) }
				}
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(shelf?.name ?: "Shelf", colors.muted, "tray_full")
						Spacer(GlanceModifier.defaultWeight())
						WGlyph("plus", 20.dp, colors.accent, GlanceModifier.clickable(add))
					}
					Spacer(GlanceModifier.defaultWeight())
					for (row in items.take(4).chunked(2)) Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
						for ((index, item) in row.withIndex()) {
							if (index > 0) Spacer(GlanceModifier.width(6.dp))
							Tile(itemIcon(item.kind, item.label), 52.dp, if (item.kind == "link") colors.blue.copy(alpha = 0.2f) else colors.accentSoft, if (item.kind == "link") colors.blue else colors.accent)
						}
					}
					if (items.isEmpty()) WText("Empty", colors.muted, 13f)
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("tray_full", 48.dp, colors.accent, colors.onAccent, add)
						for (item in items.take(4)) {
							Spacer(GlanceModifier.width(8.dp))
							Tile(itemIcon(item.kind, item.label), 48.dp, colors.accentSoft, colors.accent)
						}
						if (items.isEmpty()) {
							Spacer(GlanceModifier.width(12.dp))
							WText(shelf?.name ?: "Shelf", colors.muted, 13f)
						}
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(shelf?.name ?: "Shelf", colors.muted, "tray_full")
						Spacer(GlanceModifier.defaultWeight())
						WGlyph("plus", 20.dp, colors.accent, GlanceModifier.clickable(add))
					}
					for (item in items.take(4)) Row(GlanceModifier.fillMaxWidth().padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
						Tile(itemIcon(item.kind, item.label), 30.dp, colors.accentSoft, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						WText(item.label, colors.fg, 13f)
					}
					if (items.isEmpty()) WText("Empty", colors.muted, 13f)
				}
			}
		}
	}
}

/** the downloads: 1×1 ring with count, 2×1 line, 2×2 speed + ring, 4×2 speed curve-less hero with the file */
class DownloadsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Files)
			val summary = app.repo.summary.collectAsState().value
			val open = actionStartActivity(Widgets.open(context, MainActivity.TAB_DOWNLOADS))
			val busy = summary.running > 0
			val speed = Format.speed(if (busy) summary.speed else 0.0)
			val ring = Pics.ring(context, listOf((if (busy) summary.fraction else 0f) to colors.accent), 60.dp, 7.dp, colors.track)
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Card, WShape.Round, onClick = open, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Image(ImageProvider(ring), null, GlanceModifier.size(60.dp))
						if (busy) WNumber("${summary.running}", 18f, colors.fg) else WGlyph("download_outline", 22.dp, colors.muted)
					}
				}
				WSize.S21 -> WSurface(colors, if (busy) WLook.Tone else WLook.Card, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(50.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(ring), null, GlanceModifier.size(50.dp))
							WGlyph("download", 20.dp, colors.accent)
						}
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(speed, colors.fg, 15f, bold = true)
							WText(if (busy) summary.name else "Nothing running", colors.muted, 12f)
						}
					}
				}
				WSize.S22 -> WSurface(colors, if (busy) WLook.Solid else WLook.Card, onClick = open, padding = 14.dp) {
					val fg = colors.content(if (busy) WLook.Solid else WLook.Card)
					WLabel("Downloads", fg.copy(alpha = 0.7f), "download_outline")
					Spacer(GlanceModifier.defaultWeight())
					if (busy) {
						WNumber(speed.substringBeforeLast(' '), 34f, fg)
						WText(speed.substringAfterLast(' ') + " · " + "${(summary.fraction * 100).toInt()} %", fg.copy(alpha = 0.75f), 12.5f)
						Image(ImageProvider(Pics.bar(context, summary.fraction, 140.dp, 6.dp, fg, fg.copy(alpha = 0.22f))), null, GlanceModifier.fillMaxWidth().height(6.dp))
					} else {
						WGlyph("check_circle", 30.dp, colors.green)
						WText("Nothing running", colors.muted, 12.5f)
					}
				}
				else -> WSurface(colors, WLook.Ink, onClick = open, padding = 16.dp) {
					val fg = colors.content(WLook.Ink)
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Downloads", colors.secondary(WLook.Ink), "download_outline")
						Spacer(GlanceModifier.defaultWeight())
						if (busy) WText("${summary.running} running", colors.secondary(WLook.Ink), 12f)
					}
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WNumber(speed, 30f, fg)
							WText(if (busy) summary.name else "Nothing running", colors.secondary(WLook.Ink), 12.5f)
							if (busy) WText(listOf("${(summary.fraction * 100).toInt()} %", Format.eta(summary.eta)).filter { it.isNotEmpty() }.joinToString(" · "), colors.secondary(WLook.Ink), 12f)
						}
						Box(GlanceModifier.size(64.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.ring(context, listOf((if (busy) summary.fraction else 0f) to colors.accent), 64.dp, 8.dp, fg.copy(alpha = 0.15f))), null, GlanceModifier.size(64.dp))
							WGlyph("download", 24.dp, colors.accent)
						}
					}
				}
			}
		}
	}
}

/** transfers: 2×1 the last, 4×1 device → device, 4×2 the last three */
class TransfersWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Files)
			val mine = app.repo.transfers.recent.collectAsState().value
			val views = app.repo.pcsViews.collectAsState().value
			val pcs = app.core.pcs.collectAsState().value
			val lines = Repo.recent(views, pcs.associate { it.id to it.name }, mine, 3)
			val open = actionStartActivity(Widgets.open(context, MainActivity.TAB_TRANSFERS))
			val last = lines.firstOrNull()
			fun icon(name: String) = if (name == "Phone") "cellphone" else if (name == "NAS") "nas" else "monitor"
			when (WSize.current) {
				WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("swap_horizontal", 24.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(last?.label ?: "Transfers", colors.fg, 13.5f, bold = true)
							WText(last?.let { "${it.from} → ${it.to}" } ?: "Nothing yet", if (last?.failed == true) colors.red else colors.muted, 12f)
						}
					}
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (last != null) {
							Tile(icon(last.from), 44.dp, colors.accentSoft, colors.accent)
							WGlyph("arrow_right", 20.dp, if (last.failed) colors.red else colors.muted, GlanceModifier.padding(horizontal = 6.dp))
							Tile(icon(last.to), 44.dp, colors.accentSoft, colors.accent)
							Spacer(GlanceModifier.width(12.dp))
							Column(GlanceModifier.defaultWeight()) {
								WText(last.label, colors.fg, 13.5f, bold = true)
								WText(Format.time(last.at), if (last.failed) colors.red else colors.muted, 12f)
							}
						} else WText("No transfers yet", colors.muted, 13f)
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					WLabel("Transfers", colors.muted, "swap_horizontal")
					for (line in lines) Row(GlanceModifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
						Tile(icon(line.to), 32.dp, if (line.failed) colors.red.copy(alpha = 0.2f) else colors.accentSoft, if (line.failed) colors.red else colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(line.label, colors.fg, 13f, bold = true)
							WText("${line.from} → ${line.to} · ${Format.time(line.at)}", if (line.failed) colors.red else colors.muted, 11.5f)
						}
					}
					if (lines.isEmpty()) WText("No transfers yet", colors.muted, 13f)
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
