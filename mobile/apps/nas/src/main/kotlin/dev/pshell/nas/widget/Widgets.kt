package dev.pshell.nas.widget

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

// ── a year ago, 2×2 ────────────────────────────────────────────────────────
class YearAgoWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val memory = app.repo.yearAgo.collectAsState().value
			val cover = app.repo.cache.file("yearago.img").takeIf { memory != null && it.exists() }
			val bitmap = cover?.let { file ->
				val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
				BitmapFactory.decodeFile(file.path, bounds)
				val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 600).coerceAtLeast(1)
				BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
			}
			val open = actionStartActivity(Widgets.open(context, "year-ago") { putExtra(MainActivity.EXTRA_YEAR_AGO, true) })
			Box(GlanceModifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).clickable(open)) {
				if (bitmap != null) Image(ImageProvider(bitmap), null, GlanceModifier.fillMaxSize().cornerRadius(26.dp), contentScale = ContentScale.Crop)
				Column(GlanceModifier.fillMaxSize().padding(start = 14.dp, bottom = 12.dp, end = 14.dp), verticalAlignment = Alignment.Bottom) {
					Text("A year ago", style = style(Color.White, 15f, bold = true), maxLines = 1)
					memory?.place?.takeIf { it.isNotEmpty() }?.let { Text(it, style = style(Color.White, 12.5f), maxLines = 1) }
				}
			}
		}
	}
}

// ── the upload, 2×1 ────────────────────────────────────────────────────────
class UploadWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val jobs = app.uploads.jobs.collectAsState().value
			val running = jobs.filter { it.waiting }
			val open = actionStartActivity(Widgets.open(context, "activity") { putExtra(MainActivity.EXTRA_TAB, "activity") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					if (running.isNotEmpty()) {
						val done = running.sumOf { it.doneCount }
						val all = running.sumOf { it.items.size }
						val fraction = running.sumOf { it.sent }.toFloat() / running.sumOf { it.total }.coerceAtLeast(1)
						Title(palette, "cloud_upload_outline", "Uploading")
						Spacer(GlanceModifier.height(7.dp))
						Text("$done of ${things(running)}", style = style(palette.fg, 13.5f, bold = true), maxLines = 1)
						Spacer(GlanceModifier.height(8.dp))
						LinearProgressIndicator(fraction, GlanceModifier.fillMaxWidth().height(6.dp).cornerRadius(3.dp), provider(palette.primary), provider(palette.surface3))
					} else {
						Title(palette, "cloud_upload_outline", "Uploads")
						Spacer(GlanceModifier.height(7.dp))
						val last = jobs.filter { it.complete }.maxByOrNull { it.finished }
						Text(last?.let { "${it.title} · ${Format.day(it.finished / 1000.0)}" } ?: "Up to date", style = style(palette.fg, 13.5f, bold = true), maxLines = 1)
					}
				}
			}
		}
	}

	/** "14 photos" for one job, "20 files" for several */
	private fun things(jobs: List<UploadJob>) = if (jobs.size == 1) jobs[0].title else Format.count(jobs.sumOf { it.items.size }, "file")
}

// ── the disk, 2×1 ──────────────────────────────────────────────────────────
class StorageWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val disk = app.repo.status.collectAsState().value?.disk
			val open = actionStartActivity(Widgets.open(context, "storage") { putExtra(MainActivity.EXTRA_TAB, "storage") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(palette, "harddisk", "NAS")
					Spacer(GlanceModifier.height(4.dp))
					Row(verticalAlignment = Alignment.Bottom) {
						Text(if (disk != null && disk.total > 0) Format.percent(disk.fraction.toDouble()) else "–", style = style(palette.fg, 22f, bold = true), maxLines = 1)
						if (disk != null && disk.total > 0) {
							Spacer(GlanceModifier.width(6.dp))
							Text("${Format.size(disk.free)} free", GlanceModifier.padding(bottom = 3.dp), style = style(palette.muted, 12.5f), maxLines = 1)
						}
					}
				}
			}
		}
	}
}

// ── recent files, 4×2 ──────────────────────────────────────────────────────
class RecentWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val recent = app.repo.recent.collectAsState().value
			val size = androidx.glance.LocalSize.current
			val rows = ((size.height.value - 40f) / 26f).toInt().coerceIn(1, 8)
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "files") { putExtra(MainActivity.EXTRA_TAB, "files") }))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(palette, "history", "Recent files")
					for (entry in recent.take(rows)) Line(context, palette, app, entry)
				}
			}
		}
	}

	@Composable
	private fun Line(context: Context, palette: Palette, app: App, entry: Entry) {
		val seen = app.repo.seen(entry)
		val right = if (entry.type == "video" && seen != null && seen.fraction in 0.01..0.97) Format.percent(seen.fraction) else Format.day(entry.mtime)
		val open = actionStartActivity(Widgets.open(context, "open/${entry.path.hashCode()}") { putExtra(MainActivity.EXTRA_OPEN, entry.path) })
		Row(GlanceModifier.fillMaxWidth().padding(top = 8.dp).clickable(open), verticalAlignment = Alignment.CenterVertically) {
			Image(glyph(context, Kinds.icon(entry.type), 16.dp, palette.muted), null, GlanceModifier.size(16.dp))
			Spacer(GlanceModifier.width(8.dp))
			Text(entry.name, GlanceModifier.defaultWeight(), style = style(palette.fg, 12.5f), maxLines = 1)
			Text(right, style = style(palette.muted, 11.5f), maxLines = 1)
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
