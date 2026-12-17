package dev.pshell.nas.widget

import dev.pshell.lib.ui.trn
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
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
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
import androidx.glance.LocalContext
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
import androidx.glance.layout.ContentScale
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
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.nas.App
import dev.pshell.nas.MainActivity
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Kinds
import dev.pshell.nas.data.UploadJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The home screen widgets (mockup screen 8): a year ago, the upload, the
 * NAS's disk, recent files. They draw the app's cache and are drawn again
 * when it changes; the background job refreshes it every half hour.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(YearAgoWidget(), UploadWidget(), StorageWidget(), RecentWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, key: String, configure: Intent.() -> Unit = {}): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-nas://$key"))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)
}

/** Every half hour: the disk, recent files, a year ago; then the widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(60_000) {
			app.repo.refreshStatus()
			app.repo.refreshFiles()
			app.repo.refreshYearAgo()
			runCatching { app.progress.pull() }
		}
		app.uploads.tidy()
		Widgets.update(app)
		return Result.success()
	}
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

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

/** `.w` */
@Composable
private fun Surface(palette: Palette, modifier: GlanceModifier = GlanceModifier, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize().background(provider(palette.surface.copy(alpha = palette.widgetAlpha))).cornerRadius(26.dp).padding(14.dp)) { content() }
}

/** `.w .wt` */
@Composable
private fun Title(palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(LocalContext.current, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

/** a ring with something in its middle */
@Composable
private fun RingBox(context: Context, fraction: Float, tone: Color, track: Color, size: Dp, stroke: Dp, content: @Composable () -> Unit) {
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.ring(context, listOf(fraction to tone), size, stroke, track)), null, GlanceModifier.size(size))
		content()
	}
}

/** an icon on a soft accent tile */
@Composable
private fun Tile(context: Context, icon: String, colors: WColors, size: Dp = 40.dp) {
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Rounded, size, colors.accentSoft)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.52f, colors.accent)
	}
}

/** a progress bar across the free width of a row or column */
@Composable
private fun Bar(context: Context, fraction: Float, color: Color, track: Color, modifier: GlanceModifier = GlanceModifier.fillMaxWidth()) {
	Image(ImageProvider(Pics.bar(context, fraction, 200.dp, 8.dp, color, track)), null, modifier.height(8.dp), contentScale = ContentScale.FillBounds)
}

// ── a year ago: the day's photo fills every size ───────────────────────────────
class YearAgoWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val memory = app.repo.yearAgo.collectAsState().value
			val cover = app.repo.cache.file("yearago.img").takeIf { memory != null && it.exists() }
			val bitmap = cover?.let { file ->
				val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
				BitmapFactory.decodeFile(file.path, bounds)
				val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 700).coerceAtLeast(1)
				BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
			}
			val open = actionStartActivity(Widgets.open(context, "year-ago") { putExtra(MainActivity.EXTRA_YEAR_AGO, true) })
			val look = if (bitmap != null) WLook.Art else WLook.Ink
			val fg = colors.content(look)
			val soft = fg.copy(alpha = 0.85f)
			val place = memory?.place.orEmpty()
			val count = memory?.photos?.size ?: 0
			val year = memory?.day?.year?.toString().orEmpty()
			val date = memory?.day?.let { "${it.dayOfMonth} ${it.month.getDisplayName(java.time.format.TextStyle.SHORT, dev.pshell.lib.ui.Lang.locale)} ${it.year}" }.orEmpty()
			val title = if (memory != null) tr("A year ago") else tr("No memories today")
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, look, art = bitmap, onClick = open, padding = 8.dp) {
					Spacer(GlanceModifier.defaultWeight())
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
						if (memory != null) WText(year, fg, 12f, bold = true) else WGlyph("image_multiple_outline", 22.dp, colors.accent)
					}
				}
				WSize.S21, WSize.S31 -> WSurface(colors, look, art = bitmap, onClick = open, padding = 12.dp) {
					Spacer(GlanceModifier.defaultWeight())
					WText(title, fg, 13.5f, bold = true)
					if (place.isNotEmpty()) WText(place, soft, 11.5f)
				}
				WSize.S22 -> WSurface(colors, look, art = bitmap, onClick = open) {
					if (year.isNotEmpty()) WLabel(year, soft, "history")
					Spacer(GlanceModifier.defaultWeight())
					WText(title, fg, 16f, bold = true, maxLines = 2)
					WText(listOf(place, if (count > 0) "$count" else "").filter { it.isNotEmpty() }.joinToString(" · "), soft, 12f)
				}
				WSize.S32 -> WSurface(colors, look, art = bitmap, onClick = open) {
					if (date.isNotEmpty()) WLabel(date, soft, "history")
					Spacer(GlanceModifier.defaultWeight())
					WText(title, fg, 19f, bold = true)
					WText(listOf(place, if (count > 0) Format.count(count, "photo") else "").filter { it.isNotEmpty() }.joinToString(" · "), soft, 12.5f)
				}
				else -> {
					val big = WSize.current == WSize.S43 || WSize.current == WSize.S44
					WSurface(colors, look, art = bitmap, onClick = open, padding = if (big) 18.dp else 16.dp) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							if (date.isNotEmpty()) WLabel(date, soft, "history")
							Spacer(GlanceModifier.defaultWeight())
							if (count > 0) WText(Format.count(count, "photo"), fg, 12f, bold = true)
						}
						Spacer(GlanceModifier.defaultWeight())
						WText(title, fg, if (big) 26f else 22f, bold = true)
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WText(place, soft, 13f, modifier = GlanceModifier.defaultWeight())
							if (big) Box(GlanceModifier.size(42.dp), contentAlignment = Alignment.Center) {
								Image(ImageProvider(Pics.shape(context, WShape.Rounded, 42.dp, Color.White)), null, GlanceModifier.size(42.dp))
								WGlyph("image_multiple_outline", 22.dp, Color(0xFF112233))
							}
						}
					}
				}
			}
		}
	}
}

// ── the upload ───────────────────────────────────────────────────────────
class UploadWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val jobs = app.uploads.jobs.collectAsState().value
			val running = jobs.filter { it.waiting }
			val open = actionStartActivity(Widgets.open(context, "activity") { putExtra(MainActivity.EXTRA_TAB, "activity") })
			val busy = running.isNotEmpty()
			val done = running.sumOf { it.doneCount }
			val total = running.sumOf { it.items.size }
			val fraction = if (busy) running.sumOf { it.sent }.toFloat() / running.sumOf { it.total }.coerceAtLeast(1) else 1f
			val last = jobs.filter { it.complete }.maxByOrNull { it.finished }
			val what = if (running.size == 1) running[0].title else tr("files")
			val tone = if (busy) colors.accent else colors.green
			val icon = if (busy) "cloud_upload_outline" else "check"
			val lastLine = last?.let { "${it.title} · ${Format.day(it.finished / 1000.0)}" } ?: tr("Nothing new")
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Card, onClick = open, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						RingBox(context, fraction, tone, colors.track, 46.dp, 5.dp) { WGlyph(icon, 20.dp, tone) }
					}
				}
				WSize.S21 -> WSurface(colors, if (busy) WLook.Tone else WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingBox(context, fraction, tone, colors.track, 44.dp, 5.dp) { WGlyph(icon, 18.dp, tone) }
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(if (busy) tr("%1\$d of %2\$d", done, total) else tr("All saved"), colors.fg, 14f, bold = true)
							WText(if (busy) what else last?.let { Format.day(it.finished / 1000.0) } ?: "NAS", colors.muted, 11.5f)
						}
					}
				}
				WSize.S31, WSize.S41 -> WSurface(colors, if (busy) WLook.Tone else WLook.Card, onClick = open, padding = 10.dp) {
					val wide = WSize.current == WSize.S41
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingBox(context, fraction, tone, colors.track, 46.dp, 5.dp) { WGlyph(icon, 20.dp, tone) }
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(if (busy) tr("Uploading") else if (wide) tr("All saved on the NAS") else tr("All saved"), colors.fg, 14.5f, bold = true)
							// narrow: only the day, never a cut-off title
							WText(if (busy) (if (wide) tr("%1\$d of %2\$d %3\$s", done, total, what) else tr("%1\$d of %2\$d", done, total)) else if (wide) lastLine else last?.let { Format.day(it.finished / 1000.0) } ?: tr("Nothing new"), colors.muted, 12f)
						}
						if (busy) WNumber("${(fraction * 100).toInt()}%", 22f, colors.accent)
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open) {
					WLabel(if (busy) tr("Uploading") else tr("Uploads"), colors.muted, "cloud_upload_outline")
					Spacer(GlanceModifier.defaultWeight())
					if (busy) {
						Row(verticalAlignment = Alignment.Bottom) {
							WNumber("$done", 44f, colors.fg)
							Spacer(GlanceModifier.width(4.dp))
							WText(tr("of %d", total), colors.muted, 12.5f)
						}
						WText(what, colors.muted, 12f)
						Spacer(GlanceModifier.height(8.dp))
						Bar(context, fraction, colors.accent, colors.track)
					} else {
						WGlyph("check_circle", 36.dp, colors.green)
						Spacer(GlanceModifier.height(6.dp))
						WText(tr("All saved"), colors.fg, 15f, bold = true)
						WText(last?.let { Format.day(it.finished / 1000.0) } ?: "NAS", colors.muted, 12f)
					}
				}
			}
		}
	}
}

// ── the disk (and the backups in the big sizes) ─────────────────────────────
class StorageWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val disk = app.repo.status.collectAsState().value?.disk
			val backups = app.repo.backups.collectAsState().value
			val open = actionStartActivity(Widgets.open(context, "storage") { putExtra(MainActivity.EXTRA_TAB, "storage") })
			val known = disk != null && disk.total > 0
			val fraction = if (known) disk!!.fraction else 0f
			val tone = if (fraction > 0.9f) colors.red else if (fraction > 0.8f) colors.amber else colors.accent
			val number = if (known) "${(fraction * 100).toInt()}" else "–"
			val free = if (known) tr("%s free", Format.size(disk!!.free)) else "NAS"
			val now = System.currentTimeMillis() / 1000.0
			fun stale(b: dev.pshell.nas.data.Backup) = !b.ok || now - b.last > 7 * 86400
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Card, onClick = open, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						RingBox(context, fraction, tone, colors.track, 48.dp, 5.dp) { WText(number, colors.fg, 12f, bold = true) }
					}
				}
				WSize.S21 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingBox(context, fraction, tone, colors.track, 44.dp, 5.dp) { WGlyph("harddisk", 17.dp, tone) }
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WNumber("$number%", 22f, colors.fg)
							WText(free, colors.muted, 11.5f)
						}
					}
				}
				WSize.S31 -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
						WNumber("$number%", 24f, colors.fg)
						Spacer(GlanceModifier.defaultWeight())
						WText(free, colors.muted, 12f)
					}
					Spacer(GlanceModifier.height(6.dp))
					Bar(context, fraction, tone, colors.track)
					Spacer(GlanceModifier.defaultWeight())
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile(context, "nas", colors)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WText("NAS", colors.fg, 14f, bold = true)
								Spacer(GlanceModifier.defaultWeight())
								if (known) WText(tr("%1\$s of %2\$s", Format.size(disk!!.used), Format.size(disk.total)), colors.muted, 12f)
							}
							Spacer(GlanceModifier.height(6.dp))
							Bar(context, fraction, tone, colors.track)
						}
						Spacer(GlanceModifier.width(12.dp))
						WNumber("$number%", 22f, colors.fg)
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = open) {
					WLabel("NAS", colors.muted, "harddisk")
					Spacer(GlanceModifier.defaultWeight())
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
						RingBox(context, fraction, tone, colors.track, 76.dp, 8.dp) { WNumber("$number%", 18f, colors.fg) }
					}
					Spacer(GlanceModifier.defaultWeight())
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) { WText(free, colors.muted, 12f) }
				}
				WSize.S32 -> WSurface(colors, WLook.Card, onClick = open) {
					WLabel("NAS", colors.muted, "harddisk")
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
						WNumber("$number%", 44f, colors.fg)
						Spacer(GlanceModifier.width(6.dp))
						WText(tr("used"), colors.muted, 12f)
					}
					WText(free, colors.muted, 12f)
					Spacer(GlanceModifier.height(8.dp))
					Bar(context, fraction, tone, colors.track)
					if (backups.isNotEmpty()) {
						Spacer(GlanceModifier.height(8.dp))
						val old = backups.count(::stale)
						WText(if (old == 0) tr("%d backups OK", backups.size) else trn(old, "%d backup old", "%d backups old"), if (old == 0) colors.green else colors.amber, 12f, bold = true)
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 16.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingBox(context, fraction, tone, colors.track, 104.dp, 10.dp) {
							Column(horizontalAlignment = Alignment.CenterHorizontally) {
								WNumber("$number%", 22f, colors.fg)
								WText(free, colors.muted, 10.5f)
							}
						}
						Spacer(GlanceModifier.width(16.dp))
						Column(GlanceModifier.defaultWeight()) {
							WLabel(tr("Backups"), colors.muted, "backup_restore")
							Spacer(GlanceModifier.height(6.dp))
							if (backups.isEmpty()) WText(tr("None yet"), colors.muted, 12.5f)
							for (backup in backups.take(if (WSize.current == WSize.S42) 3 else 6)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
								Image(ImageProvider(Pics.shape(context, WShape.Round, 8.dp, if (stale(backup)) colors.amber else colors.green)), null, GlanceModifier.size(8.dp))
								Spacer(GlanceModifier.width(8.dp))
								WText(backup.host, colors.fg, 12.5f, bold = true, modifier = GlanceModifier.defaultWeight())
								WText(if (backup.last > 0) Format.day(backup.last) else tr("never"), if (stale(backup)) colors.amber else colors.muted, 11.5f)
							}
						}
					}
				}
			}
		}
	}
}

// ── recent files ───────────────────────────────────────────────────────────
class RecentWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val recent = app.repo.recent.collectAsState().value
			val files = actionStartActivity(Widgets.open(context, "files") { putExtra(MainActivity.EXTRA_TAB, "files") })
			val first = recent.firstOrNull()
			fun openOf(entry: Entry) = actionStartActivity(Widgets.open(context, "open/${entry.path.hashCode()}") { putExtra(MainActivity.EXTRA_OPEN, entry.path) })
			when (WSize.current) {
				WSize.S11, WSize.S12, WSize.S21, WSize.S31 -> WSurface(colors, WLook.Card, onClick = first?.let(::openOf) ?: files, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile(context, first?.let { Kinds.icon(it.type) } ?: "history", colors)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.name ?: tr("Nothing yet"), colors.fg, 13.5f, bold = true)
							if (first != null) WText(Format.day(first.mtime), colors.muted, 11.5f)
						}
					}
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = files, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (recent.isEmpty()) WText(tr("Nothing yet"), colors.muted, 13f)
						for ((index, entry) in recent.take(2).withIndex()) {
							if (index > 0) Spacer(GlanceModifier.width(12.dp))
							Row(GlanceModifier.defaultWeight().clickable(openOf(entry)), verticalAlignment = Alignment.CenterVertically) {
								Tile(context, Kinds.icon(entry.type), colors)
								Spacer(GlanceModifier.width(8.dp))
								Column(GlanceModifier.defaultWeight()) {
									WText(entry.name, colors.fg, 13f, bold = true)
									WText(sub(app, entry), colors.muted, 11.5f)
								}
							}
						}
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = first?.let(::openOf) ?: files) {
					WLabel(tr("Recent"), colors.muted, "history")
					Spacer(GlanceModifier.defaultWeight())
					if (first != null) {
						Tile(context, Kinds.icon(first.type), colors)
						Spacer(GlanceModifier.height(8.dp))
						WText(first.name, colors.fg, 13.5f, bold = true, maxLines = 2)
						WText(Format.day(first.mtime), colors.muted, 12f)
					} else WText(tr("Nothing yet"), colors.muted, 13f)
				}
				else -> {
					val rows = when (WSize.current) { WSize.S43 -> 5; WSize.S44 -> 7; else -> 3 }
					WSurface(colors, WLook.Card, onClick = files, padding = if (WSize.current == WSize.S32) 14.dp else 16.dp) {
						WLabel(if (WSize.current == WSize.S32) tr("Recent") else tr("Recent files"), colors.muted, "history")
						Spacer(GlanceModifier.defaultWeight())
						if (recent.isEmpty()) WText(tr("Nothing yet"), colors.muted, 13f)
						for (entry in recent.take(rows)) Line(context, colors, app, entry)
					}
				}
			}
		}
	}

	private fun sub(app: App, entry: Entry): String {
		val seen = app.repo.seen(entry)
		return if (entry.type == "video" && seen != null && seen.fraction in 0.01..0.97) Format.percent(seen.fraction) else Format.day(entry.mtime)
	}

	@Composable
	private fun Line(context: Context, colors: WColors, app: App, entry: Entry) {
		val seen = app.repo.seen(entry)
		val progress = if (entry.type == "video" && seen != null && seen.fraction in 0.01..0.97) seen.fraction.toFloat() else null
		val open = actionStartActivity(Widgets.open(context, "open/${entry.path.hashCode()}") { putExtra(MainActivity.EXTRA_OPEN, entry.path) })
		Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(open), verticalAlignment = Alignment.CenterVertically) {
			if (progress != null) RingBox(context, progress, colors.accent, colors.track, 32.dp, 3.dp) { WGlyph(Kinds.icon(entry.type), 15.dp, colors.accent) }
			else Tile(context, Kinds.icon(entry.type), colors, 32.dp)
			Spacer(GlanceModifier.width(10.dp))
			WText(entry.name, colors.fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
			WText(if (progress != null) Format.percent(progress.toDouble()) else Format.day(entry.mtime), if (progress != null) colors.accent else colors.muted, 11.5f)
		}
	}
}

class YearAgoWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = YearAgoWidget()
}

class UploadWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = UploadWidget()
}

class StorageWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = StorageWidget()
}

class RecentWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = RecentWidget()
}
