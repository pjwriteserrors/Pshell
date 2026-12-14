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

/** the running time, ticking without the app (Glance has no clock of its own); [size] 0 small, 1 big, 2 the 5×2's */
@Composable
private fun Clock(session: Session, color: Color, size: Int, modifier: GlanceModifier = GlanceModifier) {
	val context = LocalContext.current
	val elapsed = Say.elapsed(session, System.currentTimeMillis() / 1000) * 1000
	val layout = when (size) { 0 -> R.layout.widget_clock; 1 -> R.layout.widget_clock_big; else -> R.layout.widget_clock_xl }
	val views = RemoteViews(context.packageName, layout).apply {
		setChronometer(R.id.clock, SystemClock.elapsedRealtime() - elapsed, null, session.state == "active")
		setTextColor(R.id.clock, color.toArgb())
	}
	AndroidRemoteViews(views, modifier)
}

@Composable
private fun androidx.glance.layout.ColumnScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
private fun androidx.glance.layout.RowScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
private fun Gap(size: Dp) = Spacer(GlanceModifier.size(size))

/** a round button with an icon */
@Composable
private fun RoundButton(icon: String, size: Dp, fill: Color, ink: Color, action: Action) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, ink)
	}
}

/** a squircle with an icon */
@Composable
private fun Tile(icon: String, size: Dp, fill: Color, ink: Color) {
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Rounded, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.55f, ink)
	}
}

/** a pill with a word (Yes), drawn as a picture */
@Composable
private fun PillButton(text: String, width: Dp, height: Dp, fill: Color, ink: Color, action: Action) {
	val context = LocalContext.current
	Box(GlanceModifier.size(width, height).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(width, height), fill, WShape.Pill, null, false, fill)), null, GlanceModifier.size(width, height))
		WText(text, ink, 13f, bold = true)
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

// ── the timer: running, the clock leads with pause; idle, today's hours and play ──
class TimerWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
			val stop = Widgets.act(context, "stop")
			val todayText = "${today / 60}:%02d".format(today % 60)
			val width = LocalSize.current.width
			val ink = c.content(WLook.Ink)
			val sub = c.secondary(WLook.Ink)
			when (WSize.current) {
				WSize.S11, WSize.S12, WSize.S21, WSize.S31 -> {
					val look = if (session != null) WLook.Solid else WLook.Card
					WSurface(c, look, onClick = open, padding = 10.dp) {
						Row(GlanceModifier.fillMaxSize().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
							Column(GlanceModifier.defaultWeight()) {
								if (session != null) Clock(session, c.onAccent, 0) else WNumber(todayText, 22f, c.fg)
								val line = when {
									session == null -> "today"
									WSize.current == WSize.S31 -> headOf(session).ifEmpty { titleOf(session) }
									session.state == "active" -> "running"
									else -> "paused"
								}
								WText(line, c.secondary(look), 11.5f)
							}
							if (session != null) RoundButton(toggleIcon, 42.dp, c.onAccent, c.accent, toggle)
							else RoundButton("play", 42.dp, c.accent, c.onAccent, toggle)
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Ink, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(if (session != null) headOf(session).ifEmpty { "Timer" } else "No timer", sub, 11.5f)
							WText(if (session != null) titleOf(session) else "${Say.hours(today)} today", ink, 14f, bold = true)
						}
						if (session != null) Clock(session, ink, 0, GlanceModifier.padding(horizontal = 10.dp))
						RoundButton(if (session == null) "play" else toggleIcon, 42.dp, c.accent, c.onAccent, toggle)
						if (session != null) {
							Gap(8.dp)
							RoundButton("stop", 42.dp, ink.copy(alpha = 0.14f), ink, stop)
						}
					}
				}
				WSize.S22 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					WLabel(if (session != null) session.projectName.ifEmpty { headOf(session) }.ifEmpty { "Timer" } else "Today", sub, "timer_outline")
					if (session != null) {
						Gap(4.dp)
						WText(titleOf(session), ink, 13.5f, bold = true, maxLines = 2)
					}
					Fill()
					if (session != null) Clock(session, ink, 1) else WNumber(todayText, 40f, ink)
					Gap(8.dp)
					Row(verticalAlignment = Alignment.CenterVertically) {
						RoundButton(toggleIcon, 34.dp, c.accent, c.onAccent, toggle)
						if (session != null) {
							Gap(8.dp)
							RoundButton("stop", 34.dp, ink.copy(alpha = 0.14f), ink, stop)
						}
					}
				}
				WSize.S32 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(if (session != null) headOf(session).ifEmpty { "Timer" } else "Today", sub, "timer_outline")
						Fill()
						RoundButton(toggleIcon, 34.dp, c.accent, c.onAccent, toggle)
					}
					if (session != null) {
						Gap(4.dp)
						WText(titleOf(session), ink, 14f, bold = true)
					}
					Fill()
					if (session != null) Clock(session, ink, 1) else WNumber(todayText, 40f, ink)
					Gap(8.dp)
					Image(ImageProvider(strip(context, projects, PROJECT_COLORS(c), width - 28.dp, 8.dp, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
				}
				else -> WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WLabel(if (session != null) headOf(session).ifEmpty { "Timer" } else "No timer", sub, "briefcase_outline")
							WText(if (session != null) titleOf(session) else "Start tracking", ink, 17f, bold = true)
						}
						RoundButton(toggleIcon, 44.dp, c.accent, c.onAccent, toggle)
						if (session != null) {
							Gap(8.dp)
							RoundButton("stop", 44.dp, ink.copy(alpha = 0.14f), ink, stop)
						}
					}
					Fill()
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
						if (session != null) Clock(session, ink, 2) else WNumber(todayText, 52f, ink.copy(alpha = 0.5f))
						Fill()
						WText("${Say.hours(today)} today", sub, 12f)
					}
					Gap(8.dp)
					Image(ImageProvider(strip(context, projects, PROJECT_COLORS(c), width - 32.dp, 8.dp, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
				}
			}
		}
	}
}

// ── todos: ticked on the widget ────────────────────────────────────────────
class TodosWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S22, WSize.S32, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val state = app.repo.todos.collectAsState().value
			val all = state.board.tasks.filter { !it.closed }.sortedWith(compareBy({ -it.priority }, { it.mark != "/" }, { it.line }))
			val open = actionStartActivity(Widgets.open(context, "todos"))
			@Composable
			fun Check(task: dev.pshell.work.data.TodoText.Task) {
				Box(GlanceModifier.size(26.dp).clickable(Widgets.act(context, "todo") { putExtra("key", task.key); putExtra("raw", task.raw) }), contentAlignment = Alignment.Center) {
					WGlyph(if (task.mark == "/") "circle_half_full" else "checkbox_blank_circle_outline", 20.dp, if (task.priority >= 2) c.amber else c.accent)
				}
			}
			when (val size = WSize.current) {
				WSize.S11, WSize.S12, WSize.S21 -> WSurface(c, WLook.Tone, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber("${all.size}", 28f, c.fg)
						if (size == WSize.S21) {
							Gap(10.dp)
							WText("open", c.fg, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
							WGlyph("format_list_checks", 22.dp, c.accent)
						}
					}
				}
				WSize.S31, WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						val first = all.firstOrNull()
						if (first != null) Check(first) else WGlyph("check_all", 22.dp, c.accent)
						Gap(8.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.text ?: "Nothing open", c.fg, 13.5f, bold = true)
							if (all.size > 1) WText("+${all.size - 1} open", c.muted, 11.5f)
						}
					}
				}
				else -> {
					val shown = when (size) { WSize.S22 -> 3; WSize.S32 -> 4; WSize.S42 -> 3; WSize.S43 -> 6; else -> 8 }
					WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							if (size == WSize.S43 || size == WSize.S44) WText("Todos", c.fg, 17f, bold = true, modifier = GlanceModifier.defaultWeight())
							else WLabel(if (size == WSize.S42) "Todos · ${all.size} open" else "Todos", c.muted, "format_list_checks")
							if (size != WSize.S43 && size != WSize.S44) Fill()
							if (size == WSize.S42) RoundButton("plus", 32.dp, c.accent, c.onAccent, open)
							else WNumber("${all.size}", if (size == WSize.S43 || size == WSize.S44) 22f else 16f, c.accent)
						}
						Fill()
						if (all.isEmpty()) WText("Nothing open", c.muted, 13f)
						for (task in all.take(shown)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
							Check(task)
							Gap(8.dp)
							WText(task.text, c.fg, 13f, modifier = GlanceModifier.defaultWeight())
						}
					}
				}
			}
		}
	}
}

// ── agents: how many wait, answered yes on the widget ──────────────────────
class AgentsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val amber = WColors(palette, AppAccent.Files)
			val agents = app.repo.agents.collectAsState().value
			val waiting = agents.filter { it.state == "waiting" }
			val busy = agents.count { it.state == "busy" }
			val open = actionStartActivity(Widgets.open(context, "agents"))
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(amber, if (waiting.isNotEmpty()) WLook.Solid else WLook.Card, onClick = open, padding = 4.dp) {
					val look = if (waiting.isNotEmpty()) WLook.Solid else WLook.Card
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WNumber("${waiting.size}", 22f, amber.content(look))
						Gap(3.dp)
						WGlyph("robot_outline", 18.dp, amber.content(look))
					}
				}
				WSize.S21, WSize.S31, WSize.S41 -> WSurface(c, WLook.Tone, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("robot_outline", 32.dp, amber.accentSoft, amber.accent)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WNumber("${waiting.size}", 22f, if (waiting.isNotEmpty()) amber.accent else c.fg)
							WText(if (WSize.current == WSize.S21) "waiting" else "waiting · $busy working", c.muted, 11.5f)
						}
					}
				}
				WSize.S22 -> WSurface(c, WLook.Tone, onClick = open, padding = 14.dp) {
					WLabel("Agents", c.muted, "robot_outline")
					Fill()
					WNumber("${waiting.size}", 54f, if (waiting.isNotEmpty()) amber.accent else c.fg)
					WText(if (waiting.isNotEmpty()) "waiting · ${waiting.first().topic.ifEmpty { waiting.first().agent }}" else "waiting", c.muted, 11.5f)
					WText("$busy working", c.muted, 11.5f)
				}
				else -> WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Agents", c.muted, "robot_outline")
						Fill()
						WText(if (WSize.current == WSize.S32) "${waiting.size} waiting" else "${waiting.size} waiting · $busy working", c.muted, 11.5f)
					}
					Fill()
					if (waiting.isEmpty()) WText("Nobody waits for you", c.muted, 13f)
					for (agent in waiting.take(if (WSize.current == WSize.S32) 1 else if (WSize.current == WSize.S42) 2 else 5)) AgentRow(context, c, agent)
				}
			}
		}
	}
}

@Composable
private fun AgentRow(context: Context, c: WColors, agent: Agent) {
	Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
		Tile("robot_outline", 32.dp, c.accentSoft, c.accent)
		Gap(10.dp)
		Column(GlanceModifier.defaultWeight()) {
			WText(agent.topic.ifEmpty { agent.agent }, c.fg, 13f, bold = true)
			WText(agent.question.ifEmpty { agent.pcName }, c.muted, 11.5f)
		}
		Gap(8.dp)
		PillButton("Yes", 56.dp, 32.dp, c.accent, c.onAccent, actionSendBroadcast(Intent(context, ReplyReceiver::class.java).putExtra("text", "yes").putExtra("pc", agent.pc)
			.putExtra("host", agent.pcName).putExtra("window", agent.window).putExtra("agent", agent.agent).putExtra("topic", agent.topic)))
	}
}

// ── water: a tap adds a glass ──────────────────────────────────────────────
class WaterWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S22)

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
			val water = c.cyan
			val onWater = Color(0xFF062A2B)
			val width = LocalSize.current.width
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(c, WLook.Card, onClick = drink, padding = 4.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						Box(GlanceModifier.size(44.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.ring(context, listOf(fill to water), 44.dp, 5.dp, c.track)), null, GlanceModifier.size(44.dp))
							WGlyph("cup_water", 20.dp, water)
						}
						Gap(2.dp)
						WText("$litres l", c.fg, 11f, bold = true)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Card, onClick = drink, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							Row(verticalAlignment = Alignment.Bottom) {
								WNumber(litres, 22f, c.fg)
								WText(" l", c.muted, 12f)
							}
							Gap(4.dp)
							Image(ImageProvider(Pics.bar(context, fill, width - 80.dp, 6.dp, water, c.track)), null, GlanceModifier.fillMaxWidth().height(6.dp))
						}
						Gap(8.dp)
						RoundButton("plus", 34.dp, water, onWater, drink)
					}
				}
				WSize.S31, WSize.S41 -> WSurface(c, WLook.Card, onClick = drink, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("cup_water", 32.dp, water.copy(alpha = 0.16f), water)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							Row(verticalAlignment = Alignment.Bottom) {
								WNumber(litres, 22f, c.fg)
								WText(" / %.1f l".format(goal / 1000.0), c.muted, 12f)
							}
							Gap(4.dp)
							Image(ImageProvider(Pics.bar(context, fill, width - 124.dp, 6.dp, water, c.track)), null, GlanceModifier.fillMaxWidth().height(6.dp))
						}
						Gap(8.dp)
						RoundButton("plus", 34.dp, water, onWater, drink)
					}
				}
				else -> WSurface(c, WLook.Card, onClick = actionStartActivity(Widgets.open(context, "track")), padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Water", c.muted, "cup_water")
						Fill()
						RoundButton("plus", 34.dp, water, onWater, drink)
					}
					Fill()
					Row(verticalAlignment = Alignment.Bottom) {
						WNumber(litres, 30f, c.fg)
						WText(" / %.1f l".format(goal / 1000.0), c.muted, 12f)
					}
					Gap(8.dp)
					Image(ImageProvider(Pics.bar(context, fill, width - 28.dp, 8.dp, water, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
					Gap(8.dp)
					Row(verticalAlignment = Alignment.CenterVertically) {
						WGlyph("eye_outline", 14.dp, c.accent)
						Gap(6.dp)
						WText(if (breaks.eyesLeft >= 0) "Eye break in ${breaks.eyesLeft} min" else "Eye break –", c.muted, 11.5f)
					}
				}
			}
		}
	}
}

// ── the eye break: minutes left; solid when it's time ──────────────────────
class EyesWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Work)
			val breaks = app.repo.breaks.collectAsState().value
			val left = breaks.eyesLeft
			val fill = if (left >= 0) 1f - left / 20f else 0f
			val open = actionStartActivity(Widgets.open(context, "track"))
			val due = left == 0
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(c, if (due) WLook.Solid else WLook.Card, onClick = open, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						if (due) WGlyph("eye_outline", 28.dp, c.onAccent)
						else {
							Image(ImageProvider(Pics.ring(context, listOf(fill to c.accent), 46.dp, 5.dp, c.track)), null, GlanceModifier.size(46.dp))
							Column(horizontalAlignment = Alignment.CenterHorizontally) {
								WNumber(if (left >= 0) "$left" else "–", 17f, c.fg)
								WText("min", c.muted, 9f)
							}
						}
					}
				}
				else -> WSurface(c, if (due) WLook.Solid else WLook.Tone, onClick = open, padding = 14.dp) {
					val look = if (due) WLook.Solid else WLook.Tone
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("eye_outline", if (WSize.current == WSize.S21) 26.dp else 28.dp, if (due) c.onAccent else c.accent)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							if (due) {
								WText("Look away", c.content(look), 14f, bold = true)
								if (WSize.current != WSize.S21) WText("20 seconds, far away", c.secondary(look), 11.5f)
							} else {
								Row(verticalAlignment = Alignment.Bottom) {
									WNumber(if (left >= 0) "$left" else "–", 22f, c.content(look))
									WText(" min", c.secondary(look), 12f)
								}
								WText("eye break", c.secondary(look), 11.5f)
							}
						}
						if (!due && WSize.current != WSize.S21) Image(ImageProvider(Pics.ring(context, listOf(fill to c.accent), 40.dp, 5.dp, c.track)), null, GlanceModifier.size(40.dp))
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
