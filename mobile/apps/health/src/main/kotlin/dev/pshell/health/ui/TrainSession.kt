package dev.pshell.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.Coach
import dev.pshell.health.data.Format
import dev.pshell.health.data.PcCoach
import dev.pshell.health.train.Coaching
import dev.pshell.health.train.Group
import dev.pshell.health.train.Ladders
import dev.pshell.health.train.Tags
import dev.pshell.health.train.Trainer
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.zepp.Buzz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** One set as logged: reps (seconds when held), kg, the heart rate then. */
data class LoggedSet(val reps: Int, val kg: Double, val hr: Int?, val at: Long)

/**
 * A running workout (kept in [TrainNav], so it survives leaving the page).
 * Its coaches outside the phone follow it: the PCs (`features.coach_pc`,
 * [PcCoach]) and the watch (`features.watch`: live heart rate, buzzes, the
 * music screen as a live line, its play/pause/next button as "set done").
 */
class Session(private val app: App, val start: Long, val name: String, items: List<Trainer.Item>) {
	val items = mutableStateListOf(*items.toTypedArray())
	val logged = mutableStateListOf<List<LoggedSet>>().also { list -> repeat(items.size) { list.add(emptyList()) } }
	var index by mutableIntStateOf(0)
	var restUntil by mutableLongStateOf(0L)
		private set

	/** seconds the running rest is long (with +30 s) */
	var restTotal by mutableIntStateOf(0)
		private set
	var reps by mutableIntStateOf(items.firstOrNull()?.exercise?.reps ?: 10)
	var kg by mutableDoubleStateOf(items.firstOrNull()?.exercise?.kg ?: 0.0)
	private val beats = ArrayList<Int>()
	private val jobs = ArrayList<Job>()
	private val features = app.repo.train.trainer().profile.features
	private val watch = features.watch
	private var released = false
	private var restJob: Job? = null
	private var pressed = 0L
	private val button: (String) -> Boolean = { name -> watchButton(name) }

	/** The end, however it came (the page, the PC): set by whoever keeps the session. */
	var ended: (() -> Unit)? = null

	/** The PCs that show it; null without `features.coach_pc`. */
	val pc: PcCoach? = if (features.coachPc) PcCoach(app.core, app.scope, start.toString(), ::key, { view() }, ::act) else null

	val current: Trainer.Item? get() = items.getOrNull(index)
	val done: Boolean get() = items.indices.all { logged[it].size >= items[it].exercise.sets }

	init {
		val hr = Coach.hr
		if (watch) {
			hr.start()
			jobs += app.scope.launch { hr.bpm.collect { b -> if (b != null && b > 0) synchronized(beats) { beats += b } } }
			Coach.button = button
			jobs += app.scope.launch(Dispatchers.Main) {
				// again when the picture changes, not for the clock (the watch runs the rest's bar itself)
				combine(snapshotFlow { key() }, hr.bpm) { _, _ -> view().watchLine() }
					.distinctUntilChangedBy { it?.copy(position = 0) }
					.collect { hr.line(it) }
			}
		}
		pc?.start()
	}

	/** what changes the picture outside the phone (not the clock) */
	private fun key(): Any = listOf(index, reps, kg, restUntil, restTotal, logged.map { it.size }, items.size)

	fun view(now: Long = System.currentTimeMillis()): Coaching.View = Coaching.View(
		session = start.toString(),
		day = name,
		started = start,
		steps = items.mapIndexed { i, it ->
			val e = it.exercise
			Coaching.Step(e.id, it.name, e.sets, e.reps, e.kg, e.hold, e.rest, logged[i].map { s -> s.reps to s.kg })
		},
		index = index,
		reps = reps,
		kg = kg,
		restLeft = (restUntil - now).coerceAtLeast(0),
		hr = Coach.hr.bpm.value,
		playlist = features.playlist,
		restTotal = restTotal,
	)

	fun go(i: Int) {
		index = i.coerceIn(0, items.lastIndex)
		val e = items[index].exercise
		val last = logged[index].lastOrNull()
		reps = last?.reps ?: e.reps
		kg = last?.kg ?: e.kg
	}

	/** "Set done": logged, the rest starts; after the last set the next exercise. */
	fun setDone() {
		val item = current ?: return
		val now = System.currentTimeMillis()
		pressed = now
		logged[index] = logged[index] + LoggedSet(reps, kg, Coach.hr.bpm.value, now)
		if (logged[index].size >= item.exercise.sets) {
			val next = items.indices.firstOrNull { it > index && logged[it].size < items[it].exercise.sets }
				?: items.indices.firstOrNull { logged[it].size < items[it].exercise.sets }
			if (next != null) go(next)
		}
		if (done) rest(0L, 0) else rest(now + item.exercise.rest * 1000L, item.exercise.rest)
		if (watch) Coach.hr.buzz(Buzz.Kind.SET_DONE)
		if (done) ended?.invoke()
	}

	/** +30 s to the rest that runs */
	fun more() {
		if (restUntil > System.currentTimeMillis()) rest(restUntil + 30_000, restTotal + 30)
	}

	/** the rest is over now (no buzz: whoever skipped it knows) */
	fun skip() {
		if (restUntil > 0) rest(0L, 0)
	}

	private fun rest(until: Long, total: Int) {
		restJob?.cancel()
		restUntil = until
		restTotal = total
		if (until <= 0) return
		restJob = app.scope.launch(Dispatchers.Main) {
			delay(until - System.currentTimeMillis())
			if (restUntil == until) {
				restUntil = 0
				restTotal = 0
				if (watch) Coach.hr.buzz(Buzz.Kind.REST_OVER)
			}
		}
	}

	/** What a PC asked for. */
	fun act(action: Coaching.Action) {
		if (released) return
		when (action) {
			Coaching.Action.DONE -> setDone()
			Coaching.Action.MORE -> more()
			Coaching.Action.SKIP -> skip()
			Coaching.Action.END -> ended?.invoke()
		}
	}

	/** The watch's music buttons: play, pause, next log a set (a repeat within [Coaching.PRESS_GAP] does not). */
	private fun watchButton(name: String): Boolean {
		if (released || !Coaching.button(name)) return false
		val now = System.currentTimeMillis()
		if (now - pressed >= Coaching.PRESS_GAP) setDone()
		return true
	}

	fun fields(): Map<String, Any?> {
		val hr = synchronized(beats) { beats.toList() }
		return mapOf(
			"day" to dayOfMs(start).toString(),
			"name" to name,
			"end" to System.currentTimeMillis(),
			"source" to "plan",
			"exercises" to items.indices.filter { logged[it].isNotEmpty() }.map { i ->
				val e = items[i].exercise
				mapOf(
					"id" to e.id,
					"target" to mapOf("sets" to e.sets, "reps" to e.reps, "kg" to e.kg),
					"sets" to logged[i].map { s -> mapOf("reps" to s.reps, "kg" to s.kg, "hr" to s.hr, "at" to s.at).filterValues { it != null } },
				)
			},
			"hr_avg" to hr.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() },
			"hr_max" to hr.maxOrNull(),
		).filterValues { it != null }
	}

	/** Saved (when a set was logged), the watch and the PCs let go; the level-ups as a message. */
	fun finish() {
		if (released) return
		released = true
		restJob?.cancel()
		jobs.forEach { it.cancel() }
		pc?.stop()
		if (watch) {
			if (Coach.button === button) Coach.button = null
			Coach.hr.line(null)
			Coach.hr.stop()
		}
		if (logged.all { it.isEmpty() }) return
		val train = app.repo.train
		val (puts, events) = train.trainer().finish(start, fields())
		train.apply(puts)
		app.repo.say(if (events.isEmpty()) "Workout saved" else events.joinToString(" · ") { "${it.group.label} level ${it.to}" })
	}

	companion object {
		fun start(app: App, today: Trainer.Today): Session = Session(app, System.currentTimeMillis(), today.name, today.items)
	}
}

/** The workout, full screen: exercise by exercise, sets, the rest countdown, heart rate from the watch. */
@Composable
fun WorkoutPage(app: App, shell: Shell, nav: Nav) {
	val session = nav.train.session
	if (session == null) {
		LaunchedEffect(Unit) { nav.pop() }
		return
	}
	DisposableEffect(Unit) {
		shell.keepOn(true)
		onDispose { shell.keepOn(false) }
	}
	val bpm by Coach.hr.bpm.collectAsState()
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(Unit) {
		while (true) {
			now = System.currentTimeMillis()
			delay(250)
		}
	}
	val restUntil = session.restUntil
	val onPc by remember(session) { session.pc?.shown ?: MutableStateFlow(false) }.collectAsState()
	// the page goes once the session is gone (above)
	fun end() {
		session.ended?.invoke() ?: run {
			nav.train.session = null
			session.finish()
		}
	}
	val item = session.current ?: return
	val e = item.exercise
	val sets = session.logged[session.index]
	Column(Modifier.fillMaxSize().background(Theme.colors.bg).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.size(36.dp).clip(CircleShape).clickable { end() }, contentAlignment = Alignment.Center) { Glyph("close", 22f) }
			val secs = (now - session.start) / 1000
			Text("%d:%02d".format(secs / 60, secs % 60), color = Theme.colors.muted, style = Theme.text(13f))
			Box(Modifier.weight(1f))
			val b = bpm
			if (b != null && b > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Glyph("heart_pulse", 16f, Metric.heart)
				Text("$b", color = Metric.heart, style = Theme.text(13f, 600))
			}
			if (onPc) Box(Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 10.dp, vertical = 4.dp)) {
				Text("On the PC", color = Theme.colors.muted, style = Theme.text(11.5f, 600))
			}
		}
		Row(Modifier.padding(top = 14.dp, bottom = 22.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			session.items.forEachIndexed { i, it ->
				val full = session.logged[i].size >= it.exercise.sets
				val color = when {
					i == session.index -> Theme.colors.primary
					full -> Theme.colors.green
					else -> Theme.colors.surface3
				}
				Box(Modifier.weight(1f).height(18.dp).clickable { session.go(i) }, contentAlignment = Alignment.Center) {
					Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
				}
			}
		}
		dev.pshell.lib.ui.Kicker("Exercise ${session.index + 1} of ${session.items.size}")
		Text(
			item.name, Modifier.padding(vertical = 4.dp).clickable {
				val ladder = e.ladder ?: Ladders.ladderOf(e.id)?.key
				if (ladder != null) nav.push(Page.Levels(ladder, (e.group ?: Group.CORE).key))
			},
			color = Theme.colors.fg, style = Theme.text(30f, 750, (-0.9).sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
		)
		Text(target(e.sets, e.reps, e.kg, e.hold), color = Theme.colors.muted, style = Theme.text(14f))
		// how to do it right, for every exercise; during the rest already the next one's
		FormCard(app, e.id, { nav.sheet = Sheet.Form(e.id) }, Modifier.padding(top = 14.dp))
		val resting = restUntil > now
		Box(Modifier.padding(top = 16.dp, bottom = 14.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
			val total = (e.rest * 1000L).coerceAtLeast(1)
			val left = (restUntil - now).coerceAtLeast(0)
			val track = Theme.colors.surface3
			val fill = Theme.colors.primary
			Canvas(Modifier.size(150.dp)) {
				val stroke = 12.dp.toPx()
				val box = Size(size.width - stroke, size.height - stroke)
				drawArc(track, 0f, 360f, false, Offset(stroke / 2, stroke / 2), box, style = Stroke(stroke))
				if (resting) drawArc(fill, -90f, 360f * left / total, false, Offset(stroke / 2, stroke / 2), box, style = Stroke(stroke, cap = StrokeCap.Round))
			}
			Column(horizontalAlignment = Alignment.CenterHorizontally) {
				if (resting) {
					val s = (left + 999) / 1000
					Text("%d:%02d".format(s / 60, s % 60), color = Theme.colors.fg, style = Theme.text(42f, 750, (-1.5).sp))
					Text("Rest · next set ${sets.size + 1}", color = Theme.colors.muted, style = Theme.text(12f))
				} else {
					Text("${minOf(sets.size + 1, e.sets)}", color = Theme.colors.fg, style = Theme.text(42f, 750, (-1.5).sp))
					Text("Set of ${e.sets}", color = Theme.colors.muted, style = Theme.text(12f))
				}
			}
		}
		Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
				for (n in 0 until maxOf(e.sets, sets.size)) {
					val logged = sets.getOrNull(n)
					val cur = logged == null && n == sets.size
					Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (cur) Theme.colors.surface2 else Theme.colors.surface).padding(horizontal = 10.dp, vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text("Set ${n + 1}", Modifier.width(52.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
						if (cur) {
							Stepper(session.reps.toString(), if (e.hold) "s" else "reps", Modifier.weight(1f), { session.reps = (session.reps - if (e.hold) 5 else 1).coerceAtLeast(1) }) {
								session.reps += if (e.hold) 5 else 1
							}
							if (e.kg > 0 || session.kg > 0) Stepper(kg(session.kg), "kg", Modifier.weight(1f), { session.kg = (session.kg - step(app, e.id)).coerceAtLeast(0.0) }) {
								session.kg += step(app, e.id)
							} else Box(Modifier.weight(1f))
						} else {
							val shown = logged
							Value((shown?.reps ?: e.reps).toString(), if (e.hold) "s" else "reps", Modifier.weight(1f))
							if (e.kg > 0 || (shown?.kg ?: 0.0) > 0) Value(kg(shown?.kg ?: e.kg), "kg", Modifier.weight(1f)) else Box(Modifier.weight(1f))
						}
						Box(
							Modifier.size(28.dp).clip(CircleShape).background(if (logged != null) Theme.colors.green.copy(alpha = 0.18f) else Theme.colors.surface3),
							contentAlignment = Alignment.Center,
						) { Glyph("check", 17f, if (logged != null) Theme.colors.green else Theme.colors.faint) }
					}
				}
			}
		}
		Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Btn("+30 s", { session.more() }, Modifier.weight(1f), primary = false, height = 54.dp, enabled = resting)
			Btn("Set done", { session.setDone() }, Modifier.weight(2f), icon = "skip_next", height = 54.dp)
		}
	}
}

private fun step(app: App, id: String): Double =
	app.repo.train.library[id]?.let(dev.pshell.health.train.StartWeights::step)?.takeIf { it > 0 } ?: 1.0

fun target(sets: Int, reps: Int, kg: Double, hold: Boolean): String =
	"$sets × ${if (hold) "$reps s" else "$reps"}" + if (kg > 0) " · ${kg(kg)} kg" else ""

@Composable
private fun Value(value: String, unit: String, modifier: Modifier) {
	Row(modifier, verticalAlignment = Alignment.Bottom) {
		Text(value, color = Theme.colors.fg, style = Theme.text(14f, 600))
		Text(" $unit", color = Theme.colors.muted, style = Theme.text(12f))
	}
}

@Composable
private fun Stepper(value: String, unit: String, modifier: Modifier, minus: () -> Unit, plus: () -> Unit) {
	Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		Box(Modifier.size(26.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = minus), contentAlignment = Alignment.Center) { Glyph("minus", 15f) }
		Row(verticalAlignment = Alignment.Bottom) {
			Text(value, color = Theme.colors.fg, style = Theme.text(14f, 600))
			Text(" $unit", color = Theme.colors.muted, style = Theme.text(11f))
		}
		Box(Modifier.size(26.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = plus), contentAlignment = Alignment.Center) { Glyph("plus", 15f) }
	}
}

private val TAGS = listOf(
	Triple(Tags.SORE, "Sore", "arm_flex_outline"), Triple(Tags.TIRED, "Tired", "battery_low"), Triple(Tags.HEADACHE, "Headache", "head_alert_outline"),
	Triple(Tags.SLEPT_BADLY, "Slept badly", "sleep_off"), Triple(Tags.STRESSED, "Stressed", "weather_lightning"), Triple(Tags.ILL, "Ill", "emoticon_sick_outline"),
	Triple(Tags.JOINT, "Joint pain", "bone"), Triple(Tags.LITTLE_TIME, "Little time", "timer_sand"), Triple(Tags.NO_DRIVE, "No drive", "emoticon_neutral_outline"),
	Triple(Tags.GREAT, "Great", "emoticon_happy_outline"),
)

private val MUSCLES = listOf("legs" to "Legs", "glutes" to "Glutes", "back" to "Back", "chest" to "Chest", "shoulders" to "Shoulders", "arms" to "Arms", "core" to "Core")

/** How I feel: tags (muscles only after Sore); it decides itself whether the plan changes. */
@Composable
fun FeelPage(app: App, nav: Nav) {
	val train = app.repo.train
	val version by app.repo.version.collectAsState()
	val trainer = remember(version) { train.trainer() }
	val before = remember { trainer.feeling }
	var tags by remember { mutableStateOf(before?.tags ?: emptySet()) }
	var muscles by remember { mutableStateOf(before?.muscles ?: emptySet()) }
	var sleep by remember { mutableIntStateOf(450) }
	var quality by remember { mutableStateOf<String?>(null) }
	val watched = remember(version) { train.vitals() }
	val vitals = if (watched.watch) watched else train.vitals(sleep, quality)
	val headaches = remember(version) { train.headaches() }
	val (decision, puts) = remember(trainer, tags, muscles, vitals) { trainer.feel(tags, muscles, vitals, headaches) }
	Screen {
		SubHead("How do you feel?", nav)
		if (watched.watch) {
			val parts = buildList {
				vitals.sleep?.let { add("Sleep ${Format.hm(it)}") }
				vitals.hrv?.let { add("HRV ${Math.round(it)}" + if (vitals.lowHrv) " (low)" else "") }
				vitals.resting?.let { add("resting HR ${Math.round(it)}") }
			}
			if (parts.isNotEmpty()) Muted(parts.joinToString(" · "), Modifier.padding(start = 4.dp, bottom = 12.dp))
		} else {
			Panel(tight = true) {
				Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
					Text("Sleep last night", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f))
					Stepper(Format.hm(sleep), "", Modifier, { sleep = (sleep - 15).coerceAtLeast(0) }) { sleep = (sleep + 15).coerceAtMost(14 * 60) }
				}
				Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Text("Sleep quality", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f))
					for ((key, label) in listOf("bad" to "Bad", "okay" to "Okay", "good" to "Good")) Pill(label, quality == key) { quality = if (quality == key) null else key }
				}
			}
		}
		Chips {
			for ((key, label, icon) in TAGS) {
				val on = key in tags
				Row(
					Modifier.height(34.dp).clip(CircleShape).background(if (on) Theme.colors.amber.copy(alpha = 0.16f) else Theme.colors.surface2)
						.clickable { tags = if (on) tags - key else tags + key }.padding(horizontal = 12.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
				) {
					Glyph(icon, 16f, if (on) Theme.colors.amber else Theme.colors.muted)
					Text(label, color = if (on) Theme.colors.amber else Theme.colors.fg, style = Theme.text(13f))
				}
			}
		}
		if (Tags.SORE in tags) Chips {
			for ((key, label) in MUSCLES) {
				val on = key in muscles
				Box(
					Modifier.clip(CircleShape).background(if (on) Theme.colors.red.copy(alpha = 0.15f) else Theme.colors.surface2)
						.clickable { muscles = if (on) muscles - key else muscles + key }.padding(horizontal = 11.dp, vertical = 6.dp),
				) { Text(label, color = if (on) Theme.colors.red else Theme.colors.muted, style = Theme.text(12.5f)) }
			}
		}
		Column(Modifier.padding(bottom = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
			val (tag, color) = if (decision.changes) "PLAN CHANGED" to Theme.colors.amber else "NO CHANGE" to Theme.colors.green
			Box(Modifier.padding(bottom = 6.dp).clip(CircleShape).background(color.copy(alpha = 0.17f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
				Text(tag, color = color, style = Theme.text(10.5f, 700, 0.6.sp))
			}
			Text(decision.what, color = Theme.colors.fg, style = Theme.text(14.5f, 700))
			Text(decision.why, Modifier.padding(top = 2.dp), color = Theme.colors.fg, style = Theme.text(13f))
		}
		Btn("Done", {
			train.apply(puts)
			nav.pop()
		}, Modifier.fillMaxWidth(), height = 50.dp)
		if (decision.changes) Text(
			"Keep my plan anyway",
			Modifier.fillMaxWidth().clickable {
				train.apply(puts)
				train.apply(train.trainer().keepAnyway())
				nav.pop()
			}.padding(vertical = 12.dp),
			color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center,
		)
	}
}
