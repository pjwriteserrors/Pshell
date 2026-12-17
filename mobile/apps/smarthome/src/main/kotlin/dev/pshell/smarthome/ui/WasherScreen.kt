package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.DevEntity
import dev.pshell.smarthome.data.Washer
import dev.pshell.smarthome.data.WasherFamily
import dev.pshell.smarthome.data.WasherInfo
import dev.pshell.smarthome.data.WasherPreset
import dev.pshell.smarthome.data.WasherSetup
import dev.pshell.smarthome.data.WasherState
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.smarthome.data.sentenceCase
import dev.pshell.smarthome.data.washer
import dev.pshell.smarthome.data.washerCall
import dev.pshell.smarthome.data.washerLen
import dev.pshell.smarthome.data.washerPresets
import dev.pshell.smarthome.data.washerStart
import dev.pshell.smarthome.data.washerStop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// docs/mockups/smarthome-app.html "Washing machine · start" and "· running".

private enum class WasherSheet { Programs, Temp, Spin, Ends, Runs, Device }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WasherScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	var info by remember(id) { mutableStateOf<WasherInfo?>(null) }
	var failed by remember(id) { mutableStateOf<String?>(null) }
	var setup by remember(id) { mutableStateOf<WasherSetup?>(null) }
	var sheet by remember { mutableStateOf<WasherSheet?>(null) }
	var naming by remember { mutableStateOf<WasherPreset?>(null) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	var starting by remember { mutableLongStateOf(0L) }

	suspend fun load() {
		try {
			val w = repo.washer(id)
			info = w
			if (setup == null || setup?.fam !in w.programs.fams) setup = w.setupNow()
			failed = null
		} catch (error: ApiError) {
			failed = if (error.status == 0) tr("Offline") else error.message?.ifEmpty { null } ?: tr("Failed")
		} catch (error: LinkError) {
			failed = tr("Offline")
		}
	}
	LaunchedEffect(id) { load() }
	LaunchedEffect(id) {
		repo.events.collect { event ->
			when (event["type"].str) {
				"hass" -> info?.let { w ->
					val next = w.entities.merge(event["states"]) ?: return@let
					val before = w.state
					val after = w.copy(entities = next)
					info = after
					if (after.state != before) starting = 0
					// a run ended: its bars come with the next load
					if (before == WasherState.Running && after.state != WasherState.Running) scope.launch { delay(3000); load() }
				}
				"washer" -> if (event["node"].str == id) info = info?.copy(presets = event["presets"].list.map(WasherPreset::of))
				"hello" -> scope.launch { load() }
			}
		}
	}
	LaunchedEffect(Unit) {
		while (true) {
			delay(30_000)
			now = System.currentTimeMillis()
		}
	}

	val w = info
	val s = setup
	Body(onRefresh = { load() }) {
		PageHead(w?.name ?: tr("Washing machine"), nav::pop) {
			if (w != null && !w.state.working) {
				val tone = when (w.state) {
					WasherState.Ready, WasherState.Done -> Theme.colors.green
					WasherState.Error -> Theme.colors.red
					else -> Theme.colors.muted
				}
				dev.pshell.lib.ui.Chip(tr(w.state.label), w.state.icon, tone)
			}
		}
		when {
			w == null || s == null -> Quiet(failed ?: "")
			w.state.working -> Running(w, now) { if (repo.washerStop(id)) repo.say(tr("Stopped")) }
			else -> Setup(
				w, s, now, starting != 0L && now - starting < 10_000,
				onSetup = { setup = it },
				onSheet = { sheet = it },
				onSave = { naming = it },
				onPresets = { next ->
					val before = w.presets
					info = w.copy(presets = next)
					scope.launch { info = info?.copy(presets = repo.washerPresets(id, next) ?: before) }
				},
				onStart = {
					val body = s.startBody(w.programs) ?: return@Setup
					starting = System.currentTimeMillis()
					now = starting
					scope.launch {
						if (repo.washerStart(id, body)) {
							val name = w.programs.nameOf(s.program(w.programs))
							repo.say(if (s.delay > 0) tr("%1\$s starts %2\$s", name, Washer.clock(System.currentTimeMillis() + s.delay * 60_000L)) else tr("%s started", name))
						} else starting = 0
					}
				},
				onAlert = { on ->
					info = w.copy(entities = w.entities.with("input_boolean.notifications", if (on) "on" else "off"))
					scope.launch {
						w.entities["input_boolean.notifications"]?.let { e ->
							if (!repo.washerCall(id, "input_boolean.turn_${if (on) "on" else "off"}", e.id)) info = info?.copy(entities = w.entities)
						}
					}
				},
			)
		}
	}

	if (w != null && s != null) when (sheet) {
		WasherSheet.Programs -> ProgramsSheet(w, s.fam, { sheet = null }) { family ->
			setup = Washer.pick(s, family, w.programs, w.runs, w.temps)
			sheet = null
		}
		WasherSheet.Temp -> ChoiceSheet(tr("Temperature"), w.temps, s.temp, { Washer.tempLabel(it) }, { sheet = null }) {
			setup = s.copy(temp = it)
			sheet = null
		}
		WasherSheet.Spin -> ChoiceSheet(tr("Spin"), w.spins, s.spin, { if (it == "0") tr("Off") else it }, { sheet = null }) {
			setup = s.copy(spin = it)
			sheet = null
		}
		WasherSheet.Ends -> EndsSheet(w, s, { sheet = null }) { setup = s.copy(delay = it) }
		WasherSheet.Runs -> RunsSheet(w) { sheet = null }
		WasherSheet.Device -> DeviceSheet(w, { sheet = null }, onPick = { family ->
			setup = Washer.pick(s, family, w.programs, w.runs, w.temps)
			sheet = null
		}) { service, entity, data, state ->
			info = w.copy(entities = w.entities.with(entity.first, state))
			scope.launch { if (!repo.washerCall(id, service, entity.second.id, data)) info = info?.copy(entities = w.entities) }
		}
		null -> {}
	}

	naming?.let { preset ->
		var name by remember(preset.id) { mutableStateOf(preset.name) }
		val fresh = w != null && w.presets.none { it.id == preset.id }
		dev.pshell.lib.ui.Ask(
			if (fresh) tr("Save preset") else tr("Rename"), tr("Save"), enabled = name.isNotBlank(),
			onConfirm = {
				val list = w?.presets.orEmpty()
				val made = preset.copy(name = name.trim().take(40))
				val next = if (fresh) list + made else list.map { if (it.id == made.id) made else it }
				naming = null
				if (w != null) {
					val before = w.presets
					info = w.copy(presets = next)
					scope.launch { info = info?.copy(presets = repo.washerPresets(id, next) ?: before) }
				}
			},
			onDismiss = { naming = null },
		) { Field(name, { name = it }, tr("Name")) }
	}
}

// ── start ──────────────────────────────────────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Setup(
	w: WasherInfo, s: WasherSetup, now: Long, waiting: Boolean, onSetup: (WasherSetup) -> Unit, onSheet: (WasherSheet) -> Unit,
	onSave: (WasherPreset) -> Unit, onPresets: (List<WasherPreset>) -> Unit, onStart: () -> Unit, onAlert: (Boolean) -> Unit,
) {
	val programs = w.programs
	val matching = s.matching(programs, w.presets)
	val family = programs.fams[s.fam]

	Sec(tr("My presets"), "star_outline")
	FlowRow(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
		for (preset in w.presets) PresetPill(
			preset, preset.id == matching?.id, s.matching(programs, listOf(preset)) == null,
			onApply = { WasherSetup.of(preset, programs, s.delay)?.let(onSetup) },
			onRename = { onSave(preset) },
			onUpdate = { onPresets(w.presets.map { if (it.id == preset.id) s.preset(programs, preset.id, preset.name) else it }) },
			onDelete = { onPresets(w.presets.filter { it.id != preset.id }) },
		)
		Pill("", icon = "plus") { onSave(newPreset(w, s)) }
	}

	Sec(tr("Programs"), "washing_machine")
	FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
		for (fam in Washer.favourites(programs, w.runs, s.fam)) Pill(fam.label, fam.id == s.fam) { onSetup(Washer.pick(s, fam, programs, w.runs, w.temps)) }
		Pill(tr("All · %d", programs.fams.size)) { onSheet(WasherSheet.Programs) }
	}

	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(12.dp)) {
		Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Pick(
				matching?.name ?: family?.let { it.label + if (s.len.isEmpty()) "" else " " + washerLen(s.len) } ?: "–",
				listOfNotNull(family?.let { Washer.catLabel(it.cat) }, if (matching != null) tr("my preset") else null).joinToString(" · "),
				Modifier.weight(1f),
			) { onSheet(WasherSheet.Programs) }
			Box(
				Modifier.size(56.dp, 52.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2)
					.clickable { if (matching == null) onSave(newPreset(w, s)) },
				contentAlignment = Alignment.Center,
			) { Glyph(if (matching != null) "star" else "content_save_outline", 20f, if (matching != null) Theme.colors.primary else Theme.colors.fg) }
		}
		if (family != null && family.lens.size > 1) Segmented(family.lens.map(::washerLen), family.lens.indexOf(s.len), Modifier.padding(bottom = 8.dp)) {
			onSetup(s.copy(len = family.lens[it]))
		}
		Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Pick(Washer.tempLabel(s.temp), tr("Temperature"), Modifier.weight(1f)) { onSheet(WasherSheet.Temp) }
			Pick(if (s.spin == "0") tr("Off") else s.spin, tr("Spin"), Modifier.weight(1f)) { onSheet(WasherSheet.Spin) }
		}
		FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			Pill(tr("Prewash"), s.prewash > 0) { onSetup(s.copy(prewash = 1 - s.prewash)) }
			Pill(if (s.rinse > 1) tr("Extra rinse ×%d", s.rinse) else tr("Extra rinse"), s.rinse > 0) { onSetup(s.copy(rinse = (s.rinse + 1) % 4)) }
			if (programs.steamOk(s.fam, s.len)) Pill(tr("Steam"), s.steam) { onSetup(s.copy(steam = !s.steam)) }
			Pill(tr("Anti-crease"), s.anticrease > 0) { onSetup(s.copy(anticrease = 1 - s.anticrease)) }
			Pill(tr("Hygiene+"), s.hygiene > 0) { onSetup(s.copy(hygiene = 1 - s.hygiene)) }
			Pill(tr("Good night"), s.goodnight > 0) { onSetup(s.copy(goodnight = 1 - s.goodnight)) }
			Pill(tr("Soil: %s", listOf(tr("light"), tr("normal"), tr("heavy"))[s.soil - 1]), s.soil != 1) { onSetup(s.copy(soil = s.soil % 3 + 1)) }
			Pill(tr("Water: %s", if (s.acquaplus > 0) tr("plus") else tr("auto")), s.acquaplus > 0) { onSetup(s.copy(acquaplus = 1 - s.acquaplus)) }
		}
		val total = Washer.plan(s, programs, w.runs).sum()
		val ends = now + (s.delay + total) * 60_000L
		Text(
			listOfNotNull(
				(if (Washer.isKnown(s, programs, w.runs)) "" else "≈ ") + Washer.minutes(total),
				if (s.delay > 0) tr("starts %s", Washer.clock(now + s.delay * 60_000L)) else null,
				tr("ends %s", Washer.clock(ends)),
			).joinToString(" · "),
			Modifier.padding(start = 2.dp, top = 10.dp), color = Theme.colors.muted, style = Theme.text(12f),
		)
	}

	Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Btn(
			if (waiting) tr("Starting") else if (w.state == WasherState.Done) tr("Again") else tr("Start"), onStart, Modifier.weight(1f),
			icon = if (w.locked) "lock_outline" else "play", height = 50.dp, enabled = !w.locked && !waiting && s.program(programs) != null,
		)
		Btn(
			if (s.delay > 0) tr("Ends %s", Washer.clock(now + (s.delay + Washer.plan(s, programs, w.runs).sum()) * 60_000L)) else tr("Ends at"),
			{ onSheet(WasherSheet.Ends) }, primary = false, icon = "clock_outline", height = 50.dp,
		)
	}

	Grp(tr("More"))
	Mini {
		MiniRow(tr("Last runs"), w.runs.firstOrNull()?.let { Washer.runLine(it, programs) } ?: tr("None"), first = true, onClick = { onSheet(WasherSheet.Runs) })
		if (w.entities.has("input_boolean.notifications")) MiniRow(tr("Done alert")) {
			Switch(w.entities.on("input_boolean.notifications"), 0.75f, onAlert)
		}
		w.remote?.let { MiniRow(tr("Remote start"), if (it) tr("On") else tr("Off")) }
		MiniRow(tr("Drum clean · check-up · settings"), onClick = { onSheet(WasherSheet.Device) }) { Glyph("chevron_right", 18f, Theme.colors.faint) }
	}
}

private fun newPreset(w: WasherInfo, s: WasherSetup): WasherPreset {
	val name = w.programs.nameOf(s.program(w.programs)) + " " + if (s.temp == "0") "cold" else "${s.temp}°"
	return s.preset(w.programs, Washer.newPresetId(), name.trim())
}

/** `.pick div`: a value over its caption, a tap opens its choice */
@Composable
private fun Pick(value: String, caption: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Column(modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(caption, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** a preset as a chip: a tap sets it up, a long press has its menu */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetPill(
	preset: WasherPreset, on: Boolean, differs: Boolean, onApply: () -> Unit, onRename: () -> Unit, onUpdate: () -> Unit, onDelete: () -> Unit,
) {
	var menu by remember { mutableStateOf(false) }
	Box {
		Row(
			Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
				.combinedClickable(onClick = onApply, onLongClick = { menu = true }).padding(horizontal = 11.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(preset.name, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
		}
		DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
			MenuItem(tr("Rename"), "pencil_outline") { menu = false; onRename() }
			if (differs) MenuItem(tr("Use current settings"), "content_save_outline") { menu = false; onUpdate() }
			MenuItem(tr("Delete"), "trash_can_outline") { menu = false; onDelete() }
		}
	}
}

@Composable
internal fun MenuItem(text: String, icon: String, onClick: () -> Unit) {
	DropdownMenuItem(
		text = { Text(text, color = Theme.colors.fg, style = Theme.text(14f)) },
		leadingIcon = { Glyph(icon, 18f, Theme.colors.muted) },
		onClick = onClick,
	)
}

// ── running ────────────────────────────────────────────────────────────────
@Composable
private fun ColumnScope.Running(w: WasherInfo, now: Long, onStop: suspend () -> Unit) {
	val scope = rememberCoroutineScope()
	val state = w.state
	val left = w.remaining?.roundToInt() ?: 0
	val startAt = parseTime(w.entities.st("sensor.start_time"))
	val endAt = parseTime(w.entities.st("sensor.end_time"))
	val elapsed = startAt?.let { ((now - it) / 60_000.0).coerceAtLeast(0.0) } ?: 0.0
	val whole = elapsed + left
	val progress = if (state == WasherState.Scheduled || whole <= 0) 0f else (elapsed / whole).toFloat()
	Ring(progress, Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp, bottom = 12.dp)) {
		Column(horizontalAlignment = Alignment.CenterHorizontally) {
			when (state) {
				WasherState.Scheduled -> {
					Text(startAt?.let { Washer.clock(it) } ?: tr("Later"), color = Theme.colors.fg, style = Theme.text(32f, 700, (-1).sp))
					Text(tr("starts") + (endAt?.let { tr(" · ends %s", Washer.clock(it)) } ?: ""), color = Theme.colors.muted, style = Theme.text(12f))
				}
				else -> {
					Text(Washer.minutes(left), color = Theme.colors.fg, style = Theme.text(32f, 700, (-1).sp))
					Text(if (state == WasherState.Paused) tr("paused") else tr("ends %s", Washer.clock(now + left * 60_000L)), color = Theme.colors.muted, style = Theme.text(12f))
				}
			}
		}
	}
	val phase = if (state == WasherState.Running) w.phase else null
	Row(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		Washer.PHASES.forEachIndexed { i, label ->
			val done = phase != null && i < phase
			val current = phase == i
			Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
				Box(
					Modifier.padding(bottom = 5.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
						.background(if (done) Theme.colors.green else if (current) Theme.colors.primary else Theme.colors.surface3),
				)
				Text(tr(label), color = if (current) Theme.colors.fg else Theme.colors.muted, style = Theme.text(11f, if (current) 600 else 400))
			}
		}
	}
	val program = w.runningProgram?.let { w.programs.nameOf(it) } ?: w.programs.nameOf(w.entities.st(w.role("program")))
	val now2 = w.setupNow()
	Mini {
		MiniRow(
			listOf(program.ifEmpty { tr("Program") }, Washer.tempLabel(w.entities.st(w.role("temp"))), w.entities.st(w.role("spin"))?.let { if (it == "0") tr("No spin") else it })
				.filterNotNull().joinToString(" · "),
			Washer.optionWords(now2.copy(steam = false)).joinToString(", ").lowercase().replaceFirstChar { it.uppercaseChar() }.ifEmpty { null },
			first = true,
		)
		val water = w.meter("l", "L")
		val power = w.meter("kWh", "wh")
		if (water != null || power != null) MiniRow(
			listOfNotNull(water?.let { tr("Water") }, power?.let { "power" }).joinToString(" · ").replaceFirstChar { it.uppercaseChar() },
			listOfNotNull(water?.let { "${it.s} l" }, power?.let { "${it.s} ${it.unit}" }).joinToString(" · "),
		)
	}
	HoldToAct(tr("Hold to stop"), "stop", Modifier.fillMaxWidth()) { scope.launch { onStop() } }
}

private fun parseTime(text: String?): Long? = text?.takeIf { it.length >= 16 }?.let {
	runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
		?: runCatching { java.time.LocalDateTime.parse(it.take(19)).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
}

/** A tonal button that acts only after being held 0.9 s (it fills meanwhile). */
@Composable
internal fun HoldToAct(text: String, icon: String?, modifier: Modifier = Modifier, height: Dp = 44.dp, onDone: () -> Unit) {
	val scope = rememberCoroutineScope()
	val progress = remember { Animatable(0f) }
	val done by rememberUpdatedState(onDone)
	Box(
		modifier.height(height).clip(CircleShape).background(Theme.colors.surface3).pointerInput(Unit) {
			detectTapGestures(onPress = {
				val job = scope.launch {
					progress.animateTo(1f, tween(900, easing = LinearEasing))
					done()
					progress.snapTo(0f)
				}
				tryAwaitRelease()
				if (job.isActive) {
					job.cancel()
					scope.launch { progress.animateTo(0f, tween(200)) }
				}
			})
		},
		contentAlignment = Alignment.Center,
	) {
		Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(progress.value).background(Theme.colors.primarySoft))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (icon != null) Glyph(icon, 18f, Theme.colors.fg)
			Text(text, color = Theme.colors.fg, style = Theme.text(14.5f, 600))
		}
	}
}

// ── sheets ─────────────────────────────────────────────────────────────────
@Composable
private fun ProgramsSheet(w: WasherInfo, current: String, onDismiss: () -> Unit, onPick: (WasherFamily) -> Unit) {
	var query by remember { mutableStateOf("") }
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Programs")) {
		Field(query, { query = it }, tr("Search"), icon = "magnify")
		val groups = Washer.search(w.programs, query)
		if (groups.isEmpty()) Quiet(tr("Nothing"))
		for ((cat, fams) in groups) {
			Grp(Washer.catLabel(cat))
			for (fam in fams) {
				val minutes = Washer.phasesOf(fam, fam.lens.firstOrNull().orEmpty(), fam.firstKey, w.runs).sum()
				val meta = if (fam.lens.size > 1) fam.lens.joinToString(" · ") { washerLen(it) } else Washer.minutes(minutes)
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (fam.id == current) Theme.colors.primarySoft else Theme.colors.surface)
						.clickable { onPick(fam) }.padding(horizontal = 8.dp, vertical = 8.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
						Glyph(fam.icon, 19f, if (fam.id == current) Theme.colors.primary else Theme.colors.fg)
					}
					Text(fam.label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
					if (fam.steam) Glyph("weather_fog", 15f, Theme.colors.muted)
					Text(meta, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
				}
			}
		}
	}
}

@Composable
private fun ChoiceSheet(title: String, options: List<String>, selected: String, label: (String) -> String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
	dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		Segmented(options.map(label), options.indexOf(selected), Modifier.padding(bottom = 8.dp)) { onPick(options[it]) }
	}
}

@Composable
private fun EndsSheet(w: WasherInfo, s: WasherSetup, onDismiss: () -> Unit, onDelay: (Int) -> Unit) {
	var delay by remember { mutableFloatStateOf(s.delay.toFloat()) }
	val now = remember { System.currentTimeMillis() }
	val total = Washer.plan(s, w.programs, w.runs).sum()
	val steps = delay.roundToInt() / 30 * 30
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Ends at")) {
		Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Text(Washer.clock(now + (steps + total) * 60_000L), color = Theme.colors.fg, style = Theme.text(34f, 700, (-1).sp))
			Text(if (steps > 0) tr("starts %s", Washer.clock(now + steps * 60_000L)) else tr("starts now"), Modifier.padding(bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(13f))
		}
		Slider(
			delay, { delay = it }, valueRange = 0f..1410f, steps = 46,
			onValueChangeFinished = { onDelay(delay.roundToInt() / 30 * 30) },
			colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary, inactiveTrackColor = Theme.colors.surface3,
				activeTickColor = Theme.colors.primary.copy(alpha = 0f), inactiveTickColor = Theme.colors.surface3.copy(alpha = 0f)),
		)
		Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Now"), { onDelay(0); onDismiss() }, Modifier.weight(1f), primary = false)
			Btn(tr("Done"), { onDelay(steps); onDismiss() }, Modifier.weight(1f))
		}
	}
}

@Composable
private fun RunsSheet(w: WasherInfo, onDismiss: () -> Unit) {
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Last runs")) {
		if (w.runs.isEmpty()) Quiet(tr("None"))
		val most = (w.runs.maxOfOrNull { it.minutes } ?: 1).coerceAtLeast(1)
		val colours = listOf(Theme.colors.primary, Theme.colors.blue, Theme.colors.green)
		for (run in w.runs) {
			Column(Modifier.padding(vertical = 6.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(
						java.text.SimpleDateFormat(tr("EEE d MMM, HH:mm"), dev.pshell.lib.ui.Lang.locale).format(java.util.Date(run.start * 1000)),
						Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(11.5f),
					)
					Text(Washer.minutes(run.minutes), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
				Text(
					listOfNotNull(w.programs.nameOf(run.program).ifEmpty { tr("Run") }, run.temp?.let { Washer.tempLabel(it) }, run.spin?.let { "$it rpm" }).joinToString(" · "),
					color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis,
				)
				Row(Modifier.padding(top = 5.dp).fillMaxWidth(run.minutes.toFloat() / most).height(6.dp).clip(RoundedCornerShape(3.dp))) {
					run.phases.forEachIndexed { i, m -> if (m > 0) Box(Modifier.weight(m.toFloat()).fillMaxHeight().background(colours[i])) }
				}
			}
		}
	}
}

@Composable
private fun DeviceSheet(
	w: WasherInfo, onDismiss: () -> Unit, onPick: (WasherFamily) -> Unit,
	onCall: (service: String, entity: Pair<String, DevEntity>, data: kotlinx.serialization.json.JsonObject, state: String) -> Unit,
) {
	var choosing by remember { mutableStateOf<Pair<String, DevEntity>?>(null) }
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Device")) {
		val care = listOfNotNull(w.programs.fams["quick_drum_cleaner"] ?: w.programs.fams["autoclean"] ?: w.programs.fams["autocare"], w.programs.fams["checkup"])
		if (care.isNotEmpty()) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (fam in care) Btn(fam.label, { onPick(fam) }, Modifier.weight(1f), primary = false, icon = fam.icon)
		}
		val rows = w.settings
		if (rows.isNotEmpty()) {
			Grp(tr("Settings"))
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface2).padding(horizontal = 12.dp, vertical = 2.dp)) {
				rows.forEachIndexed { index, row ->
					val (key, entity) = row
					val label = sentenceCase(key.substringAfter('.'))
					when (key.substringBefore('.')) {
						"switch", "input_boolean" -> MiniRow(label, first = index == 0, muted = !entity.live) {
							Switch(entity.s == "on", 0.75f) { on ->
								onCall("${key.substringBefore('.')}.turn_${if (on) "on" else "off"}", row, jsonOf(), if (on) "on" else "off")
							}
						}
						"select" -> MiniRow(label, sentenceCase(entity.s.orEmpty()), first = index == 0, muted = !entity.live, onClick = { choosing = row })
						"number" -> MiniRow(label, entity.s.orEmpty() + entity.unit.let { if (it.isEmpty()) "" else " $it" }, first = index == 0, muted = !entity.live, onClick = { choosing = row })
						"button" -> MiniRow(label, first = index == 0, muted = !entity.live) {
							Pill(tr("Press")) { onCall("button.press", row, jsonOf(), entity.s.orEmpty()) }
						}
					}
				}
			}
		}
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (fact in listOf(w.maker.replaceFirstChar { it.uppercaseChar() }, w.model, "hOn").filter { it.isNotEmpty() }) dev.pshell.lib.ui.Chip(fact)
		}
	}
	choosing?.let { row ->
		val (key, entity) = row
		if (key.startsWith("select.")) ChoiceList(sentenceCase(key.substringAfter('.')), entity.options, entity.s, { choosing = null }) {
			onCall("select.select_option", row, jsonOf("option" to it), it)
			choosing = null
		} else NumberSheet(sentenceCase(key.substringAfter('.')), entity, { choosing = null }) {
			onCall("number.set_value", row, jsonOf("value" to it), formatNumber(it))
			choosing = null
		}
	}
}

/** a list of options to pick one (long lists of a select) */
@Composable
internal fun ChoiceList(title: String, options: List<String>, selected: String?, onDismiss: () -> Unit, label: (String) -> String = ::sentenceCase, onPick: (String) -> Unit) {
	dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		for (option in options) Row(
			Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (option == selected) Theme.colors.primarySoft else Theme.colors.surface)
				.clickable { onPick(option) }.padding(horizontal = 12.dp, vertical = 11.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(label(option), Modifier.weight(1f), color = if (option == selected) Theme.colors.primary else Theme.colors.fg, style = Theme.text(14.5f, if (option == selected) 600 else 400))
			if (option == selected) Glyph("check", 18f, Theme.colors.primary)
		}
	}
}

/** a number entity on a slider within its min…max */
@Composable
internal fun NumberSheet(title: String, entity: DevEntity, onDismiss: () -> Unit, onSet: (Double) -> Unit) {
	val min = (entity.a["min"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() } ?: 0.0).toFloat()
	val max = (entity.a["max"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() } ?: 100.0).toFloat().coerceAtLeast(min + 1)
	val step = (entity.a["step"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() } ?: 1.0).toFloat().coerceAtLeast(0.01f)
	var value by remember { mutableFloatStateOf((entity.number ?: min.toDouble()).toFloat().coerceIn(min, max)) }
	val snapped = (Math.round((value - min) / step) * step + min).coerceIn(min, max)
	dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		Text(formatNumber(snapped.toDouble()) + entity.unit.let { if (it.isEmpty()) "" else " $it" }, color = Theme.colors.fg, style = Theme.text(28f, 700), textAlign = TextAlign.Start)
		val count = ((max - min) / step).roundToInt() - 1
		Slider(
			value, { value = it }, valueRange = min..max, steps = if (count in 1..60) count else 0,
			colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary, inactiveTrackColor = Theme.colors.surface3),
		)
		Btn(tr("Set"), { onSet(snapped.toDouble()) }, Modifier.fillMaxWidth().padding(top = 8.dp))
	}
}

internal fun formatNumber(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else "%.1f".format(value)
