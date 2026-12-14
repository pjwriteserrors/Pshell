package dev.pshell.health.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_OPEN, what)
}

private fun colors(app: App) = WColors(app.palette.value, AppAccent.Health)

private fun metric(app: App, name: String): Color = Metric.of(name, app.palette.value.dark)

private fun open(context: Context, what: String) = actionStartActivity(Widgets.open(context, what))

@Composable
private fun Gap(dp: Int) = Spacer(GlanceModifier.size(dp.dp))

/** a value and its small line, side by side with a colour swatch (`.metric`) */
@Composable
private fun MetricRow(color: Color, value: String, line: String, fg: Color, muted: Color, size: Float = 22f) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(ImageProvider(Pics.bar(LocalContext.current, 1f, 6.dp, 24.dp, color, color)), null, GlanceModifier.size(6.dp, 24.dp))
		Gap(8)
		Column {
			WNumber(value, size, fg)
			WText(line, muted, 11.5f)
		}
	}
}

/** Today: rings for steps, sleep and heart (PAI); the larger sizes add heart rate, stress, water and headache. */
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S44)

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
			val pai = day?.pai ?: 0
			val stepsC = metric(app, "steps")
			val sleepC = metric(app, "sleep")
			val heartC = metric(app, "heart")
			val rings = listOf(steps / STEPS_GOAL.toFloat() to stepsC, (night?.total ?: 0) / 480f to sleepC, pai / 100f to heartC)
			val sleep = night?.let { Format.hm(it.total) } ?: "–"
			val size = WSize.current
			val look = if (size == WSize.S11) WLook.Card else WLook.Glass
			WSurface(c, look, if (size == WSize.S11) WShape.Round else WShape.Rounded, onClick = open(context, MainActivity.OPEN_TODAY), padding = if (size == WSize.S11) 8.dp else 14.dp) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				when (size) {
					WSize.S11 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Image(ImageProvider(Pics.ring(context, rings, 56.dp, 6.dp, c.track, 2.dp)), "Today", GlanceModifier.size(56.dp))
					}
					WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Image(ImageProvider(Pics.ring(context, rings.take(2), 48.dp, 6.dp, c.track, 2.dp)), null, GlanceModifier.size(48.dp))
						Gap(10)
						Column {
							WNumber(Format.count(steps), 20f, fg)
							WText("steps · $sleep", muted, 11.5f)
						}
					}
					WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel("Today", muted, "heart_pulse")
						Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.ring(context, rings, 92.dp, 9.dp, c.track, 3.dp)), null, GlanceModifier.size(92.dp))
						}
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WNumber(Format.count(steps), 17f, fg)
							Spacer(GlanceModifier.defaultWeight())
							WText(sleep, sleepC, 12f, bold = true)
						}
					}
					WSize.S41, WSize.S31 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Image(ImageProvider(Pics.ring(context, rings, 52.dp, 6.dp, c.track, 2.dp)), null, GlanceModifier.size(52.dp))
						Gap(14)
						MetricRow(stepsC, Format.count(steps), "steps", fg, muted, 18f)
						Spacer(GlanceModifier.defaultWeight())
						MetricRow(sleepC, sleep, "sleep", fg, muted, 18f)
						Spacer(GlanceModifier.defaultWeight())
						MetricRow(heartC, if (pai > 0) "$pai" else "–", "PAI", fg, muted, 18f)
					}
					else -> Column(GlanceModifier.fillMaxSize()) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Image(ImageProvider(Pics.ring(context, rings, 110.dp, 11.dp, c.track, 3.dp)), null, GlanceModifier.size(110.dp))
							Gap(16)
							Column(GlanceModifier.defaultWeight()) {
								MetricRow(stepsC, Format.count(steps), "steps", fg, muted, 20f)
								Gap(8)
								MetricRow(sleepC, sleep, night?.let { if (it.score > 0) "sleep · ${it.score}" else "sleep" } ?: "sleep", fg, muted, 20f)
								Gap(8)
								MetricRow(heartC, if (pai > 0) "PAI $pai" else "–", "7 days", fg, muted, 20f)
							}
						}
						if (size == WSize.S44 || size == WSize.S43) {
							Gap(14)
							val heart = day?.let { if (it.last > 0) it.last else it.resting } ?: 0
							Row(GlanceModifier.fillMaxWidth()) {
								Fact(context, "heart_pulse", "Heart", if (heart > 0) "$heart" else "–", heartC, fg, GlanceModifier.defaultWeight())
								Gap(8)
								Fact(context, "weather_lightning", "Stress", day?.stressNow?.takeIf { it > 0 }?.toString() ?: "–", metric(app, "stress"), fg, GlanceModifier.defaultWeight())
							}
							Gap(8)
							val water = app.repo.waterToday()
							val goal = app.repo.goal()
							Row(GlanceModifier.fillMaxWidth()) {
								Fact(context, "cup_water", "Water", Format.litres(water), metric(app, "water"), fg, GlanceModifier.defaultWeight(), water / goal.toFloat())
								Gap(8)
								val clear = daysClear(app.repo.headaches(), LocalDate.now())
								Fact(context, "head_flash_outline", "Days clear", clear?.toString() ?: "–", c.pink, fg, GlanceModifier.defaultWeight())
							}
						}
					}
				}
			}
		}
	}
}

/** a small inner card of the 4×4 */
@Composable
private fun Fact(context: Context, icon: String, label: String, value: String, color: Color, fg: Color, modifier: GlanceModifier, fill: Float? = null) {
	Column(
		modifier.height(66.dp).background(ColorProvider(color.copy(alpha = 0.14f))).cornerRadius(18.dp).padding(horizontal = 10.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 14.dp, color)
			Gap(5)
			WText(label, color, 11.5f, bold = true)
		}
		WNumber(value, 19f, fg)
		if (fill != null) Image(ImageProvider(Pics.bar(context, fill, 100.dp, 5.dp, color, color.copy(alpha = 0.25f))), null, GlanceModifier.size(100.dp, 5.dp))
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

/** Water: a glass that fills; the larger sizes count the glasses and keep "+ Glass" one tap away. */
class WaterWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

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
			val size = WSize.current
			val add = actionRunCallback<AddGlass>(actionParametersOf())
			val look = WLook.Glass
			WSurface(c, look, if (size == WSize.S11) WShape.Round else WShape.Rounded, onClick = open(context, MainActivity.OPEN_WATER), padding = if (size == WSize.S11) 6.dp else 14.dp) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				when (size) {
					WSize.S11 -> Box(GlanceModifier.fillMaxSize().clickable(add), contentAlignment = Alignment.Center) {
						Image(ImageProvider(Pics.ring(context, listOf(fill to blue), 58.dp, 6.dp, c.track)), null, GlanceModifier.size(58.dp))
						WGlyph("plus", 24.dp, blue)
					}
					WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Glass(context, fill, blue, c.track, 34.dp, 48.dp)
						Gap(10)
						Column(GlanceModifier.defaultWeight()) {
							WNumber(Format.litres(water), 19f, fg)
							WText("of ${Format.litres(goal)}", muted, 11.5f)
						}
						PlusButton(context, blue, add)
					}
					WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel("Water", blue, "cup_water")
						Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							Glass(context, fill, blue, c.track, 48.dp, 70.dp)
							Gap(12)
							Column {
								WNumber(Format.litres(water), 22f, fg)
								WText("of ${Format.litres(goal)}", muted, 11.5f)
							}
						}
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Spacer(GlanceModifier.defaultWeight())
							PlusButton(context, blue, add)
						}
					}
					else -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WLabel("Water", blue, "cup_water")
							Gap(4)
							Row(verticalAlignment = Alignment.Bottom) {
								WNumber(Format.litres(water), if (size == WSize.S42) 30f else 20f, fg)
								Gap(4)
								WText("/ ${Format.litres(goal)}", muted, 12f)
							}
							if (size == WSize.S42) {
								Gap(10)
								// one cup per glass of 250 ml
								val cups = (goal / 250).coerceIn(4, 12)
								val full = (water / 250).coerceAtMost(cups)
								Row {
									for (i in 0 until cups) {
										WGlyph(if (i < full) "cup_water" else "cup_outline", 20.dp, if (i < full) blue else muted)
									}
								}
							}
						}
						PlusButton(context, blue, add, if (size == WSize.S42) 54.dp else 44.dp)
					}
				}
			}
		}
	}
}

/** the glass: filled to [fill] from the bottom */
@Composable
private fun Glass(context: Context, fill: Float, color: Color, track: Color, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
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

@Composable
private fun PlusButton(context: Context, color: Color, action: androidx.glance.action.Action, size: androidx.compose.ui.unit.Dp = 40.dp) {
	Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, color)), "Glass", GlanceModifier.size(size))
		WGlyph("plus", size * 0.5f, Color(0xFF06202B))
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

/** Headache: days clear, one tap logs one; larger sizes show the last 14 days and the pressure. */
class HeadacheWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val c = colors(app)
			val pink = c.pink
			val log = actionRunCallback<LogHeadache>(actionParametersOf())
			val headaches = app.repo.headaches()
			val today = LocalDate.now()
			val clear = daysClear(headaches, today)
			val days = headaches.map { it.date }.toSet()
			val change = app.repo.live.value.values.maxByOrNull { it.at }?.change3h
			val size = WSize.current
			when (size) {
				WSize.S11 -> WSurface(c, WLook.Solid, WShape.Cookie, onClick = log, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("head_flash_outline", 30.dp, c.onAccent) }
				}
				else -> WSurface(c, WLook.Glass, if (size == WSize.S21) WShape.Pill else WShape.Rounded, onClick = open(context, MainActivity.OPEN_HEADACHE)) {
					val fg = c.content(WLook.Glass)
					val muted = c.secondary(WLook.Glass)
					when (size) {
						WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
							Box(GlanceModifier.size(44.dp).clickable(log), contentAlignment = Alignment.Center) {
								Image(ImageProvider(Pics.shape(context, WShape.Round, 44.dp, pink.copy(alpha = 0.2f))), null, GlanceModifier.size(44.dp))
								WGlyph("head_flash_outline", 22.dp, pink)
							}
							Gap(10)
							Column {
								WNumber(clear?.toString() ?: "–", 20f, fg)
								WText("days clear", muted, 11.5f)
							}
						}
						else -> Column(GlanceModifier.fillMaxSize()) {
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WLabel("Headache", pink, "head_flash_outline")
								Spacer(GlanceModifier.defaultWeight())
								if (change != null && size == WSize.S41) WText("${Format.signed(change)} hPa", if (change <= -3) c.amber else muted, 11.5f, bold = change <= -3)
							}
							Gap(4)
							Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
								WNumber(clear?.toString() ?: "–", if (size == WSize.S22) 34f else 26f, fg)
								Gap(6)
								WText("days clear", muted, 12f)
								Spacer(GlanceModifier.defaultWeight())
								if (size != WSize.S22) Dots(context, days, today, pink, c.track, 14)
							}
							if (size == WSize.S22) {
								Dots(context, days, today, pink, c.track, 7)
								Gap(8)
								Box(GlanceModifier.fillMaxWidth().height(36.dp).clickable(log), contentAlignment = Alignment.Center) {
									Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(140.dp, 36.dp), pink.copy(alpha = 0.2f), WShape.Pill, null, false, pink)), null, GlanceModifier.fillMaxSize())
									WText("+ Log", pink, 13f, bold = true)
								}
							}
						}
					}
				}
			}
		}
	}
}

/** the last [n] days as dots, a headache day in pink */
@Composable
private fun Dots(context: Context, days: Set<String>, today: LocalDate, pink: Color, track: Color, n: Int) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		for (i in n - 1 downTo 0) {
			val hit = today.minusDays(i.toLong()).toString() in days
			Image(ImageProvider(Pics.shape(context, WShape.Round, 9.dp, if (hit) pink else track)), null, GlanceModifier.size(9.dp))
			if (i > 0) Spacer(GlanceModifier.width(3.dp))
		}
	}
}

/** The workout of the day: what, how long, Start; a rest day says so. */
class WorkoutWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.palette.collectAsState().value
			app.repo.version.collectAsState().value
			val c = colors(app)
			val today = runCatching { if (app.repo.train.hasProfile()) app.repo.train.trainer().today() else null }.getOrNull()
			val size = WSize.current
			val look = if (today == null || today.rest) WLook.Glass else WLook.Ink
			WSurface(c, look, onClick = open(context, MainActivity.OPEN_PLAN)) {
				val fg = c.content(look)
				val muted = c.secondary(look)
				val name = when {
					today == null -> "No plan yet"
					today.rest -> "Rest day"
					else -> today.name.ifEmpty { "Workout" }
				}
				val line = if (today == null || today.rest) "" else "${today.items.size} exercises · ${today.minutes} min"
				when (size) {
					WSize.S21 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph(if (today?.rest == true) "sofa_outline" else "dumbbell", 26.dp, c.accent)
						Gap(10)
						Column(GlanceModifier.defaultWeight()) {
							WText(name, fg, 14.5f, bold = true)
							if (line.isNotEmpty()) WText(line, muted, 11.5f)
						}
					}
					else -> Column(GlanceModifier.fillMaxSize()) {
						WLabel("Today", muted, "dumbbell")
						Gap(6)
						WText(name, fg, if (size == WSize.S42) 20f else 16f, bold = true, maxLines = 2)
						if (line.isNotEmpty()) WText(line, muted, 12f)
						if (size == WSize.S42 && today != null && !today.rest) {
							Gap(6)
							WText(today.items.take(3).joinToString(" · ") { it.name }, muted, 12f, maxLines = 1)
						}
						Spacer(GlanceModifier.defaultWeight())
						if (today != null && !today.rest) Box(GlanceModifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(if (size == WSize.S42) 300.dp else 140.dp, 38.dp), c.accent, WShape.Pill, null, false, c.accent)), null, GlanceModifier.fillMaxSize())
							Row(verticalAlignment = Alignment.CenterVertically) {
								WGlyph("play", 18.dp, c.onAccent)
								Gap(4)
								WText("Start", c.onAccent, 14f, bold = true)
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
