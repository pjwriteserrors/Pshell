package dev.pshell.work.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import dev.pshell.work.App
import dev.pshell.work.MainActivity
import dev.pshell.work.R
import dev.pshell.work.data.Agent
import dev.pshell.work.data.Session
import dev.pshell.work.ui.Say
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The home screen widgets (docs/mockups/redesign/work-widgets.html): the
 * timer, todos (ticked on the widget), agents (answered yes on the
 * widget), water (a glass that fills, tap to drink) and the eye break.
 * Every size has its own layout ([WSize]).
 */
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

	/** a button of a widget, done by [TimerReceiver] */
	fun act(context: Context, what: String, extras: Intent.() -> Unit = {}): Action =
		actionSendBroadcast(Intent(context, TimerReceiver::class.java).putExtra("do", what).apply(extras))
}

private fun app(context: Context) = context.applicationContext as App

private val PROJECT_COLORS: (WColors) -> List<Color> = { listOf(it.accent, it.blue, it.pink, it.amber, it.cyan, it.green) }

/** the running time, ticking without the app (Glance has no clock of its own) */
@Composable
private fun Clock(session: Session, color: Color, big: Boolean, modifier: GlanceModifier = GlanceModifier) {
	val context = LocalContext.current
	val elapsed = Say.elapsed(session, System.currentTimeMillis() / 1000) * 1000
	val views = RemoteViews(context.packageName, if (big) R.layout.widget_clock_big else R.layout.widget_clock).apply {
		setChronometer(R.id.clock, SystemClock.elapsedRealtime() - elapsed, null, session.state == "active")
		setTextColor(R.id.clock, color.toArgb())
	}
	AndroidRemoteViews(views, modifier)
}

/** a round button with an icon */
@Composable
private fun RoundButton(icon: String, size: Dp, fill: Color, ink: Color, action: Action) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, ink)
	}
}

/** today's minutes per project as one strip of colours */
private fun strip(context: Context, parts: List<Int>, colors: List<Color>, width: Dp, height: Dp, track: Color): Bitmap {
	val density = context.resources.displayMetrics.density
	val w = (width.value * density).toInt().coerceAtLeast(4)
	val h = (height.value * density).toInt().coerceAtLeast(2)
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	val total = parts.sum()
	if (total <= 0) {
		paint.color = track.toArgb()
		canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, paint)
		return bitmap
	}
	val gap = 3 * density
	var x = 0f
	val usable = w - gap * (parts.size - 1)
	parts.forEachIndexed { index, minutes ->
		val part = usable * minutes / total
		paint.color = colors[index % colors.size].toArgb()
		canvas.drawRoundRect(RectF(x, 0f, x + part, h.toFloat()), h / 2f, h / 2f, paint)
		x += part + gap
	}
	return bitmap
}

private fun headOf(session: Session) = listOfNotNull(session.task?.let { "#$it" }, session.projectName.ifEmpty { session.project.substringBefore(" / ") }.ifEmpty { null }).joinToString(" · ")
private fun titleOf(session: Session) = if (session.task != null) session.taskName.ifEmpty { session.description } else session.description

// ── the timer: 2×1 · 2×2 · 4×1 · 4×2 ──────────────────────────────────────
class TimerWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val work = app.repo.work.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val session = work.current
			val open = actionStartActivity(Widgets.open(context, "track"))
			val today = work.today?.trackingMinutes ?: 0
			val projects = work.today?.entries.orEmpty().groupBy { it.projectName.ifEmpty { it.project } }.map { it.value.sumOf { e -> e.trackingMinutes } }.filter { it > 0 }
			val toggle = if (session?.state == "active") Widgets.act(context, "pause") else if (session != null) Widgets.act(context, "resume") else actionStartActivity(Widgets.open(context, "start"))
			val toggleIcon = if (session?.state == "active") "pause" else "play"
			when (WSize.current) {
				WSize.S21 -> WSurface(c, if (session != null) WLook.Solid else WLook.Card, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							if (session != null) Clock(session, c.content(WLook.Solid), false)
							else WNumber("${today / 60}:%02d".format(today % 60), 22f, c.fg)
							WText(if (session != null) titleOf(session) else "today", c.secondary(if (session != null) WLook.Solid else WLook.Card), 11f)
						}
						if (session != null) RoundButton(toggleIcon, 40.dp, c.onAccent, c.accent, toggle)
						else RoundButton("play", 40.dp, c.accent, c.onAccent, toggle)
					}
				}
				WSize.S22 -> WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
					val ink = c.content(WLook.Ink)
					WLabel(if (session != null) headOf(session).ifEmpty { "Timer" } else "Today", c.secondary(WLook.Ink), "timer_outline")
					Spacer(GlanceModifier.defaultWeight())
					if (session != null) {
						WText(titleOf(session), ink, 13.5f, bold = true, maxLines = 2)
						Clock(session, ink, true)
					} else WNumber("${today / 60}h %02d".format(today % 60), 34f, ink)
					Spacer(GlanceModifier.height(8.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						RoundButton(toggleIcon, 40.dp, c.accent, c.onAccent, toggle)
						if (session != null) {
							Spacer(GlanceModifier.width(8.dp))
							RoundButton("stop", 40.dp, ink.copy(alpha = 0.14f), ink, Widgets.act(context, "stop"))
						}
					}
				}
				WSize.S42 -> WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
					val ink = c.content(WLook.Ink)
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WLabel(if (session != null) headOf(session).ifEmpty { "Timer" } else "No timer", c.secondary(WLook.Ink), "briefcase_outline")
							WText(if (session != null) titleOf(session) else "Start tracking", ink, 15f, bold = true)
						}
						RoundButton(toggleIcon, 44.dp, c.accent, c.onAccent, toggle)
						if (session != null) {
							Spacer(GlanceModifier.width(8.dp))
							RoundButton("stop", 44.dp, ink.copy(alpha = 0.14f), ink, Widgets.act(context, "stop"))
						}
					}
					Spacer(GlanceModifier.defaultWeight())
					Row(verticalAlignment = Alignment.Bottom) {
						if (session != null) Clock(session, ink, true) else WNumber("0:00", 40f, ink.copy(alpha = 0.5f))
						Spacer(GlanceModifier.defaultWeight())
						WText("${Say.hours(today)} today", c.secondary(WLook.Ink), 12f)
					}
					Spacer(GlanceModifier.height(8.dp))
					val width = LocalSize.current.width - 32.dp
					Image(ImageProvider(strip(context, projects, PROJECT_COLORS(c), width, 8.dp, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
				}
				else -> WSurface(c, WLook.Ink, onClick = open, padding = 10.dp) {
					val ink = c.content(WLook.Ink)
					Row(GlanceModifier.fillMaxSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(if (session != null) headOf(session) else "No timer", c.secondary(WLook.Ink), 11.5f)
							WText(if (session != null) titleOf(session) else "${Say.hours(today)} today", ink, 14.5f, bold = true)
						}
						if (session != null) Clock(session, ink, false, GlanceModifier.padding(horizontal = 8.dp))
						RoundButton(if (session == null) "timer_play_outline" else toggleIcon, 42.dp, c.accent, c.onAccent, toggle)
					}
				}
			}
		}
	}
}

// ── todos: 2×1 · 2×2 · 4×2 · 4×4 ───────────────────────────────────────────
class TodosWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val state = app.repo.todos.collectAsState().value
			val all = state.board.tasks.filter { !it.closed }.sortedWith(compareBy({ -it.priority }, { it.mark != "/" }, { it.line }))
			val open = actionStartActivity(Widgets.open(context, "todos"))
			val size = WSize.current
			if (size == WSize.S21) {
				WSurface(c, WLook.Tone, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
						WNumber("${all.size}", 30f, c.fg)
						Spacer(GlanceModifier.width(8.dp))
						WText("open", c.muted, 13f, modifier = GlanceModifier.defaultWeight())
						WGlyph("format_list_checks", 24.dp, c.accent)
					}
				}
				return@provideContent
			}
			val shown = when (size) {
				WSize.S22 -> 3
				WSize.S42 -> 3
				else -> 8
			}
			WSurface(c, WLook.Card, onClick = open, padding = 16.dp) {
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					WLabel("Todos", c.muted, "format_list_checks")
					Spacer(GlanceModifier.defaultWeight())
					WNumber("${all.size}", 18f, c.accent)
				}
				Spacer(GlanceModifier.height(6.dp))
				if (all.isEmpty()) WText("Nothing open", c.muted, 13f)
				for (task in all.take(shown)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
					Box(GlanceModifier.size(26.dp).clickable(Widgets.act(context, "todo") { putExtra("key", task.key); putExtra("raw", task.raw) }), contentAlignment = Alignment.Center) {
						WGlyph(if (task.mark == "/") "circle_half_full" else "checkbox_blank_circle_outline", 20.dp, if (task.priority >= 2) c.amber else c.accent)
					}
					Spacer(GlanceModifier.width(8.dp))
					WText(task.text, c.fg, 13.5f, modifier = GlanceModifier.defaultWeight())
				}
				if (all.size > shown) WText("+${all.size - shown} more", c.faint, 12f)
			}
		}
	}
}

// ── agents: 1×1 · 2×2 · 4×2 ────────────────────────────────────────────────
class AgentsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S22, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val agents = app.repo.agents.collectAsState().value
			val waiting = agents.filter { it.state == "waiting" }
			val busy = agents.count { it.state == "busy" }
			val open = actionStartActivity(Widgets.open(context, "agents"))
			when (WSize.current) {
				WSize.S11 -> WSurface(c, if (waiting.isNotEmpty()) WLook.Solid else WLook.Card, WShape.Round, onClick = open, padding = 4.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WNumber("${waiting.size}", 28f, c.content(if (waiting.isNotEmpty()) WLook.Solid else WLook.Card))
						WGlyph("robot_outline", 16.dp, c.content(if (waiting.isNotEmpty()) WLook.Solid else WLook.Card))
					}
				}
				WSize.S22 -> WSurface(c, if (waiting.isNotEmpty()) WLook.Tone else WLook.Card, onClick = open, padding = 16.dp) {
					WLabel("Agents", c.muted, "robot_outline")
					Spacer(GlanceModifier.defaultWeight())
					WNumber("${waiting.size}", 44f, if (waiting.isNotEmpty()) c.amber else c.fg)
					WText(if (waiting.isNotEmpty()) "waiting · ${waiting.first().topic.ifEmpty { waiting.first().agent }}" else "waiting", c.muted, 12f)
					WText("$busy working", c.faint, 12f)
				}
				else -> WSurface(c, WLook.Card, onClick = open, padding = 16.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Agents", c.muted, "robot_outline")
						Spacer(GlanceModifier.defaultWeight())
						WText("${waiting.size} waiting · $busy working", c.muted, 12f)
					}
					Spacer(GlanceModifier.height(6.dp))
					if (waiting.isEmpty()) WText("Nobody waits for you", c.muted, 13f)
					for (agent in waiting.take(2)) AgentRow(context, c, agent)
				}
			}
		}
	}
}

@Composable
private fun AgentRow(context: Context, c: WColors, agent: Agent) {
	Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
		Column(GlanceModifier.defaultWeight()) {
			WText(agent.topic.ifEmpty { agent.agent }, c.fg, 13.5f, bold = true)
			WText(agent.question.ifEmpty { agent.pcName }, c.muted, 12f)
		}
		Box(
			GlanceModifier.clickable(actionSendBroadcast(Intent(context, ReplyReceiver::class.java).putExtra("text", "yes").putExtra("pc", agent.pc)
				.putExtra("host", agent.pcName).putExtra("window", agent.window).putExtra("agent", agent.agent).putExtra("topic", agent.topic))),
		) {
			Image(ImageProvider(Pics.shape(context, WShape.Pill, 40.dp, c.accent)), null, GlanceModifier.size(56.dp, 34.dp))
			Box(GlanceModifier.size(56.dp, 34.dp), contentAlignment = Alignment.Center) { WText("Yes", c.onAccent, 13f, bold = true) }
		}
	}
}

// ── water: 1×1 · 2×1 · 2×2 (with the eye break) ───────────────────────────
class WaterWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val breaks = app.repo.breaks.collectAsState().value
			val goal = breaks.goalMl.takeIf { it > 0 } ?: 2500
			val fill = if (breaks.known) breaks.waterMl / goal.toFloat() else 0f
			val litres = if (breaks.known) "%.1f".format(breaks.waterMl / 1000.0) else "–"
			val drink = Widgets.act(context, "drink")
			when (WSize.current) {
				WSize.S11 -> WSurface(c, WLook.Card, WShape.Round, onClick = drink, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Image(ImageProvider(Pics.ring(context, listOf(fill to c.blue), 64.dp, 6.dp, c.track)), null, GlanceModifier.size(64.dp))
						WGlyph("cup_water", 26.dp, c.blue)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Card, WShape.Pill, onClick = drink, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							Row(verticalAlignment = Alignment.Bottom) {
								WNumber(litres, 24f, c.fg)
								WText(" l", c.muted, 12f)
							}
							Image(ImageProvider(Pics.bar(context, fill, 70.dp, 6.dp, c.blue, c.track)), null, GlanceModifier.size(70.dp, 6.dp))
						}
						RoundButton("plus", 40.dp, c.blue, Color(0xFF0B1422), drink)
					}
				}
				else -> WSurface(c, WLook.Card, onClick = actionStartActivity(Widgets.open(context, "track")), padding = 16.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Water", c.muted, "cup_water")
						Spacer(GlanceModifier.defaultWeight())
						RoundButton("plus", 34.dp, c.blue, Color(0xFF0B1422), drink)
					}
					Row(verticalAlignment = Alignment.Bottom) {
						WNumber(litres, 36f, c.fg)
						WText(" / %.1f l".format(goal / 1000.0), c.muted, 12f)
					}
					Image(ImageProvider(Pics.bar(context, fill, LocalSize.current.width - 32.dp, 8.dp, c.blue, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
					Spacer(GlanceModifier.defaultWeight())
					Row(verticalAlignment = Alignment.CenterVertically) {
						WGlyph("eye_outline", 16.dp, c.accent)
						Spacer(GlanceModifier.width(6.dp))
						WText(if (breaks.eyesLeft >= 0) "Eye break in ${breaks.eyesLeft} min" else "Eye break –", c.muted, 12.5f)
					}
				}
			}
		}
	}
}

// ── the eye break: 1×1 · 2×1 ───────────────────────────────────────────────
class EyesWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val breaks = app.repo.breaks.collectAsState().value
			val left = breaks.eyesLeft
			val fill = if (left >= 0) 1f - left / 20f else 0f
			val open = actionStartActivity(Widgets.open(context, "track"))
			if (WSize.current == WSize.S11) WSurface(c, WLook.Card, WShape.Round, onClick = open, padding = 0.dp) {
				Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					Image(ImageProvider(Pics.ring(context, listOf(fill to c.accent), 64.dp, 6.dp, c.track)), null, GlanceModifier.size(64.dp))
					Column(horizontalAlignment = Alignment.CenterHorizontally) {
						WNumber(if (left >= 0) "$left" else "–", 20f, c.fg)
						WText("min", c.muted, 10f)
					}
				}
			} else WSurface(c, if (left == 0) WLook.Solid else WLook.Tone, WShape.Pill, onClick = open, padding = 8.dp) {
				val look = if (left == 0) WLook.Solid else WLook.Tone
				Row(GlanceModifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
					WGlyph("eye_outline", 26.dp, c.content(look))
					Spacer(GlanceModifier.width(10.dp))
					Column(GlanceModifier.defaultWeight()) {
						if (left == 0) WText("Look away", c.content(look), 14f, bold = true)
						else Row(verticalAlignment = Alignment.Bottom) {
							WNumber(if (left >= 0) "$left" else "–", 24f, c.content(look))
							WText(" min", c.secondary(look), 12f)
						}
						WText("eye break", c.secondary(look), 11f)
					}
				}
			}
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
