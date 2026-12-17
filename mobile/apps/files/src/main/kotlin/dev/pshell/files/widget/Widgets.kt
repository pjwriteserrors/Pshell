package dev.pshell.files.widget

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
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
import androidx.glance.LocalSize
import androidx.glance.layout.ColumnScope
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
import androidx.glance.layout.fillMaxHeight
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
import dev.pshell.files.ui.labelName
import dev.pshell.files.ui.placeName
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

/** a ring with something in its middle */
@Composable
private fun RingBox(fraction: Float, tone: Color, track: Color, size: Dp, stroke: Dp, content: @Composable () -> Unit) {
	val context = androidx.glance.LocalContext.current
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.ring(context, listOf(fraction to tone), size, stroke, track)), null, GlanceModifier.size(size))
		content()
	}
}

/** a progress bar across the free width */
@Composable
private fun Bar(fraction: Float, color: Color, track: Color, modifier: GlanceModifier = GlanceModifier.fillMaxWidth()) {
	val context = androidx.glance.LocalContext.current
	Image(ImageProvider(Pics.bar(context, fraction, 200.dp, 8.dp, color, track)), null, modifier.height(8.dp), contentScale = androidx.glance.layout.ContentScale.FillBounds)
}

private fun itemFill(kind: String, colors: WColors) = if (kind == "link") colors.blue.copy(alpha = 0.2f) else colors.accentSoft
private fun itemTint(kind: String, colors: WColors) = if (kind == "link") colors.blue else colors.accent

/** the open shelf */
class ShelfWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Files)
			val shelf = app.repo.shelves.collectAsState().value.open.firstOrNull()
			val items = shelf?.items.orEmpty()
			val name = shelf?.name ?: tr("Shelf")
			val open = actionStartActivity(Widgets.open(context, MainActivity.TAB_SHELVES))
			val add = actionStartActivity(Widgets.open(context, MainActivity.TAB_SHELVES, add = true))
			val count = trn(items.size, "%d item", "%d items")
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = add, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("tray_arrow_down", 26.dp, colors.onAccent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Solid, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight().padding(start = 4.dp)) {
							WText(name, colors.onAccent, 14f, bold = true)
							WText(count, colors.onAccent.copy(alpha = 0.7f), 11.5f)
						}
						Tile("plus", 40.dp, colors.onAccent, colors.accent, add)
					}
				}
				WSize.S31, WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					val wide = WSize.current == WSize.S41
					val shown = items.take(if (wide) 4 else 2)
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("plus", 40.dp, colors.accent, colors.onAccent, add)
						for (item in shown) {
							Spacer(GlanceModifier.width(8.dp))
							Tile(itemIcon(item.kind, item.label), 40.dp, itemFill(item.kind, colors), itemTint(item.kind, colors))
						}
						Spacer(GlanceModifier.defaultWeight())
						if (items.size > shown.size) WText("+${items.size - shown.size}", colors.muted, 12.5f)
						else if (wide || items.isEmpty()) WText(name, colors.muted, 12.5f)
					}
				}
				WSize.S22, WSize.S32 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					val columns = if (WSize.current == WSize.S32) 3 else 2
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(if (columns == 3 && items.isNotEmpty()) "$name · ${items.size}" else name, colors.muted, "tray_full")
						Spacer(GlanceModifier.defaultWeight())
						if (items.isNotEmpty()) Tile("plus", 30.dp, colors.accent, colors.onAccent, add)
					}
					if (items.isEmpty()) EmptyShelf(colors, add)
					else Spacer(GlanceModifier.defaultWeight())
					val side = if (columns == 3) 48.dp else 46.dp
					for (row in items.take(columns * 2).chunked(columns)) Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
						for ((index, item) in row.withIndex()) {
							if (index > 0) Spacer(GlanceModifier.width(6.dp))
							Tile(itemIcon(item.kind, item.label), side, itemFill(item.kind, colors), itemTint(item.kind, colors))
						}
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(if (items.isNotEmpty()) "$name · ${items.size}" else name, colors.muted, "tray_full")
						Spacer(GlanceModifier.defaultWeight())
						if (items.isNotEmpty()) Tile("plus", 32.dp, colors.accent, colors.onAccent, add)
					}
					if (items.isEmpty()) EmptyShelf(colors, add)
					else Spacer(GlanceModifier.defaultWeight())
					val rows = if (WSize.current == WSize.S42) 2 else 4
					for (pair in items.take(rows * 2).chunked(2)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
						for ((index, item) in pair.withIndex()) {
							if (index > 0) Spacer(GlanceModifier.width(14.dp))
							Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
								Tile(itemIcon(item.kind, item.label), 32.dp, itemFill(item.kind, colors), itemTint(item.kind, colors))
								Spacer(GlanceModifier.width(8.dp))
								WText(item.label, colors.fg, 13f, bold = true)
							}
						}
						if (pair.size == 1) Spacer(GlanceModifier.defaultWeight())
					}
				}
			}
		}
	}
}

/** the downloads: the speed is the hero while something runs */
/** an empty shelf: the add button in the middle and one short line, filling the widget */
@Composable
private fun ColumnScope.EmptyShelf(colors: WColors, add: androidx.glance.action.Action) {
	Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
		Tile("plus", 48.dp, colors.accent, colors.onAccent, add)
		Spacer(GlanceModifier.height(8.dp))
		WText(tr("Shelf is empty"), colors.muted, 12.5f)
	}
}

class DownloadsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Files)
			val summary = app.repo.summary.collectAsState().value
			val open = actionStartActivity(Widgets.open(context, MainActivity.TAB_DOWNLOADS))
			val busy = summary.running > 0
			val speed = Format.speed(if (busy) summary.speed else 0.0)
			val value = speed.substringBeforeLast(' ')
			val unit = speed.substringAfterLast(' ', "")
			val fraction = if (busy) summary.fraction else 0f
			val percent = "${(fraction * 100).toInt()} %"
			val eta = Format.eta(summary.eta)
			val running = trn(summary.running, "%d running", "%d running")
			val look = if (busy) WLook.Solid else WLook.Card
			val fg = colors.content(look)
			val soft = colors.secondary(look)
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Card, onClick = open, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						RingBox(fraction, colors.accent, colors.track, 46.dp, 5.dp) {
							if (busy) WNumber("${summary.running}", 16f, colors.fg) else WGlyph("download_outline", 20.dp, colors.muted)
						}
					}
				}
				WSize.S21 -> WSurface(colors, if (busy) WLook.Tone else WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingBox(fraction, colors.accent, colors.track, 44.dp, 5.dp) { WGlyph("download", 18.dp, colors.accent) }
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(if (busy) speed else tr("Idle"), colors.fg, 14f, bold = true)
							WText(if (busy) running else tr("Downloads"), colors.muted, 11.5f)
						}
					}
				}
				WSize.S31 -> WSurface(colors, look, onClick = open, padding = 14.dp) {
					Spacer(GlanceModifier.defaultWeight())
					if (busy) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
							WNumber(value, 24f, fg)
							Spacer(GlanceModifier.width(4.dp))
							WText(unit, soft, 12f)
							Spacer(GlanceModifier.defaultWeight())
							WText(percent, soft, 12f)
						}
						Spacer(GlanceModifier.height(6.dp))
						Bar(fraction, fg, fg.copy(alpha = 0.2f))
					} else Row(verticalAlignment = Alignment.CenterVertically) {
						WGlyph("check_circle", 24.dp, colors.green)
						Spacer(GlanceModifier.width(8.dp))
						WText(tr("No downloads"), colors.fg, 14f, bold = true)
					}
					Spacer(GlanceModifier.defaultWeight())
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("download", 40.dp, colors.accentSoft, colors.accent)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WText(if (busy) summary.name else tr("No downloads"), colors.fg, 13.5f, bold = true, modifier = GlanceModifier.defaultWeight())
								if (busy) WText(percent, colors.muted, 12f)
							}
							Spacer(GlanceModifier.height(5.dp))
							Bar(fraction, colors.accent, colors.track)
						}
						if (busy) {
							Spacer(GlanceModifier.width(12.dp))
							Column(horizontalAlignment = Alignment.End) {
								WNumber(value, 22f, colors.fg)
								WText(unit, colors.muted, 10.5f)
							}
						}
					}
				}
				WSize.S22, WSize.S32 -> WSurface(colors, look, onClick = open) {
					val wide = WSize.current == WSize.S32
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(tr("Downloads"), soft, "download_outline")
						Spacer(GlanceModifier.defaultWeight())
						if (wide && busy) WText(running, soft, 11.5f)
					}
					Spacer(GlanceModifier.defaultWeight())
					if (busy) {
						Row(verticalAlignment = Alignment.Bottom) {
							WNumber(value, if (wide) 46f else 40f, fg)
							Spacer(GlanceModifier.width(4.dp))
							WText(unit, soft, 12.5f)
						}
						WText(if (wide) listOf(summary.name, eta).filter { it.isNotEmpty() }.joinToString(" · ") else listOf(percent, eta).filter { it.isNotEmpty() }.joinToString(" · "), soft, 12f)
						Spacer(GlanceModifier.height(8.dp))
						Bar(fraction, fg, fg.copy(alpha = 0.2f))
					} else {
						WGlyph("check_circle", 34.dp, colors.green)
						Spacer(GlanceModifier.height(6.dp))
						WText(tr("No downloads"), colors.fg, 14f, bold = true)
						WText(tr("All done"), colors.muted, 12f)
						Spacer(GlanceModifier.defaultWeight())
					}
				}
				else -> WSurface(colors, WLook.Ink, onClick = open, padding = 16.dp) {
					val ink = colors.content(WLook.Ink)
					val inkSoft = colors.secondary(WLook.Ink)
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
							WLabel(if (busy) tr("Downloads · %s", running) else tr("Downloads"), inkSoft, "download_outline")
							Spacer(GlanceModifier.defaultWeight())
							if (busy) {
								Row(verticalAlignment = Alignment.Bottom) {
									WNumber(value, 44f, ink)
									Spacer(GlanceModifier.width(4.dp))
									WText(unit, inkSoft, 13f)
								}
								WText(summary.name, inkSoft, 12.5f)
								WText(listOf(percent, eta.let { if (it.isNotEmpty()) tr("%s left", it) else "" }).filter { it.isNotEmpty() }.joinToString(" · "), inkSoft, 12f)
							} else {
								WGlyph("check_circle", 34.dp, colors.green)
								Spacer(GlanceModifier.height(8.dp))
								WText(tr("No downloads"), ink, 18f, bold = true)
								WText(tr("All done"), inkSoft, 12.5f)
								Spacer(GlanceModifier.defaultWeight())
							}
						}
						// the ring only while something runs, and only where there is room for it beside the text
						if (busy && LocalSize.current.width >= 260.dp) {
							Spacer(GlanceModifier.width(16.dp))
							RingBox(fraction, colors.accent, ink.copy(alpha = 0.14f), 96.dp, 10.dp) { WGlyph("download", 30.dp, colors.accent) }
						}
					}
				}
			}
		}
	}
}

/** transfers: which device sent what to which */
class TransfersWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Files)
			val mine = app.repo.transfers.recent.collectAsState().value
			val views = app.repo.pcsViews.collectAsState().value
			val pcs = app.core.pcs.collectAsState().value
			val lines = Repo.recent(views, pcs.associate { it.id to it.name }, mine, 5)
			val open = actionStartActivity(Widgets.open(context, MainActivity.TAB_TRANSFERS))
			val last = lines.firstOrNull()
			fun icon(name: String) = if (name == "Phone") "cellphone" else if (name == "NAS") "nas" else "monitor"
			@Composable fun Devices(size: Dp) {
				if (last == null) return
				Tile(icon(last.from), size, colors.accentSoft, colors.accent)
				WGlyph("arrow_right", 16.dp, if (last.failed) colors.red else colors.muted, GlanceModifier.padding(horizontal = 4.dp))
				Tile(icon(last.to), size, if (last.failed) colors.red.copy(alpha = 0.2f) else colors.accentSoft, if (last.failed) colors.red else colors.accent)
			}
			@Composable fun Line(line: dev.pshell.files.data.Line, wide: Boolean) {
				Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
					Tile(icon(line.to), 32.dp, if (line.failed) colors.red.copy(alpha = 0.2f) else colors.accentSoft, if (line.failed) colors.red else colors.accent)
					Spacer(GlanceModifier.width(10.dp))
					if (wide) {
						WText(labelName(line.label), colors.fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
						WText("${placeName(line.from)} → ${placeName(line.to)} · " + if (line.failed) tr("failed") else Format.time(line.at), if (line.failed) colors.red else colors.muted, 11.5f)
					} else Column(GlanceModifier.defaultWeight()) {
						WText(labelName(line.label), colors.fg, 13f, bold = true)
						WText("${placeName(line.from)} → ${placeName(line.to)}" + if (line.failed) " · " + tr("failed") else "", if (line.failed) colors.red else colors.muted, 11.5f)
					}
				}
			}
			when (WSize.current) {
				WSize.S11, WSize.S12, WSize.S21 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("swap_horizontal", 40.dp, colors.accentSoft, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(last?.label?.let(::labelName) ?: tr("Transfers"), colors.fg, 13.5f, bold = true)
							WText(last?.let { "${placeName(it.from)} → ${placeName(it.to)}" } ?: tr("Nothing yet"), if (last?.failed == true) colors.red else colors.muted, 11.5f)
						}
					}
				}
				WSize.S31, WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (last == null) WText(tr("No transfers yet"), colors.muted, 13f)
						else {
							val roomy = LocalSize.current.width >= 300.dp
							Devices(if (roomy) 36.dp else 30.dp)
							Spacer(GlanceModifier.width(10.dp))
							Column(GlanceModifier.defaultWeight()) {
								WText(labelName(last.label), colors.fg, 13.5f, bold = true)
								WText(if (roomy) "${placeName(last.from)} → ${placeName(last.to)} · ${Format.time(last.at)}" else Format.time(last.at), if (last.failed) colors.red else colors.muted, 11.5f)
							}
							Spacer(GlanceModifier.width(8.dp))
							WText(if (last.failed) tr("Failed") else tr("Done"), if (last.failed) colors.red else colors.green, 12f, bold = true)
						}
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = open) {
					WLabel(tr("Transfers"), colors.muted, "swap_horizontal")
					Spacer(GlanceModifier.defaultWeight())
					if (last == null) WText(tr("Nothing yet"), colors.muted, 13f)
					else {
						Row(verticalAlignment = Alignment.CenterVertically) { Devices(36.dp) }
						Spacer(GlanceModifier.height(8.dp))
						WText(labelName(last.label), colors.fg, 13.5f, bold = true)
						WText(if (last.failed) tr("failed") else Format.time(last.at), if (last.failed) colors.red else colors.muted, 11.5f)
					}
				}
				else -> {
					val wide = WSize.current != WSize.S32
					val rows = when (WSize.current) { WSize.S32 -> 2; WSize.S43 -> 5; WSize.S44 -> 5; else -> 3 }
					WSurface(colors, WLook.Card, onClick = open, padding = if (wide) 16.dp else 14.dp) {
						WLabel(tr("Transfers"), colors.muted, "swap_horizontal")
						Spacer(GlanceModifier.defaultWeight())
						if (lines.isEmpty()) WText(tr("No transfers yet"), colors.muted, 13f)
						for (line in lines.take(rows)) Line(line, wide)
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
