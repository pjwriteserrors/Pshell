package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.Coach
import dev.pshell.health.data.Format
import dev.pshell.health.data.PcCoach
import dev.pshell.health.train.Coaching
import dev.pshell.health.train.PlanExercise
import dev.pshell.health.train.obj
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.health.train.Group
import dev.pshell.health.train.Ladders
import dev.pshell.health.train.Posture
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
class Session(private val app: App, val start: Long, val name: String, items: List<Trainer.Item>, val source: String = "plan", private val live: Boolean = true) {
	val items = mutableStateListOf(*items.toTypedArray())

	/** warm (warm-up and the ramp-up set), train, cool, extra – from the items' tags */
	fun phase(i: Int): String = when (items.getOrNull(i)?.exercise?.tag) {
		"warm", "ramp" -> "warm"
		"cool" -> "cool"
		"extra" -> "extra"
		else -> "train"
	}

	/** the items of a phase left out ("Skip warm-up") */
	val skipped = mutableStateListOf<Int>()
	val logged = mutableStateListOf<List<LoggedSet>>().also { list -> repeat(items.size) { list.add(emptyList()) } }
	var index by mutableIntStateOf(0)
	var restUntil by mutableLongStateOf(0L)
		private set

	/** seconds the running rest is long (with +30 s) */
	var restTotal by mutableIntStateOf(0)
		private set
	/** since when the workout is paused, 0 while it runs; it opens paused until "Start" */
	var pausedAt by mutableLongStateOf(start)
		private set

	/** not started yet: the clock, heart rate and sets wait for "Start" */
	var waiting by mutableStateOf(true)
		private set

	/** the pauses before the running one, ms */
	var pausedMs by mutableLongStateOf(0L)
		private set

	/** ms of rest left when the pause came; it runs on after it */
	var restHeld by mutableLongStateOf(0L)
		private set
	val paused: Boolean get() = pausedAt > 0

	/** a hold running ("Hold 30 s"): from when, until when; 0 without one */
	var holdFrom by mutableLongStateOf(0L)
		private set
	var holdUntil by mutableLongStateOf(0L)
		private set
	private var holdJob: Job? = null

	/** ms trained so far, the pauses left out */
	fun active(now: Long = System.currentTimeMillis()): Long = now - start - pausedMs - if (paused) now - pausedAt else 0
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
	val done: Boolean get() = items.indices.all { it in skipped || logged[it].size >= items[it].exercise.sets }

	private fun open(i: Int) = i !in skipped && logged[i].size < items[i].exercise.sets

	/** The rest of the current phase left out; on to the next one. */
	fun skipPhase() {
		val p = phase(index)
		items.indices.filter { phase(it) == p && logged[it].isEmpty() }.forEach { if (it !in skipped) skipped += it }
		val next = items.indices.firstOrNull { open(it) }
		if (next != null) go(next) else ended?.invoke()
	}

	init {
		if (live) connect()
	}

	private fun connect() {
		// kept on the phone as it goes, so an update or Android ending the app loses nothing:
		// the Plan tab offers it back as if parked (the time away a pause)
		jobs += app.scope.launch(Dispatchers.Main) {
			snapshotFlow { key() to waiting }.collect { (_, wait) -> if (!wait && !released) Parked.save(app, state()) }
		}
		jobs += app.scope.launch(Dispatchers.Main) {
			while (true) {
				delay(30_000)
				if (!waiting && !released) Parked.save(app, state())
			}
		}
		val hr = Coach.hr
		if (watch) {
			hr.start()
			jobs += app.scope.launch { hr.bpm.collect { b -> if (b != null && b > 0 && !paused) synchronized(beats) { beats += b } } }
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
	private fun key(): Any = listOf(index, reps, kg, restUntil, restTotal, logged.map { it.size }, items.size, pausedAt, restHeld, holdUntil)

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
		restLeft = if (paused) restHeld else (restUntil - now).coerceAtLeast(0),
		hr = Coach.hr.bpm.value,
		playlist = features.playlist,
		restTotal = restTotal,
		paused = paused,
		pausedFor = if (paused) now - pausedAt else 0,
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
		if (paused) return
		val item = current ?: return
		val now = System.currentTimeMillis()
		pressed = now
		// a hold ended early counts the seconds it lasted
		val held = if (holdUntil > now) ((now - holdFrom + 500) / 1000).toInt().coerceAtLeast(1) else reps
		stopHold()
		logged[index] = logged[index] + LoggedSet(held, kg, Coach.hr.bpm.value, now)
		if (logged[index].size >= item.exercise.sets) {
			val next = items.indices.firstOrNull { it > index && open(it) } ?: items.indices.firstOrNull { open(it) }
			if (next != null) go(next)
		}
		if (done) rest(0L, 0) else rest(now + item.exercise.rest * 1000L, item.exercise.rest)
		if (watch) Coach.hr.buzz(Buzz.Kind.SET_DONE)
		if (done) ended?.invoke()
	}

	/** The main button: a hold starts its countdown, anything else is "set done". */
	fun primary() {
		val item = current ?: return
		if (item.exercise.hold && holdUntil == 0L) hold() else setDone()
	}

	/** "Hold 30 s": the rest ends, the hold counts down and logs itself at 0. */
	fun hold() {
		if (paused || released) return
		val now = System.currentTimeMillis()
		pressed = now
		rest(0L, 0)
		val until = now + reps * 1000L
		holdFrom = now
		holdUntil = until
		holdJob?.cancel()
		holdJob = app.scope.launch(Dispatchers.Main) {
			delay(until - System.currentTimeMillis())
			if (holdUntil == until) setDone()
		}
	}

	private fun stopHold() {
		holdJob?.cancel()
		holdJob = null
		holdFrom = 0
		holdUntil = 0
	}

	/** +30 s to the rest that runs */
	fun more() {
		if (!paused && restUntil > System.currentTimeMillis()) rest(restUntil + 30_000, restTotal + 30)
	}

	/** the rest is over now (no buzz: whoever skipped it knows) */
	fun skip() {
		if (!paused && restUntil > 0) rest(0L, 0)
	}

	/** Out of the counting (time, kcal, heart rate) until [resume]; a running rest stands still. */
	fun pause() {
		if (released || paused) return
		val now = System.currentTimeMillis()
		restJob?.cancel()
		stopHold()
		restHeld = (restUntil - now).coerceAtLeast(0)
		restUntil = 0
		pausedAt = now
	}

	fun resume() {
		if (released || !paused) return
		waiting = false
		val now = System.currentTimeMillis()
		pausedMs += now - pausedAt
		pausedAt = 0
		val held = restHeld
		restHeld = 0
		if (held > 0) rest(now + held, restTotal) else restTotal = 0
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
			Coaching.Action.DONE -> primary()
			Coaching.Action.MORE -> more()
			Coaching.Action.SKIP -> skip()
			Coaching.Action.END -> ended?.invoke()
			Coaching.Action.PAUSE -> pause()
			Coaching.Action.RESUME -> resume()
		}
	}

	/** The watch's music buttons: play, pause, next log a set (a repeat within [Coaching.PRESS_GAP] does not); in a pause they go on. */
	private fun watchButton(name: String): Boolean {
		if (released || !Coaching.button(name)) return false
		val now = System.currentTimeMillis()
		if (paused) {
			pressed = now
			resume()
		} else if (now - pressed >= Coaching.PRESS_GAP) primary()
		return true
	}

	fun fields(): Map<String, Any?> {
		val hr = synchronized(beats) { beats.toList() }
		return mapOf(
			"day" to dayOfMs(start).toString(),
			"name" to name,
			"end" to System.currentTimeMillis(),
			"paused_ms" to (pausedMs + if (paused) System.currentTimeMillis() - pausedAt else 0).takeIf { it > 0 },
			"source" to source,
			"stretch" to items.indices.filter { phase(it) != "train" && logged[it].isNotEmpty() }.map { i ->
				val e = items[i].exercise
				mapOf(
					"id" to e.id, "phase" to e.tag, "hold" to e.hold.takeIf { it },
					"sets" to logged[i].map { s -> mapOf("reps" to s.reps, "kg" to s.kg.takeIf { it > 0 }, "at" to s.at).filterValues { it != null } },
				).filterValues { it != null }
			}.takeIf { it.isNotEmpty() },
			"exercises" to items.indices.filter { phase(it) == "train" && logged[it].isNotEmpty() }.map { i ->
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

	/** the watch and the PCs let go, nothing saved */
	private fun release(): Boolean {
		if (released) return false
		released = true
		restJob?.cancel()
		stopHold()
		jobs.forEach { it.cancel() }
		if (live) {
			pc?.stop()
			if (watch) {
				if (Coach.button === button) Coach.button = null
				Coach.hr.line(null)
				Coach.hr.stop()
			}
		}
		return true
	}

	val sets: Int get() = logged.sumOf { it.size }

	/** "3 of 6 exercises": the exercises with a set of the training (all items for a stretching session) */
	fun progress(): Pair<Int, Int> {
		val counted = items.indices.filter { phase(it) == "train" || phase(it) == "extra" }
		return counted.count { logged[it].isNotEmpty() } to counted.size
	}

	/** "Continue later": kept on the phone ([Parked]) as it is now, the watch and the PCs let go. */
	fun park() {
		Parked.save(app, state())
		release()
	}

	/** what [Parked] keeps: enough to go on where it stood */
	private fun state(): Map<String, Any?> {
		val now = System.currentTimeMillis()
		return mapOf(
			"start" to start, "name" to name, "source" to source, "index" to index, "at" to now,
			"paused_ms" to pausedMs + if (paused) now - pausedAt else 0,
			"items" to items.map { it.exercise.fields() + ("name" to it.name) },
			"logged" to logged.map { l -> l.map { s -> mapOf("reps" to s.reps, "kg" to s.kg, "hr" to s.hr, "at" to s.at).filterValues { it != null } } },
			"skipped" to skipped.toList(),
			"beats" to synchronized(beats) { beats.toList() },
		)
	}

	/** gone without a trace */
	fun discard() {
		release()
		Parked.clear(app)
	}

	/** Saved (when a set was logged), the watch and the PCs let go; the level-ups as a message. */
	fun finish() {
		if (!release()) return
		Parked.clear(app)
		if (logged.all { it.isEmpty() }) return
		val train = app.repo.train
		val (puts, events) = train.trainer().finish(start, fields())
		train.apply(puts)
		app.repo.say(if (events.isEmpty()) tr("Workout saved") else events.joinToString(" · ") { tr("%s level %d", tr(it.group.label), it.to) })
	}

	companion object {
		fun start(app: App, today: Trainer.Today): Session = Session(app, System.currentTimeMillis(), today.name, today.warm + today.items + today.cool)

		/** A booked stretching session on its own. */
		fun extra(app: App, name: String, items: List<Trainer.Item>): Session = Session(app, System.currentTimeMillis(), name, items, "stretch")

		/** A parked one back ([live]: with the watch and the PCs); it waits for "Start", the time away counts as a pause. */
		fun restore(app: App, o: dev.pshell.health.train.Fields, live: Boolean = true): Session? {
			val library = app.repo.train.library
			val items = o["items"].list.map { it.obj() }.map { Trainer.Item(PlanExercise.of(it, library), it["name"].str, null) }
			if (items.isEmpty()) return null
			val s = Session(app, o["start"].num?.toLong() ?: return null, o["name"].str, items, o["source"].str.ifEmpty { "plan" }, live)
			o["logged"].list.forEachIndexed { i, l ->
				if (i < s.logged.size) s.logged[i] = l.list.map { it.obj() }.map { x ->
					LoggedSet(x["reps"].num?.toInt() ?: 0, x["kg"].num ?: 0.0, x["hr"].num?.toInt(), x["at"].num?.toLong() ?: 0L)
				}
			}
			o["skipped"].list.mapNotNull { it.num?.toInt() }.filter { it in items.indices }.forEach { s.skipped += it }
			synchronized(s.beats) { s.beats += o["beats"].list.mapNotNull { it.num?.toInt() } }
			s.pausedMs = o["paused_ms"].num?.toLong() ?: 0L
			s.pausedAt = o["at"].num?.toLong()?.takeIf { it > 0 } ?: System.currentTimeMillis()
			s.go(o["index"].num?.toInt() ?: 0)
			return s
		}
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
		nav.sheet = Sheet.StopWorkout
	}
	val item = session.current ?: return
	val e = item.exercise
	val sets = session.logged[session.index]
	Column(Modifier.fillMaxSize().background(Theme.colors.bg).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.size(36.dp).clip(CircleShape).clickable { end() }, contentAlignment = Alignment.Center) { Glyph("close", 22f) }
			val paused = session.paused && !session.waiting
			val secs = session.active(now) / 1000
			Text("%d:%02d".format(secs / 60, secs % 60), color = if (paused) Theme.colors.amber else Theme.colors.muted, style = Theme.text(13f))
			Box(Modifier.weight(1f))
			val b = bpm
			if (b != null && b > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Glyph("heart_pulse", 16f, Metric.heart)
				Text("$b", color = Metric.heart, style = Theme.text(13f, 600))
			}
			if (onPc) Box(Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 10.dp, vertical = 4.dp)) {
				Text(tr("On the PC"), color = Theme.colors.muted, style = Theme.text(11.5f, 600))
			}
			if (!session.waiting) Box(
				Modifier.size(36.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { if (paused) session.resume() else session.pause() },
				contentAlignment = Alignment.Center,
			) { Glyph(if (paused) "play" else "pause", 19f, if (paused) Theme.colors.amber else Theme.colors.fg) }
		}
		val dim = Modifier.alpha(if (session.paused && !session.waiting) 0.35f else 1f)
		Row(Modifier.padding(top = 14.dp, bottom = 22.dp).fillMaxWidth().then(dim), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			session.items.forEachIndexed { i, it ->
				val full = session.logged[i].size >= it.exercise.sets
				val stretch = session.phase(i) != "train"
				val color = when {
					i == session.index -> if (stretch) Metric.stretch else Theme.colors.primary
					full -> if (stretch) Metric.stretch.copy(alpha = 0.5f) else Theme.colors.green
					i in session.skipped -> Theme.colors.surface2
					else -> Theme.colors.surface3
				}
				Box(Modifier.weight(1f).height(18.dp).clickable { session.go(i) }, contentAlignment = Alignment.Center) {
					Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
				}
			}
		}
		val phase = session.phase(session.index)
		val inPhase = session.items.indices.filter { session.phase(it) == phase }
		val phaseName = when (phase) {
			"warm" -> tr("Warm-up")
			"cool" -> tr("Cool-down")
			"extra" -> session.name
			else -> tr("Exercise")
		}
		Column(dim) {
			dev.pshell.lib.ui.Kicker(tr("%s %d of %d", phaseName, inPhase.indexOf(session.index) + 1, inPhase.size))
			Text(
				item.name, Modifier.padding(vertical = 4.dp).clickable {
					val ladder = e.ladder ?: Ladders.ladderOf(e.id)?.key
					if (ladder != null) nav.push(Page.Levels(ladder, (e.group ?: Group.CORE).key))
				},
				color = Theme.colors.fg, style = Theme.text(30f, 750, (-0.9).sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
			)
			Text(target(e.sets, e.reps, e.kg, e.hold), color = Theme.colors.muted, style = Theme.text(14f))
			val equipment = remember(e.id) { app.repo.train.library[e.id]?.equipment }
			val weights = remember(session) { dev.pshell.health.train.Profile.of(app.repo.training.get("profile")).weights }
			val barbell = equipment == "barbell"
			val side = if (barbell || equipment == "dumbbell") weights.side(barbell, session.kg) else null
			if (side != null && session.kg > 0) Row(
				Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 9.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Glyph(if (barbell) "weight_lifter" else "dumbbell", 17f, Theme.colors.primary)
				Text(plateText(side, barbell), color = Theme.colors.fg, style = Theme.text(13f))
			}
		}
		val trainer = remember(session) { app.repo.train.trainer() }
		val cue = if (phase == "train" && trainer.profile.posture.isNotEmpty()) trainer.library[e.id]?.let(Posture::cue) else null
		if (cue != null) Row(
			Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Metric.posture.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 9.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Glyph("human_male_height", 17f, Metric.posture)
			Text(cue, color = Theme.colors.fg, style = Theme.text(13f))
		}
		// how to do it right, for every exercise; during the rest already the next one's
		FormCard(app, e.id, { nav.sheet = Sheet.Form(e.id) }, Modifier.padding(top = 14.dp))
		val waiting = session.waiting
		val paused = session.paused && !waiting
		val resting = restUntil > now
		val holding = session.holdUntil > 0
		Box(Modifier.padding(top = 16.dp, bottom = 14.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
			val total = (e.rest * 1000L).coerceAtLeast(1)
			val left = (restUntil - now).coerceAtLeast(0)
			val track = Theme.colors.surface3
			val fill = if (paused) Theme.colors.amber else Theme.colors.primary
			Canvas(Modifier.size(150.dp)) {
				val stroke = 12.dp.toPx()
				val box = Size(size.width - stroke, size.height - stroke)
				drawArc(track, 0f, 360f, false, Offset(stroke / 2, stroke / 2), box, style = Stroke(stroke))
				if (paused) drawArc(fill, -90f, 360f, false, Offset(stroke / 2, stroke / 2), box, style = Stroke(stroke))
				else if (holding) {
					val length = (session.holdUntil - session.holdFrom).coerceAtLeast(1)
					val gone = (now - session.holdFrom).coerceIn(0, length)
					drawArc(fill, -90f, 360f * (length - gone) / length, false, Offset(stroke / 2, stroke / 2), box, style = Stroke(stroke, cap = StrokeCap.Round))
				} else if (resting) drawArc(fill, -90f, 360f * left / total, false, Offset(stroke / 2, stroke / 2), box, style = Stroke(stroke, cap = StrokeCap.Round))
			}
			Column(horizontalAlignment = Alignment.CenterHorizontally) {
				if (paused) {
					val s = (now - session.pausedAt).coerceAtLeast(0) / 1000
					val held = (session.restHeld + 999) / 1000
					Text("%d:%02d".format(s / 60, s % 60), color = Theme.colors.amber, style = Theme.text(42f, 750, (-1.5).sp))
					Text(if (held > 0) tr("Paused · rest %d:%02d left", held / 60, held % 60) else tr("Paused"), color = Theme.colors.muted, style = Theme.text(12f))
				} else if (holding) {
					val s = ((session.holdUntil - now).coerceAtLeast(0) + 999) / 1000
					Text("%d:%02d".format(s / 60, s % 60), color = Theme.colors.fg, style = Theme.text(42f, 750, (-1.5).sp))
					Text(tr("Hold · set %d", sets.size + 1), color = Theme.colors.muted, style = Theme.text(12f))
				} else if (resting) {
					val s = (left + 999) / 1000
					Text("%d:%02d".format(s / 60, s % 60), color = Theme.colors.fg, style = Theme.text(42f, 750, (-1.5).sp))
					Text(tr("Rest · next set %d", sets.size + 1), color = Theme.colors.muted, style = Theme.text(12f))
				} else {
					Text("${minOf(sets.size + 1, e.sets)}", color = Theme.colors.fg, style = Theme.text(42f, 750, (-1.5).sp))
					Text(tr("Set of %d", e.sets), color = Theme.colors.muted, style = Theme.text(12f))
				}
			}
		}
		Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).then(dim)) {
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
				for (n in 0 until maxOf(e.sets, sets.size)) {
					val logged = sets.getOrNull(n)
					val cur = logged == null && n == sets.size
					Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (cur) Theme.colors.surface2 else Theme.colors.surface).padding(horizontal = 10.dp, vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(tr("Set %d", n + 1), Modifier.width(52.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
						if (cur) {
							Stepper(session.reps.toString(), if (e.hold) "s" else tr("reps"), Modifier.weight(1f), { session.reps = (session.reps - if (e.hold) 5 else 1).coerceAtLeast(1) }) {
								session.reps += if (e.hold) 5 else 1
							}
							if (e.kg > 0 || session.kg > 0 || weighted(app, e.id)) KgStepper(session.kg, step(app, e.id), remember(e.id) { loads(app, e.id) }, Modifier.weight(1f)) { session.kg = it }
							else Box(Modifier.weight(1f))
						} else {
							val shown = logged
							Value((shown?.reps ?: e.reps).toString(), if (e.hold) "s" else tr("reps"), Modifier.weight(1f))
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
		if (waiting) Btn(tr("Start"), { session.resume() }, Modifier.padding(top = 12.dp).fillMaxWidth(), icon = "play", height = 54.dp)
		else if (paused) Btn(tr("Resume"), { session.resume() }, Modifier.padding(top = 12.dp).fillMaxWidth(), icon = "play", height = 54.dp)
		else Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			if ((phase == "warm" || phase == "cool") && !resting && !holding) Btn(if (phase == "warm") tr("Skip warm-up") else tr("Skip cool-down"), { session.skipPhase() }, Modifier.weight(1f), primary = false, height = 54.dp)
			else Btn(tr("+30 s"), { session.more() }, Modifier.weight(1f), primary = false, height = 54.dp, enabled = resting)
			when {
				resting -> Btn(tr("Skip rest"), { session.skip() }, Modifier.weight(2f), icon = "skip_next", height = 54.dp)
				holding -> Btn(tr("Done"), { session.setDone() }, Modifier.weight(2f), icon = "check", height = 54.dp)
				e.hold -> Btn(tr("Hold %d s", session.reps), { session.hold() }, Modifier.weight(2f), icon = "play", height = 54.dp)
				else -> Btn(if (e.rest > 0) tr("Done · rest") else tr("Done"), { session.setDone() }, Modifier.weight(2f), icon = "skip_next", height = 54.dp)
			}
		}
	}
}

/** kg per tap: 1 for dumbbells (any weight in between can be typed), else the plan's step */
private fun step(app: App, id: String): Double {
	val e = app.repo.train.library[id] ?: return 1.0
	return if (e.equipment == "dumbbell") 1.0 else dev.pshell.health.train.StartWeights.step(e).takeIf { it > 0 } ?: 1.0
}

/** the loads the weights at home make for it (profile `weights`), null when unknown */
private fun loads(app: App, id: String): List<Double>? {
	val e = app.repo.train.library[id] ?: return null
	return dev.pshell.health.train.StartWeights.options(e, dev.pshell.health.train.Profile.of(app.repo.training.get("profile")))
}

/** lifted with a weight: dumbbells, kettlebells, a bar, a cable or a machine */
private fun weighted(app: App, id: String): Boolean = app.repo.train.library[id]?.let(dev.pshell.health.train.StartWeights::step)?.let { it > 0 } == true

fun target(sets: Int, reps: Int, kg: Double, hold: Boolean): String =
	"$sets × ${if (hold) "$reps s" else "$reps"}" + if (kg > 0) " · ${kg(kg)} kg" else ""

@Composable
private fun Value(value: String, unit: String, modifier: Modifier) {
	Row(modifier, verticalAlignment = Alignment.Bottom) {
		Text(value, color = Theme.colors.fg, style = Theme.text(14f, 600))
		Text(" $unit", color = Theme.colors.muted, style = Theme.text(12f))
	}
}

/** − kg +, the number typed in as well */
@Composable
private fun KgStepper(value: Double, step: Double, loads: List<Double>?, modifier: Modifier, onChange: (Double) -> Unit) {
	var text by remember(value) { mutableStateOf(kg(value)) }
	Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		Box(
			Modifier.size(26.dp).clip(CircleShape).background(Theme.colors.surface3).clickable {
				if (loads != null) dev.pshell.health.train.Weights.lighter(loads, value)?.let(onChange)
				else onChange((Math.ceil(value / step - 1e-6) * step - step).coerceAtLeast(0.0))
			},
			contentAlignment = Alignment.Center,
		) { Glyph("minus", 15f) }
		Row(verticalAlignment = Alignment.Bottom) {
			BasicTextField(
				text, { t ->
					val clean = t.replace(',', '.').filter { it.isDigit() || it == '.' }.take(5)
					text = clean
					clean.toDoubleOrNull()?.let { onChange(it.coerceIn(0.0, 500.0)) }
				},
				Modifier.width(36.dp), singleLine = true, textStyle = Theme.text(14f, 600).copy(color = Theme.colors.fg, textAlign = TextAlign.End),
				keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cursorBrush = SolidColor(Theme.colors.primary),
			)
			Text(" kg", color = Theme.colors.muted, style = Theme.text(11f))
		}
		Box(
			Modifier.size(26.dp).clip(CircleShape).background(Theme.colors.surface3).clickable {
				if (loads != null) dev.pshell.health.train.Weights.heavier(loads, value)?.let(onChange)
				else onChange(Math.floor(value / step + 1e-6) * step + step)
			},
			contentAlignment = Alignment.Center,
		) { Glyph("plus", 15f) }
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
		SubHead(tr("How do you feel?"), nav)
		if (watched.watch) {
			val parts = buildList {
				vitals.sleep?.let { add(tr("Sleep %s", Format.hm(it))) }
				vitals.hrv?.let { add(if (vitals.lowHrv) tr("HRV %d (low)", Math.round(it)) else tr("HRV %d", Math.round(it))) }
				vitals.resting?.let { add(tr("resting HR %d", Math.round(it))) }
			}
			if (parts.isNotEmpty()) Muted(parts.joinToString(" · "), Modifier.padding(start = 4.dp, bottom = 12.dp))
		} else {
			Panel(tight = true) {
				Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
					Text(tr("Sleep last night"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f))
					Stepper(Format.hm(sleep), "", Modifier, { sleep = (sleep - 15).coerceAtLeast(0) }) { sleep = (sleep + 15).coerceAtMost(14 * 60) }
				}
				Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Text(tr("Sleep quality"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f))
					for ((key, label) in listOf("bad" to "Bad", "okay" to "Okay", "good" to "Good")) Pill(tr(label), quality == key) { quality = if (quality == key) null else key }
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
					Text(tr(label), color = if (on) Theme.colors.amber else Theme.colors.fg, style = Theme.text(13f))
				}
			}
		}
		if (Tags.SORE in tags) Chips {
			for ((key, label) in MUSCLES) {
				val on = key in muscles
				Box(
					Modifier.clip(CircleShape).background(if (on) Theme.colors.red.copy(alpha = 0.15f) else Theme.colors.surface2)
						.clickable { muscles = if (on) muscles - key else muscles + key }.padding(horizontal = 11.dp, vertical = 6.dp),
				) { Text(tr(label), color = if (on) Theme.colors.red else Theme.colors.muted, style = Theme.text(12.5f)) }
			}
		}
		Column(Modifier.padding(bottom = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
			val (tag, color) = if (decision.changes) tr("PLAN CHANGED") to Theme.colors.amber else tr("NO CHANGE") to Theme.colors.green
			Box(Modifier.padding(bottom = 6.dp).clip(CircleShape).background(color.copy(alpha = 0.17f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
				Text(tag, color = color, style = Theme.text(10.5f, 700, 0.6.sp))
			}
			Text(decision.what, color = Theme.colors.fg, style = Theme.text(14.5f, 700))
			Text(decision.why, Modifier.padding(top = 2.dp), color = Theme.colors.fg, style = Theme.text(13f))
		}
		Btn(tr("Done"), {
			train.apply(puts)
			nav.pop()
		}, Modifier.fillMaxWidth(), height = 50.dp)
		if (decision.changes) Text(
			tr("Keep my plan anyway"),
			Modifier.fillMaxWidth().clickable {
				train.apply(puts)
				train.apply(train.trainer().keepAnyway())
				nav.pop()
			}.padding(vertical = 12.dp),
			color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center,
		)
	}
}

/**
 * The workout parked with "Continue later", on the phone only (prefs
 * `workout`): kept when Android ends the app, until it is resumed, ended
 * or thrown away. One at a time.
 */
object Parked {
	private var loaded = false
	private var state by mutableStateOf<dev.pshell.health.train.Fields?>(null)

	private fun prefs(app: App) = app.getSharedPreferences("workout", android.content.Context.MODE_PRIVATE)

	fun get(app: App): dev.pshell.health.train.Fields? {
		if (!loaded) {
			loaded = true
			state = prefs(app).getString("parked", null)?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject }.getOrNull() }
		}
		return state
	}

	fun save(app: App, fields: Map<String, Any?>) {
		val o = dev.pshell.health.data.json(fields) as kotlinx.serialization.json.JsonObject
		prefs(app).edit().putString("parked", o.toString()).apply()
		loaded = true
		state = o
	}

	fun clear(app: App) {
		prefs(app).edit().remove("parked").apply()
		loaded = true
		state = null
	}
}

/** "3 of 6 exercises · 12 sets" or "No sets yet" */
private fun stopLine(s: Session): String {
	if (s.sets == 0) return tr("No sets yet")
	val (done, of) = s.progress()
	return tr("%s · %s", if (of == 1) tr("%d of 1 exercise", done) else tr("%d of %d exercises", done, of), trn(s.sets, "%d set", "%d sets"))
}

/** The workout's ✕ (docs/mockups/health-workout-stop.html). */
@Composable
fun StopWorkoutSheet(app: App, nav: Nav) {
	val session = nav.train.session ?: return
	fun gone() {
		if (nav.train.session === session) nav.train.session = null
		nav.sheet = null
	}
	Text(tr("Stop workout?"), color = Theme.colors.fg, style = Theme.text(21f, 700))
	Text(stopLine(session), Modifier.padding(top = 2.dp, bottom = 14.dp), color = Theme.colors.muted, style = Theme.text(13f))
	Btn(tr("Continue later"), {
		session.park()
		gone()
		app.repo.say(tr("Workout paused"))
	}, Modifier.fillMaxWidth(), icon = "pause", height = 52.dp)
	if (session.sets > 0) Btn(tr("End and save"), {
		gone()
		session.finish()
	}, Modifier.padding(top = 10.dp).fillMaxWidth(), primary = false, height = 52.dp)
	Text(
		tr("Discard"), Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
			session.discard()
			gone()
			app.repo.say(tr("Workout discarded"))
		}.padding(vertical = 13.dp),
		color = Theme.colors.red, style = Theme.text(15f, 650), textAlign = TextAlign.Center,
	)
}

/** The parked workout's End: saved as it is or thrown away. */
@Composable
fun EndParkedSheet(app: App, nav: Nav) {
	val parked = Parked.get(app)
	val session = remember(parked) { parked?.let { Session.restore(app, it, live = false) } }
	if (session == null) {
		LaunchedEffect(Unit) { nav.sheet = null }
		return
	}
	Text(tr("End %s?", session.name), color = Theme.colors.fg, style = Theme.text(21f, 700))
	Text(stopLine(session), Modifier.padding(top = 2.dp, bottom = 14.dp), color = Theme.colors.muted, style = Theme.text(13f))
	if (session.sets > 0) Btn(tr("End and save"), {
		Parked.clear(app)
		nav.sheet = null
		session.finish()
	}, Modifier.fillMaxWidth(), height = 52.dp)
	Text(
		tr("Discard"), Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
			Parked.clear(app)
			nav.sheet = null
			app.repo.say(tr("Workout discarded"))
		}.padding(vertical = 13.dp),
		color = Theme.colors.red, style = Theme.text(15f, 650), textAlign = TextAlign.Center,
	)
}

/** "2 × 2.5 kg + 1 kg each side", "Bar only", "Handles only" */
private fun plateText(side: List<Double>, barbell: Boolean): String {
	if (side.isEmpty()) return if (barbell) tr("Bar only") else tr("Handles only")
	return side.groupingBy { it }.eachCount().entries.sortedByDescending { it.key }
		.joinToString(" + ") { (kg, n) -> (if (n > 1) "$n × " else "") + dev.pshell.health.train.Weights.key(kg) + " kg" } + tr(" each side")
}

