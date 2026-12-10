package dev.pshell.health.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.health.App
import dev.pshell.health.MainActivity
import dev.pshell.health.data.Format
import dev.pshell.health.ui.STEPS_GOAL
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** The home screen widgets (mockup screen 9): today's steps and sleep, water with a glass, a headache in one tap. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { TodayWidget().updateAll(app) }
			runCatching { WaterWidget().updateAll(app) }
			runCatching { HeadacheWidget().updateAll(app) }
		}
	}

	fun open(context: Context, what: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_OPEN, what)
}

private fun density(context: Context) = context.resources.displayMetrics.density

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
private fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
	val pixels = (size.value * density(context)).toInt().coerceAtLeast(8)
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

/** a ring as a picture (`.ringrow svg`) */
private fun ring(context: Context, fill: Float, size: Dp, track: Color, color: Color): ImageProvider {
	val pixels = (size.value * density(context)).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val stroke = pixels * 0.13f
	val box = RectF(stroke / 2, stroke / 2, pixels - stroke / 2, pixels - stroke / 2)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = stroke
		strokeCap = Paint.Cap.ROUND
	}
	val canvas = Canvas(bitmap)
	paint.color = track.toArgb()
	canvas.drawArc(box, 0f, 360f, false, paint)
	paint.color = color.toArgb()
	val sweep = 360f * fill.coerceIn(0f, 1f)
	if (sweep > 0f) canvas.drawArc(box, -90f, sweep, false, paint)
	return ImageProvider(bitmap)
}

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

/** Today: steps and last night as two rings. */
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val today = app.repo.today()
			val steps = app.repo.day(today)?.steps ?: 0
			val night = app.repo.night(today)
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.OPEN_TODAY))),
			) {
				Title(context, palette, "heart_pulse", "Today")
				Spacer(GlanceModifier.height(10.dp))
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Image(ring(context, steps / STEPS_GOAL.toFloat(), 44.dp, palette.surface3, palette.primary), null, GlanceModifier.size(44.dp))
					Spacer(GlanceModifier.width(8.dp))
					Column(GlanceModifier.defaultWeight()) {
						Text(Format.count(steps), style = style(palette.fg, 16f, true), maxLines = 1)
						Text("steps", style = style(palette.muted, 11f), maxLines = 1)
					}
					Image(ring(context, (night?.total ?: 0) / 480f, 44.dp, palette.surface3, Color(0xFF8F80E8)), null,
						GlanceModifier.size(44.dp).clickable(actionStartActivity(Widgets.open(context, MainActivity.OPEN_SLEEP))))
					Spacer(GlanceModifier.width(8.dp))
					Column(GlanceModifier.defaultWeight()) {
						Text(night?.let { Format.hm(it.total) } ?: "–", style = style(palette.fg, 16f, true), maxLines = 1)
						Text(night?.let { if (it.score > 0) "sleep · ${it.score}" else "sleep" } ?: "sleep", style = style(palette.muted, 11f), maxLines = 1)
					}
				}
			}
		}
	}
}

/** A glass from the widget: on the PC when one counts, else on the phone. */
class AddGlass : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		RefreshWorker.live(app)
		app.repo.glass().join()
		delay(800)
		RefreshWorker.live(app)
		Widgets.update(app)
	}
}

/** Water: today's of the goal, + a glass. */
class WaterWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val water = app.repo.waterToday()
			val goal = app.repo.goal()
			Box(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp)
					.clickable(actionStartActivity(Widgets.open(context, MainActivity.OPEN_WATER))),
			) {
				Column(GlanceModifier.fillMaxSize().padding(14.dp)) {
					Title(context, palette, "cup_water", "Water")
					Spacer(GlanceModifier.height(6.dp))
					Text(Format.litres(water), style = style(palette.fg, 26f, true), maxLines = 1)
					Text("of ${Format.litres(goal)}", style = style(palette.muted, 12f), maxLines = 1)
				}
				Box(GlanceModifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.BottomEnd) {
					Box(
						GlanceModifier.size(40.dp).background(ColorProvider(palette.primary)).cornerRadius(20.dp).clickable(actionRunCallback<AddGlass>(actionParametersOf())),
						contentAlignment = Alignment.Center,
					) { Image(glyph(context, "plus", 20.dp, palette.onPrimary), "Glass", GlanceModifier.size(20.dp)) }
				}
			}
		}
	}
}

/** One tap: a headache now, with the moment's numbers; the app fills in the rest later. */
class LogHeadache : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		RefreshWorker.live(app)
		app.repo.logHeadache(0, emptyList(), emptyList()).join()
		android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(app, "Headache logged", android.widget.Toast.LENGTH_SHORT).show() }
	}
}

class HeadacheWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			Box(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).clickable(actionRunCallback<LogHeadache>(actionParametersOf())),
				contentAlignment = Alignment.Center,
			) { Image(glyph(context, "head_flash_outline", 30.dp, palette.pink), "Headache", GlanceModifier.size(30.dp)) }
		}
	}
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

class WaterWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WaterWidget()
}

class HeadacheWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = HeadacheWidget()
}

/** Every 15 minutes: pcore's records, a PC's breaks, the widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		runCatching { app.repo.refresh() }
		live(app)
		Widgets.update(app)
		return Result.success()
	}

	companion object {
		fun schedule(context: Context) {
			WorkManager.getInstance(context).enqueueUniquePeriodicWork(
				"health-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
			)
		}

		/** the first linked PC's breaks, once */
		suspend fun live(app: App) {
			val pc = app.core.pcs.value.firstOrNull { it.linked } ?: return
			withTimeoutOrNull(6_000) { app.core.topic(pc.id, "breaks").first { it != null } }?.let { app.repo.takeLive(pc, it) }
		}
	}
}
