package dev.pshell.health.widget

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.layout.ContentScale
import androidx.glance.action.Action
import androidx.glance.LocalSize
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.Dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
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
import androidx.glance.unit.ColorProvider
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.health.App
import dev.pshell.health.MainActivity
import dev.pshell.health.data.Format
import dev.pshell.health.data.daysClear
import dev.pshell.health.ui.Metric
import dev.pshell.health.ui.STEPS_GOAL
import dev.pshell.lib.link.CoreConnection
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** The home screen widgets (docs/mockups/redesign/health-widgets.html): today's rings, water with a glass, headache, the workout of the day; one layout per size. */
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
			runCatching { WorkoutWidget().updateAll(app) }
		}
	}

	fun open(context: Context, what: String): Intent =
		if (what == MainActivity.OPEN_HEADACHE) Intent().setClassName(MIND, "$MIND.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("write", "headache")
		else Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_OPEN, what)

	/** headaches are logged and listed in Mind; the widget's tap opens its sheet there */
	private const val MIND = "dev.pshell.mind"
}

private fun colors(app: App) = WColors(app.palette.value, AppAccent.Health)

private fun metric(app: App, name: String): Color = Metric.of(name, app.palette.value.dark)

private fun open(context: Context, what: String) = actionStartActivity(Widgets.open(context, what))

@Composable
private fun Gap(dp: Int) = Spacer(GlanceModifier.size(dp.dp))

/** the room inside a widget drawn with [pad] all round */
@Composable
private fun room(pad: Dp): DpSize = LocalSize.current.let { DpSize((it.width - pad * 2).coerceAtLeast(8.dp), (it.height - pad * 2).coerceAtLeast(8.dp)) }

/** 7240 → "7.2k" for the narrow sizes */
private fun compact(n: Int): String = when {
	n >= 10_000 -> "${n / 1000}k"
	n >= 1_000 -> "%.1fk".format(java.util.Locale.ROOT, n / 1000.0)
	else -> n.toString()
}

/** a big number that never gets cut: as large as fits [width] */
@Composable
private fun Big(text: String, size: Float, width: Dp, color: Color) {
	WNumber(text, Pics.fit(LocalContext.current, text, size, width), color)
}

/** a value with its line and a colour bar before it (`.met`) */
@Composable
private fun Met(color: Color, value: String, line: String?, fg: Color, muted: Color, size: Float = 20f, modifier: GlanceModifier = GlanceModifier) {
	Row(modifier, verticalAlignment = Alignment.CenterVertically) {
		Image(ImageProvider(Pics.bar(LocalContext.current, 1f, 5.dp, if (line != null) 26.dp else 20.dp, color, color)), null, GlanceModifier.size(5.dp, if (line != null) 26.dp else 20.dp))
		Gap(9)
		Column {
			WNumber(value, size, fg)
			if (line != null) WText(line, muted, 11f)
		}
	}
}

/** a round button with an icon */
@Composable
private fun RoundBtn(icon: String, size: Dp, fill: Color, fg: Color, action: Action?) {
	Box(GlanceModifier.size(size).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, fg)
	}
}

/** the full-width pill button of the tall sizes ("+ Glass", "Log", "Start") */
@Composable
private fun PillBtn(text: String, icon: String, width: Dp, fill: Color, fg: Color, action: Action?) {
	val context = LocalContext.current
	Box(GlanceModifier.fillMaxWidth().height(36.dp).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.surface(context, DpSize(width, 36.dp), fill, WShape.Pill, null, false, fill)), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
		Row(verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 18.dp, fg)
			Gap(5)
			WText(text, fg, 13.5f, bold = true)
		}
	}
}

/** the rings: steps, sleep, water from the outside in */
private class Rings(val parts: List<Pair<Float, Color>>)

@Composable
private fun RingsPic(rings: Rings, size: Dp, stroke: Dp, track: Color, take: Int = 3, center: (@Composable () -> Unit)? = null) {
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.ring(LocalContext.current, rings.parts.take(take), size, stroke, track, (stroke.value * 0.28f).coerceAtLeast(2f).dp)), tr("Today"), GlanceModifier.size(size))
		center?.invoke()
	}
}

/** Today: steps, sleep and water as nested rings, the numbers in the metric colours. */
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val c = colors(app)
			val today = app.repo.today()
			val day = app.repo.day(today)
			val night = app.repo.night(today)
			val steps = day?.steps ?: 0
			val water = app.repo.waterToday()
			val goal = app.repo.goal().coerceAtLeast(1)
			val stepsC = metric(app, "steps")
			val sleepC = metric(app, "sleep")
			val waterC = metric(app, "water")
			val rings = Rings(listOf(steps / STEPS_GOAL.toFloat() to stepsC, (night?.total ?: 0) / 480f to sleepC, water / goal.toFloat() to waterC))
			val sleep = night?.let { Format.hm(it.total).replace(" h ", "h ") } ?: "–"
			val glasses = "${water / 250}/${goal / 250}"
			val size = WSize.current
			val look = WLook.Card
			val pad = when (size) { WSize.S11 -> 4.dp; WSize.S21, WSize.S31, WSize.S41 -> 8.dp; else -> 12.dp }
			WSurface(c, look, onClick = open(context, MainActivity.OPEN_TODAY), padding = pad) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				val inner = room(pad)
				when (size) {
					WSize.S11, WSize.S12 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						RingsPic(rings, minOf(inner.width, inner.height), 5.dp, c.track)
					}
					WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingsPic(rings, 52.dp, 6.dp, c.track, take = 2)
						Gap(9)
						Column(GlanceModifier.defaultWeight()) {
							Big(compact(steps), 20f, inner.width - 62.dp, fg)
							WText(tr("steps"), muted, 11.5f)
						}
					}
					WSize.S31 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingsPic(rings, 56.dp, 5.dp, c.track)
						Gap(11)
						Column(GlanceModifier.defaultWeight()) {
							Met(stepsC, compact(steps), null, fg, muted, 17f)
							Gap(4)
							Met(sleepC, sleep, null, fg, muted, 17f)
						}
					}
					WSize.S41 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingsPic(rings, 58.dp, 5.dp, c.track)
						Gap(14)
						Met(stepsC, compact(steps), tr("steps"), fg, muted, 18f, GlanceModifier.defaultWeight())
						Met(sleepC, sleep, tr("sleep"), fg, muted, 18f, GlanceModifier.defaultWeight())
						Met(waterC, glasses, tr("water"), fg, muted, 18f)
					}
					WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Today"), muted, "heart_pulse")
						Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
							RingsPic(rings, minOf(inner.width, inner.height - 46.dp).coerceAtLeast(40.dp), 8.dp, c.track)
						}
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WText(compact(steps), stepsC, 14f, bold = true)
							Spacer(GlanceModifier.defaultWeight())
							WText(sleep, sleepC, 14f, bold = true)
						}
					}
					WSize.S32 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Today"), muted, "heart_pulse")
						Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
							RingsPic(rings, minOf(inner.width, inner.height - 56.dp).coerceAtLeast(40.dp), 9.dp, c.track)
						}
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
							Small(compact(steps), tr("steps"), stepsC, muted, GlanceModifier.defaultWeight())
							Small(sleep, tr("sleep"), sleepC, muted, GlanceModifier.defaultWeight())
							Small(glasses, tr("water"), waterC, muted)
						}
					}
					WSize.S42 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RingsPic(rings, inner.height.coerceAtMost(150.dp), 12.dp, c.track) { WGlyph("heart_pulse", 22.dp, c.accent) }
						Gap(18)
						Column(GlanceModifier.defaultWeight()) {
							Met(stepsC, Format.count(steps), tr("steps · %d %%", steps * 100 / STEPS_GOAL), fg, muted)
							Gap(10)
							Met(sleepC, sleep, night?.let { if (it.score > 0) tr("sleep · %d", it.score) else tr("sleep") } ?: tr("sleep"), fg, muted)
							Gap(10)
							Met(waterC, Format.litres(water), tr("water · %1\$d of %2\$d", water / 250, goal / 250), fg, muted)
						}
					}
					else -> Column(GlanceModifier.fillMaxSize()) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WLabel(tr("Today"), muted, "heart_pulse")
							Spacer(GlanceModifier.defaultWeight())
							WText(LocalDate.now().let { "${it.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, dev.pshell.lib.ui.Lang.locale)} ${it.dayOfMonth}" }, muted, 11.5f)
						}
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							RingsPic(rings, (inner.height - 70.dp).coerceIn(60.dp, 140.dp), 11.dp, c.track)
							Gap(18)
							Column(GlanceModifier.defaultWeight()) {
								Met(stepsC, Format.count(steps), tr("steps"), fg, muted)
								Gap(9)
								Met(sleepC, sleep, tr("sleep"), fg, muted)
								Gap(9)
								Met(waterC, glasses, tr("water"), fg, muted)
							}
						}
						Image(ImageProvider(Pics.bar(context, steps / STEPS_GOAL.toFloat(), inner.width, 8.dp, stepsC, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
						Gap(4)
						WText(tr("%1\$s of %2\$s steps", Format.count(steps), Format.count(STEPS_GOAL)), muted, 11f)
					}
				}
			}
		}
	}
}

/** a small number with its word under it (the bottom band of 3×2) */
@Composable
private fun Small(value: String, line: String, color: Color, muted: Color, modifier: GlanceModifier = GlanceModifier) {
	Column(modifier) {
		WNumber(value, 15f, color)
		WText(line, muted, 10.5f)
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

/** Water: a glass that fills; "+" adds a glass without opening the app. */
class WaterWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val c = colors(app)
			val water = app.repo.waterToday()
			val goal = app.repo.goal().coerceAtLeast(1)
			val fill = water / goal.toFloat()
			val blue = metric(app, "water")
			val onBlue = Color(0xFF04202B)
			val size = WSize.current
			val add = actionRunCallback<AddGlass>(actionParametersOf())
			val look = WLook.Card
			val litres = Format.litres(water).removeSuffix(" L")
			val glasses = tr("%1\$d of %2\$d glasses", water / 250, goal / 250)
			val pad = when (size) { WSize.S11 -> 4.dp; WSize.S21, WSize.S31, WSize.S41 -> 8.dp; else -> 12.dp }
			WSurface(c, look, onClick = open(context, MainActivity.OPEN_WATER), padding = pad) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				val inner = room(pad)
				when (size) {
					WSize.S11, WSize.S12 -> Box(GlanceModifier.fillMaxSize().clickable(add), contentAlignment = Alignment.Center) {
						val r = minOf(inner.width, inner.height)
						Image(ImageProvider(Pics.ring(context, listOf(fill to blue), r, 5.dp, c.track)), null, GlanceModifier.size(r))
						WGlyph("plus", 20.dp, blue)
					}
					WSize.S21 -> Row(GlanceModifier.fillMaxSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							Big("$litres l", 20f, inner.width - 54.dp, fg)
							WText(tr("of %s", Format.litres(goal).lowercase()), muted, 11.5f)
						}
						RoundBtn("plus", 42.dp, blue, onBlue, add)
					}
					WSize.S31 -> Row(GlanceModifier.fillMaxSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Glass(context, fill, blue, blue.copy(alpha = 0.18f), 30.dp, 44.dp)
						Gap(10)
						Column(GlanceModifier.defaultWeight()) {
							Big("$litres l", 20f, inner.width - 100.dp, fg)
							WText(glasses, muted, 11f)
						}
						RoundBtn("plus", 42.dp, blue, onBlue, add)
					}
					WSize.S41 -> Row(GlanceModifier.fillMaxSize().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
						Column {
							WNumber("$litres l", 20f, fg)
							WText(tr("of %s", Format.litres(goal).lowercase()), muted, 11.5f)
						}
						Row(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) { Cups(water, goal, blue, muted, 20.dp) }
						RoundBtn("plus", 44.dp, blue, onBlue, add)
					}
					WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Water"), blue, "cup_water")
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
							Glass(context, fill, blue, blue.copy(alpha = 0.18f), 34.dp, 52.dp)
							Gap(10)
							Column {
								Big(litres, 22f, inner.width - 48.dp, fg)
								WText(tr("of %s", Format.litres(goal).lowercase()), muted, 11f)
							}
						}
						PillBtn(tr("Glass"), "plus", inner.width, blue, onBlue, add)
					}
					WSize.S32 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Water"), blue, "cup_water")
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							Glass(context, fill, blue, blue.copy(alpha = 0.18f), 42.dp, 62.dp)
							Gap(16)
							Column(GlanceModifier.defaultWeight()) {
								Big("$litres l", 30f, inner.width - 60.dp, fg)
								WText(glasses, muted, 11.5f)
							}
						}
						PillBtn(tr("Glass"), "plus", inner.width, blue, onBlue, add)
					}
					else -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Water"), blue, "cup_water")
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							Column(GlanceModifier.defaultWeight()) {
								WNumber("$litres l", 40f, fg)
								WText(tr("of %1\$s · %2\$s", Format.litres(goal).lowercase(), glasses), muted, 11.5f)
							}
							RoundBtn("plus", 56.dp, blue, onBlue, add)
						}
						Cups(water, goal, blue, muted, 22.dp)
					}
				}
			}
		}
	}
}

/** one cup per glass of 250 ml */
@Composable
private fun Cups(water: Int, goal: Int, blue: Color, muted: Color, size: Dp) {
	val cups = (goal / 250).coerceIn(4, 10)
	val full = (water / 250).coerceAtMost(cups)
	Row {
		for (i in 0 until cups) {
			WGlyph(if (i < full) "cup_water" else "cup_outline", size, if (i < full) blue else muted.copy(alpha = 0.35f))
			if (i < cups - 1) Spacer(GlanceModifier.width(3.dp))
		}
	}
}

/** the glass: filled to [fill] from the bottom */
@Composable
private fun Glass(context: Context, fill: Float, color: Color, track: Color, width: Dp, height: Dp) {
	Image(ImageProvider(glass(context, fill, color, track, width, height)), null, GlanceModifier.size(width, height))
}

private fun glass(context: Context, fill: Float, color: Color, track: Color, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp): android.graphics.Bitmap {
	val d = context.resources.displayMetrics.density
	val w = (width.value * d).toInt().coerceAtLeast(4)
	val h = (height.value * d).toInt().coerceAtLeast(4)
	val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
	val canvas = android.graphics.Canvas(bitmap)
	// a tumbler: wider at the top
	val path = android.graphics.Path().apply {
		moveTo(0f, 0f); lineTo(w.toFloat(), 0f); lineTo(w * 0.86f, h.toFloat()); lineTo(w * 0.14f, h.toFloat()); close()
	}
	val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
	paint.color = track.toArgbInt()
	canvas.drawPath(path, paint)
	canvas.save()
	canvas.clipPath(path)
	paint.color = color.toArgbInt()
	val top = h * (1f - fill.coerceIn(0f, 1f))
	canvas.drawRect(0f, top, w.toFloat(), h.toFloat(), paint)
	canvas.restore()
	return bitmap
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

/** One tap: a headache now, with the moment's numbers; the app fills in the rest later. */
class LogHeadache : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		RefreshWorker.live(app)
		app.repo.logHeadache(0, emptyList(), emptyList()).join()
		android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(app, tr("Headache logged"), android.widget.Toast.LENGTH_SHORT).show() }
	}
}

/** Headache: days clear as the hero; one tap logs one; larger sizes show the last days and the pressure. */
class HeadacheWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val c = colors(app)
			val red = metric(app, "heart")
			val onRed = Color(0xFF2A0A10)
			val log = actionRunCallback<LogHeadache>(actionParametersOf())
			val headaches = app.repo.headaches()
			val today = LocalDate.now()
			val clear = daysClear(headaches, today)?.toString() ?: "–"
			val days = headaches.map { it.date }.toSet()
			val change = app.repo.live.value.values.maxByOrNull { it.at }?.change3h
			val pressure = change?.takeIf { it <= -3 }?.let { "${Format.signed(it)} hPa" }
			// the last 3 h: "steady" when it barely moved (no "−0")
			val trend = change?.let { if (kotlin.math.abs(it) < 0.5) tr("Pressure steady") else tr("%s hPa / 3 h", Format.signed(it)) }
			val trendShort = change?.let { if (kotlin.math.abs(it) < 0.5) tr("steady") else tr("%s hPa", Format.signed(it)) }
			val size = WSize.current
			if (size == WSize.S11 || size == WSize.S12) {
				WSurface(c, WLook.Solid, WShape.Cookie, onClick = log, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize().background(ColorProvider(Color.Transparent)), contentAlignment = Alignment.Center) { WGlyph("head_flash_outline", 26.dp, c.onAccent) }
				}
				return@provideContent
			}
			val look = WLook.Card
			val pad = if (size == WSize.S21 || size == WSize.S31 || size == WSize.S41) 8.dp else 12.dp
			WSurface(c, look, onClick = open(context, MainActivity.OPEN_HEADACHE), padding = pad) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				val inner = room(pad)
				when (size) {
					WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundBtn("head_flash_outline", 42.dp, red, onRed, log)
						Gap(9)
						Column(GlanceModifier.defaultWeight()) {
							WNumber(clear, 20f, fg)
							WText(tr("days clear"), muted, 11.5f)
						}
					}
					WSize.S31 -> Row(GlanceModifier.fillMaxSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WNumber(clear, 20f, fg)
							WText(tr("days clear"), muted, 11.5f)
						}
						if (pressure != null) {
							WText(pressure, c.amber, 11.5f, bold = true)
							Gap(8)
						}
						RoundBtn("plus", 42.dp, red, onRed, log)
					}
					WSize.S41 -> Row(GlanceModifier.fillMaxSize().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
						Column {
							WNumber(clear, 20f, fg)
							WText(tr("days clear"), muted, 11.5f)
						}
						Gap(14)
						Row(GlanceModifier.defaultWeight()) { Dots(context, days, today, red, c.track, 14, ((inner.width - 150.dp) / 14 - 3.dp).coerceIn(6.dp, 12.dp)) }
						RoundBtn("plus", 42.dp, red, onRed, log)
					}
					WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Headache"), red, "head_flash_outline")
						Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
							Big(clear, 40f, inner.width, fg)
							WText(tr("days clear"), muted, 11.5f)
						}
						PillBtn(tr("Log"), "plus", inner.width, red, onRed, log)
					}
					// 3×2 and wider: label and the pressure on top, the days clear with Log, two weeks of dots across the width
					else -> Column(GlanceModifier.fillMaxSize()) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WLabel(tr("Headache"), red, "head_flash_outline")
							Spacer(GlanceModifier.defaultWeight())
							if (trend != null) WText(if (inner.width < 220.dp) trendShort.orEmpty() else trend,
								if ((change ?: 0.0) <= -3) c.amber else muted, 11.5f, bold = (change ?: 0.0) <= -3)
						}
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							Column(GlanceModifier.defaultWeight()) {
								Big(clear, 40f, inner.width - 60.dp, fg)
								WText(tr("days clear"), muted, 12f)
							}
							if (inner.width >= 220.dp) Box(GlanceModifier.width(96.dp)) { PillBtn(tr("Log"), "plus", 96.dp, red, onRed, log) }
							else RoundBtn("plus", 44.dp, red, onRed, log)
						}
						val gap = 3.dp
						Dots(context, days, today, red, c.track, 14, ((inner.width - gap * 13) / 14).coerceIn(5.dp, 16.dp))
					}
				}
			}
		}
	}
}

/** the last [n] days as dots, a headache day in red */
@Composable
private fun Dots(context: Context, days: Set<String>, today: LocalDate, red: Color, track: Color, n: Int, dot: Dp) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		for (i in n - 1 downTo 0) {
			val hit = today.minusDays(i.toLong()).toString() in days
			Image(ImageProvider(Pics.shape(context, WShape.Round, dot, if (hit) red else track)), null, GlanceModifier.size(dot))
			if (i > 0) Spacer(GlanceModifier.width(3.dp))
		}
	}
}

/** The workout of the day: what, how long, Start; a rest day says so. */
class WorkoutWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val palette = app.palette.value
			val c = WColors(palette, AppAccent.Health)
			// the action is the Health accent (the play button was the kcal orange, which did not belong)
			val orange = c.accent
			val onOrange = c.onAccent
			val today = runCatching { if (app.repo.train.hasProfile()) app.repo.train.trainer().today() else null }.getOrNull()
			val active = today != null && !today.rest
			val name = when {
				today == null -> tr("No plan yet")
				today.rest -> tr("Rest day")
				else -> today.name.ifEmpty { tr("Workout") }
			}
			val minutes = if (active) tr("%d min", today!!.minutes) else ""
			val meta = if (active) tr("%1\$d exercises · %2\$d min", today!!.items.size, today.minutes) else ""
			val start = open(context, MainActivity.OPEN_PLAN)
			val icon = if (today?.rest == true) "sofa_outline" else "dumbbell"
			val size = WSize.current
			if (size == WSize.S11 || size == WSize.S12) {
				WSurface(c, WLook.Card, onClick = start, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { RoundBtn(icon, 46.dp, orange, onOrange, null) }
				}
				return@provideContent
			}
			val tall = size.rows >= 2
			val look = if (tall && active) WLook.Ink else WLook.Card
			val pad = if (tall) 12.dp else 8.dp
			WSurface(c, look, onClick = start, padding = pad) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				val inner = room(pad)
				when (size) {
					WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundBtn(if (active) "play" else icon, 42.dp, orange, onOrange, null)
						Gap(9)
						Column(GlanceModifier.defaultWeight()) {
							WText(name.substringBefore(" day"), fg, 14.5f, bold = true)
							if (minutes.isNotEmpty()) WText(minutes, muted, 11.5f)
						}
					}
					WSize.S31, WSize.S41 -> Row(GlanceModifier.fillMaxSize().padding(start = if (size == WSize.S41) 4.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
						if (size == WSize.S41) {
							Box(GlanceModifier.size(46.dp), contentAlignment = Alignment.Center) {
								Image(ImageProvider(Pics.shape(context, WShape.Rounded, 46.dp, orange.copy(alpha = 0.2f))), null, GlanceModifier.size(46.dp))
								WGlyph(icon, 24.dp, orange)
							}
							Gap(12)
						}
						Column(GlanceModifier.defaultWeight()) {
							WText(name, fg, 14.5f, bold = true)
							val line = if (size == WSize.S41 && active) today!!.items.take(3).joinToString(" · ") { it.name } + " · " + tr("%d min", today.minutes) else meta
							if (line.isNotEmpty()) WText(line, muted, 11.5f)
						}
						if (active) RoundBtn("play", if (size == WSize.S41) 48.dp else 42.dp, orange, onOrange, start)
					}
					WSize.S22, WSize.S32 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(tr("Today"), orange, icon)
						Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							WText(name, fg, if (size == WSize.S32) 21f else 19f, bold = true, maxLines = 2)
							val line = if (size == WSize.S32) meta else minutes
							if (line.isNotEmpty()) WText(line, muted, 11.5f)
						}
						if (active) PillBtn(tr("Start"), "play", inner.width, orange, onOrange, start)
					}
					// wide: label and length on top, the plan as the hero, the exercises and Start at the bottom
					else -> Column(GlanceModifier.fillMaxSize()) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WLabel(tr("Today"), orange, icon)
							Spacer(GlanceModifier.defaultWeight())
							if (minutes.isNotEmpty()) WText(minutes, muted, 11.5f, bold = true)
						}
						Spacer(GlanceModifier.defaultWeight())
						WText(name, fg, 22f, bold = true)
						if (active) WText(tr("%d exercises", today!!.items.size), muted, 12f)
						Spacer(GlanceModifier.defaultWeight())
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WText(if (active) today!!.items.take(3).joinToString(" · ") { it.name } else "", muted, 12f, modifier = GlanceModifier.defaultWeight())
							if (active) {
								Gap(10)
								Box(GlanceModifier.width(104.dp)) { PillBtn(tr("Start"), "play", 104.dp, orange, onOrange, start) }
							}
						}
					}
				}
			}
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

class WorkoutWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WorkoutWidget()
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
