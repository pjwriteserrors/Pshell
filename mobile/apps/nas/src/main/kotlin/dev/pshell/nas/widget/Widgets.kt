package dev.pshell.nas.widget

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
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(14.dp)) { content() }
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

// ── a year ago: the day's photo full-bleed, 1×1 round to 4×4 ────────────────
class YearAgoWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S42, WSize.S44)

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
				val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 600).coerceAtLeast(1)
				BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
			}
			val open = actionStartActivity(Widgets.open(context, "year-ago") { putExtra(MainActivity.EXTRA_YEAR_AGO, true) })
			val white = Color.White
			val place = memory?.place.orEmpty()
			val count = memory?.photos?.size ?: 0
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, if (bitmap != null) WLook.Art else WLook.Tone, WShape.Round, art = bitmap, onClick = open, padding = 0.dp) {
					if (bitmap == null) Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("image_multiple_outline", 26.dp, colors.accent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = open, padding = 6.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(56.dp)) {
							if (bitmap != null) Image(ImageProvider(round(bitmap)), null, GlanceModifier.size(56.dp))
							else WGlyph("image_multiple_outline", 26.dp, colors.accent)
						}
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText("A year ago", colors.fg, 14f, bold = true)
							WText(place.ifEmpty { if (count > 0) "$count photos" else "Nothing" }, colors.muted, 12f)
						}
					}
				}
				else -> WSurface(colors, if (bitmap != null) WLook.Art else WLook.Ink, art = bitmap, onClick = open, padding = 16.dp) {
					val big = WSize.current == WSize.S44
					Spacer(GlanceModifier.defaultWeight())
					if (big) WLabel(memory?.day?.year?.toString().orEmpty(), white.copy(alpha = 0.75f), "history")
					WText("A year ago", white, if (big) 24f else 17f, bold = true)
					WText(listOf(place, if (count > 0) "$count photos" else "").filter { it.isNotEmpty() }.joinToString(" · "), white.copy(alpha = 0.85f), 12.5f)
				}
			}
		}
	}

	/** the photo as a circle */
	private fun round(bitmap: android.graphics.Bitmap): android.graphics.Bitmap {
		val side = minOf(bitmap.width, bitmap.height)
		val out = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = android.graphics.BitmapShader(bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
				setLocalMatrix(android.graphics.Matrix().apply { postTranslate(-(bitmap.width - side) / 2f, -(bitmap.height - side) / 2f) })
			}
		}
		Canvas(out).drawCircle(side / 2f, side / 2f, side / 2f, paint)
		return out
	}
}

// ── the upload: 1×1 ring, 2×1 line, 2×2 count + bar, 4×1 strip ───────────────
class UploadWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val jobs = app.uploads.jobs.collectAsState().value
			val running = jobs.filter { it.waiting }
			val open = actionStartActivity(Widgets.open(context, "activity") { putExtra(MainActivity.EXTRA_TAB, "activity") })
			val busy = running.isNotEmpty()
			val done = running.sumOf { it.doneCount }
			val fraction = if (busy) running.sumOf { it.sent }.toFloat() / running.sumOf { it.total }.coerceAtLeast(1) else 1f
			val last = jobs.filter { it.complete }.maxByOrNull { it.finished }
			val line = if (busy) "$done of ${things(running)}" else last?.let { "${it.title} · ${Format.day(it.finished / 1000.0)}" } ?: "All saved"
			val ring = Pics.ring(context, listOf(fraction to if (busy) colors.accent else colors.green), 60.dp, 7.dp, colors.track)
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Card, WShape.Round, onClick = open, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Image(ImageProvider(ring), null, GlanceModifier.size(60.dp))
						WGlyph(if (busy) "cloud_upload_outline" else "check", 24.dp, if (busy) colors.accent else colors.green)
					}
				}
				WSize.S21 -> WSurface(colors, if (busy) WLook.Tone else WLook.Card, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(52.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(ring), null, GlanceModifier.size(52.dp))
							WGlyph(if (busy) "cloud_upload_outline" else "check", 22.dp, if (busy) colors.accent else colors.green)
						}
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(if (busy) "Uploading" else "All saved", colors.fg, 14f, bold = true)
							WText(line, colors.muted, 12f)
						}
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					WLabel(if (busy) "Uploading" else "Uploads", colors.muted, "cloud_upload_outline")
					Spacer(GlanceModifier.defaultWeight())
					if (busy) {
						WNumber("$done", 40f, colors.fg)
						WText("of ${things(running)}", colors.muted, 12.5f)
						Image(ImageProvider(Pics.bar(context, fraction, 140.dp, 6.dp, colors.accent, colors.track)), null, GlanceModifier.fillMaxWidth().height(6.dp).padding(top = 0.dp))
					} else {
						WGlyph("check_circle", 34.dp, colors.green)
						WText("All saved", colors.fg, 15f, bold = true)
						WText(last?.let { Format.day(it.finished / 1000.0) }.orEmpty(), colors.muted, 12f)
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(52.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(ring), null, GlanceModifier.size(52.dp))
							WGlyph(if (busy) "cloud_upload_outline" else "check", 22.dp, if (busy) colors.accent else colors.green)
						}
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(if (busy) "Uploading to the NAS" else "All saved on the NAS", colors.fg, 14.5f, bold = true)
							WText(line, colors.muted, 12.5f)
						}
						if (busy) WNumber("${(fraction * 100).toInt()}%", 20f, colors.accent)
					}
				}
			}
		}
	}

	/** "14 photos" for one job, "20 files" for several */
	private fun things(jobs: List<UploadJob>) = if (jobs.size == 1) jobs[0].title else Format.count(jobs.sumOf { it.items.size }, "file")
}

// ── the disk: 1×1 ring, 2×1 line, 2×2 percent + ring ──────────────────────────
class StorageWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val disk = app.repo.status.collectAsState().value?.disk
			val open = actionStartActivity(Widgets.open(context, "storage") { putExtra(MainActivity.EXTRA_TAB, "storage") })
			val known = disk != null && disk.total > 0
			val fraction = if (known) disk!!.fraction else 0f
			val tone = if (fraction > 0.9f) colors.red else if (fraction > 0.8f) colors.amber else colors.accent
			val percent = if (known) Format.percent(fraction.toDouble()) else "–"
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Card, WShape.Round, onClick = open, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Image(ImageProvider(Pics.ring(context, listOf(fraction to tone), 62.dp, 7.dp, colors.track)), null, GlanceModifier.size(62.dp))
						WText(percent, colors.fg, 12f, bold = true)
					}
				}
				WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(52.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.ring(context, listOf(fraction to tone), 52.dp, 6.dp, colors.track)), null, GlanceModifier.size(52.dp))
							WGlyph("harddisk", 20.dp, tone)
						}
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(percent, colors.fg, 15f, bold = true)
							WText(if (known) "${Format.size(disk!!.free)} free" else "NAS", colors.muted, 12f)
						}
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					WLabel("NAS", colors.muted, "harddisk")
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WNumber(percent, 30f, colors.fg)
							WText(if (known) "${Format.size(disk!!.free)} free" else "", colors.muted, 12f)
						}
						Image(ImageProvider(Pics.ring(context, listOf(fraction to tone), 54.dp, 8.dp, colors.track)), null, GlanceModifier.size(54.dp))
					}
				}
			}
		}
	}
}

// ── recent files: 2×2 newest, 4×2 list, 4×4 longer list ──────────────────────
class RecentWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S22, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Nas)
			val recent = app.repo.recent.collectAsState().value
			val size = androidx.glance.LocalSize.current
			val files = actionStartActivity(Widgets.open(context, "files") { putExtra(MainActivity.EXTRA_TAB, "files") })
			when (WSize.current) {
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = files, padding = 14.dp) {
					WLabel("Recent", colors.muted, "history")
					Spacer(GlanceModifier.defaultWeight())
					val first = recent.firstOrNull()
					if (first != null) {
						Box(GlanceModifier.size(44.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.shape(context, WShape.Rounded, 44.dp, colors.accentSoft)), null, GlanceModifier.size(44.dp))
							WGlyph(Kinds.icon(first.type), 22.dp, colors.accent)
						}
						WText(first.name, colors.fg, 13.5f, bold = true, maxLines = 2, modifier = GlanceModifier.padding(top = 8.dp))
						WText(Format.day(first.mtime), colors.muted, 12f)
					} else WText("Nothing yet", colors.muted, 13f)
				}
				else -> WSurface(colors, WLook.Card, onClick = files, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Recent files", colors.muted, "history")
					}
					val rows = ((size.height.value - 44f) / 40f).toInt().coerceIn(1, 8)
					for (entry in recent.take(rows)) Line(context, colors, app, entry)
				}
			}
		}
	}

	@Composable
	private fun Line(context: Context, colors: WColors, app: App, entry: Entry) {
		val seen = app.repo.seen(entry)
		val progress = if (entry.type == "video" && seen != null && seen.fraction in 0.01..0.97) seen.fraction.toFloat() else null
		val open = actionStartActivity(Widgets.open(context, "open/${entry.path.hashCode()}") { putExtra(MainActivity.EXTRA_OPEN, entry.path) })
		Row(GlanceModifier.fillMaxWidth().padding(top = 8.dp).clickable(open), verticalAlignment = Alignment.CenterVertically) {
			Box(GlanceModifier.size(32.dp), contentAlignment = Alignment.Center) {
				if (progress != null) Image(ImageProvider(Pics.ring(context, listOf(progress to colors.accent), 32.dp, 3.dp, colors.track)), null, GlanceModifier.size(32.dp))
				else Image(ImageProvider(Pics.shape(context, WShape.Rounded, 32.dp, colors.accentSoft)), null, GlanceModifier.size(32.dp))
				WGlyph(Kinds.icon(entry.type), 16.dp, colors.accent)
			}
			Spacer(GlanceModifier.width(10.dp))
			WText(entry.name, colors.fg, 13f, modifier = GlanceModifier.defaultWeight())
			WText(if (progress != null) Format.percent(progress.toDouble()) else Format.day(entry.mtime), colors.muted, 11.5f)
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
