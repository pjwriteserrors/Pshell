package dev.pshell.work.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.widget.RemoteViews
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
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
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
import dev.pshell.work.App
import dev.pshell.work.MainActivity
import dev.pshell.work.R
import dev.pshell.work.ui.Say
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen widgets (mockup screen 8): the timer, todos, agents, water and the eye break. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(TimerWidget(), TodosWidget(), AgentsWidget(), WaterWidget(), EyesWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, tab: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_TAB, tab)
}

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

/** a filled circle with an icon (the timer widget's button) */
private fun round(context: Context, name: String, size: Dp, fill: Color, ink: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	canvas.drawCircle(pixels / 2f, pixels / 2f, pixels / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill.toArgb() })
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.5f
		color = ink.toArgb()
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	canvas.drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

@Composable
private fun Surface(palette: Palette, modifier: GlanceModifier = GlanceModifier, padding: Dp = 14.dp, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(padding)) { content() }
}

@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

// ── the timer, 4×1 ─────────────────────────────────────────────────────────
class TimerWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val work = app.repo.work.collectAsState().value
			val session = work.current
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "track")))) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
					Column(GlanceModifier.defaultWeight()) {
						if (session == null) {
							Text("No timer", style = style(palette.muted, 11.5f), maxLines = 1)
							Text(Say.hours(work.today?.trackingMinutes ?: 0) + " today", style = style(palette.fg, 14.5f, bold = true), maxLines = 1)
						} else {
							val head = listOfNotNull(session.task?.let { "#$it" }, session.projectName.ifEmpty { session.project.substringBefore(" / ") }).joinToString(" · ")
							Text(head, style = style(palette.muted, 11.5f), maxLines = 1)
							Text(if (session.task != null) session.taskName.ifEmpty { session.description } else session.description, style = style(palette.fg, 14.5f, bold = true), maxLines = 1)
						}
					}
					if (session != null) {
						val now = System.currentTimeMillis() / 1000
						val elapsed = Say.elapsed(session, now) * 1000
						val views = RemoteViews(context.packageName, R.layout.widget_clock).apply {
							setChronometer(R.id.clock, SystemClock.elapsedRealtime() - elapsed, null, session.state == "active")
							setTextColor(R.id.clock, palette.fg.toArgb())
						}
						AndroidRemoteViews(views, GlanceModifier.padding(horizontal = 8.dp))
						val action = if (session.state == "active") "stop" else "resume"
						Image(
							round(context, if (action == "stop") "stop" else "play", 40.dp, palette.primary, palette.onPrimary), null,
							GlanceModifier.size(40.dp).clickable(actionSendBroadcast(Intent(context, TimerReceiver::class.java).putExtra("do", action))),
						)
					} else {
						Image(round(context, "timer_play_outline", 40.dp, palette.primary, palette.onPrimary), null,
							GlanceModifier.size(40.dp).clickable(actionStartActivity(Widgets.open(context, "start"))))
					}
				}
			}
		}
	}
}

// ── todos, 2×2 ─────────────────────────────────────────────────────────────
class TodosWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val state = app.repo.todos.collectAsState().value
			val open = state.board.tasks.filter { !it.closed }.sortedWith(compareBy({ -it.priority }, { it.mark != "/" }, { it.line })).take(5)
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "todos")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "format_list_checks", "Todos")
					Spacer(GlanceModifier.height(6.dp))
					if (open.isEmpty()) Text("Nothing open", style = style(palette.muted, 13f))
					for (task in open) Text("○ ${task.text}", GlanceModifier.padding(bottom = 3.dp), style = style(palette.fg, 13f), maxLines = 1)
				}
			}
		}
	}
}

// ── agents, 2×2 ────────────────────────────────────────────────────────────
class AgentsWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val agents = app.repo.agents.collectAsState().value
			val waiting = agents.filter { it.state == "waiting" }
			val busy = agents.count { it.state == "busy" }
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "agents")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "robot_outline", "Agents")
					Text("${waiting.size}", GlanceModifier.padding(top = 4.dp), style = style(palette.fg, 26f, bold = true))
					if (waiting.isNotEmpty()) Text("waiting · ${waiting.first().topic.ifEmpty { waiting.first().agent }}", style = style(palette.amber, 12f), maxLines = 1)
					else Text("waiting", style = style(palette.muted, 12f))
					Text("$busy working", style = style(palette.muted, 12f), maxLines = 1)
				}
			}
		}
	}
}

// ── water and the eye break, 1×1 each ──────────────────────────────────────
@Composable
private fun Small(context: Context, palette: Palette, icon: String, text: String, modifier: GlanceModifier) {
	Surface(palette, modifier, padding = 0.dp) {
		Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
			Image(glyph(context, icon, 26.dp, palette.primary), null, GlanceModifier.size(26.dp))
			Spacer(GlanceModifier.height(4.dp))
			Text(text, style = style(palette.fg, 12f), maxLines = 1)
		}
	}
}

class WaterWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val breaks = app.repo.breaks.collectAsState().value
			Small(context, palette, "cup_water", if (breaks.known) Say.litres(breaks.waterMl) else "–",
				GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "track"))))
		}
	}
}

class EyesWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val breaks = app.repo.breaks.collectAsState().value
			Small(context, palette, "eye_outline", if (breaks.eyesLeft >= 0) "${breaks.eyesLeft} min" else "–",
				GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "track"))))
		}
	}
}

class TimerWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TimerWidget()
}

class TodosWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TodosWidget()
}

class AgentsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = AgentsWidget()
}

class WaterWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WaterWidget()
}

class EyesWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = EyesWidget()
}
