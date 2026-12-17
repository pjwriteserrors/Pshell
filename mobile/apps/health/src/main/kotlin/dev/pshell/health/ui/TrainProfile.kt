package dev.pshell.health.ui

import android.Manifest
import androidx.compose.ui.platform.LocalContext

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pshell.health.App
import dev.pshell.health.train.Body
import dev.pshell.health.train.Equipment
import dev.pshell.health.train.Profile
import dev.pshell.health.train.Weights
import dev.pshell.lib.core.get
import dev.pshell.lib.core.num
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Theme
import kotlinx.serialization.json.JsonObject
import java.util.Locale

private val EQUIPMENT = listOf(
	Equipment.DUMBBELLS to "Dumbbells", Equipment.BENCH to "Bench", Equipment.PULLUP_BAR to "Pull-up bar", Equipment.BANDS to "Bands",
	Equipment.KETTLEBELL to "Kettlebell", Equipment.BARBELL to "Barbell", Equipment.DIP_BARS to "Dip bars", Equipment.BALL to "Ball",
	Equipment.MEDICINE_BALL to "Medicine ball", Equipment.FOAM_ROLL to "Foam roll", Equipment.GYM to "Gym",
)
private val BODY = listOf("male" to "Male", "female" to "Female", "none" to "Not set")
private val GOALS = listOf("muscle" to "Build muscle", "strength" to "Strength", "lose" to "Lose fat", "fit" to "Fit")
private val EXPERIENCE = listOf("beginner" to "Beginner", "intermediate" to "Intermediate", "advanced" to "Advanced")
private val MINUTES = listOf(20, 30, 40, 45, 60, 75, 90)
private val DAYS = listOf("mon" to "M", "tue" to "T", "wed" to "W", "thu" to "T", "fri" to "F", "sat" to "S", "sun" to "S")
private val FOCUS = listOf("legs" to "Legs", "glutes" to "Glutes", "arms" to "Arms", "chest" to "Chest", "back" to "Back", "shoulders" to "Shoulders", "core" to "Core")
private val POSTURE = listOf("lordosis" to "Arched lower back", "head" to "Forward head")
private val LIMITS = listOf(
	"knee-left" to "Left knee", "knee-right" to "Right knee", "shoulder" to "Shoulder", "back" to "Back", "wrist" to "Wrist",
	"elbow" to "Elbow", "hip" to "Hip", "ankle" to "Ankle", "neck" to "Neck",
)

private fun num(v: Double?): String = v?.let { if (it == Math.floor(it)) it.toLong().toString() else "%.1f".format(Locale.ROOT, it) }.orEmpty()

private fun parse(text: String): Double? = text.replace(',', '.').trim().toDoubleOrNull()?.takeIf { it > 0 }

/** `.pf`: a value with its label, typed in place */
@Composable
private fun NumTile(label: String, value: String, unit: String, modifier: Modifier, onChange: (String) -> Unit) {
	Column(modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 11.dp, vertical = 9.dp)) {
		Text(label, color = Theme.colors.muted, style = Theme.text(11f))
		Row(verticalAlignment = Alignment.Bottom) {
			BasicTextField(
				value, onChange, Modifier.weight(1f), textStyle = Theme.text(15f, 700).copy(color = Theme.colors.fg), singleLine = true,
				keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cursorBrush = SolidColor(Theme.colors.primary),
			)
			if (unit.isNotEmpty()) Text(unit, color = Theme.colors.muted, style = Theme.text(12f))
		}
	}
}

/** Profile: body, equipment, goal and time, limits; the first start fills it and gets a plan. */
@Composable
fun ProfilePage(app: App, nav: Nav, first: Boolean = false) {
	val train = app.repo.train
	val version by app.repo.version.collectAsState()
	val record = remember(version) { app.repo.training.get("profile") }
	val p = remember(record) { Profile.of(record) }
	// the body's values are the latest measurements (`measure:<date>`), the profile's own before any
	val body = remember(version) { Body(app.repo.training.all()) }
	var weight by remember(record) { mutableStateOf(num(body.current("weight"))) }
	var height by remember(record) { mutableStateOf(num(body.current("height"))) }
	var fat by remember(record) { mutableStateOf(num(body.current("bodyfat"))) }
	var born by remember(record) { mutableStateOf(p.born) }
	var chest by remember(record) { mutableStateOf(num(body.current("chest"))) }
	var arm by remember(record) { mutableStateOf(num(body.current("biceps_l"))) }
	var waist by remember(record) { mutableStateOf(num(body.current("waist"))) }
	var equipment by remember(record) { mutableStateOf(Equipment.ids(p.equipment)) }
	var weights by remember(record) { mutableStateOf(p.weights) }
	var sex by remember(record) { mutableStateOf(p.sex) }
	var goal by remember(record) { mutableStateOf(p.goal) }
	var experience by remember(record) { mutableStateOf(p.experience) }
	var days by remember(record) { mutableStateOf(p.days) }
	var minutes by remember(record) { mutableStateOf(p.minutes) }
	var weekdays by remember(record) { mutableStateOf(p.weekdays) }
	var focus by remember(record) { mutableStateOf(p.focus) }
	var posture by remember(record) { mutableStateOf(p.posture) }
	var limits by remember(record) { mutableStateOf(p.limits.toSet()) }
	var cycleStart by remember(record) { mutableStateOf(p.cycle?.start?.toString().orEmpty()) }
	var cycleLength by remember(record) { mutableStateOf(p.cycle?.length?.toString() ?: "28") }
	Screen {
		if (first) Head(tr("Profile")) else SubHead(tr("Profile"), nav)
		Row(Modifier.padding(bottom = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			NumTile(tr("Weight"), weight, "kg", Modifier.weight(1f)) { weight = it }
			NumTile(tr("Height"), height, "cm", Modifier.weight(1f)) { height = it }
			NumTile(tr("Born"), born, "", Modifier.weight(1f)) { born = it.filter { c -> c.isDigit() || c == '-' }.take(10) }
		}
		Row(Modifier.padding(bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			NumTile(tr("Body fat"), fat, "%", Modifier.weight(1f)) { fat = it }
			NumTile(tr("Chest"), chest, "cm", Modifier.weight(1f)) { chest = it }
			NumTile(tr("Arm"), arm, "cm", Modifier.weight(1f)) { arm = it }
			NumTile(tr("Waist"), waist, "cm", Modifier.weight(1f)) { waist = it }
		}
		Label(tr("Body"))
		Chips { for ((k, l) in BODY) Pill(tr(l), sex == k) { sex = k } }
		Label(tr("Equipment"))
		Chips {
			for ((k, l) in EQUIPMENT) {
				val on = k in equipment
				Pill(tr(l), on, if (k == Equipment.DUMBBELLS) "dumbbell" else null) {
					equipment = if (on) equipment - k else equipment + k
				}
			}
		}
		WeightsSection(weights, Equipment.DUMBBELLS in equipment, Equipment.BARBELL in equipment) { weights = it }
		Label(tr("Goal"))
		Chips { for ((k, l) in GOALS) Pill(tr(l), goal == k) { goal = k } }
		Label(tr("Experience"))
		Chips { for ((k, l) in EXPERIENCE) Pill(tr(l), experience == k) { experience = k } }
		Label(tr("Days a week"))
		Chips {
			for (n in 1..6) Pill("$n", weekdays.isEmpty() && days == n) { days = n; weekdays = emptyList() }
			Pill(tr("Pick days"), weekdays.isNotEmpty(), "calendar_edit") {
				weekdays = if (weekdays.isEmpty()) dev.pshell.health.train.PlanEngine.split(days, train.trainer().levels).map { it.first } else emptyList()
			}
		}
		if (weekdays.isNotEmpty()) Chips {
			for ((k, l) in DAYS) Pill(tr(l), k in weekdays) {
				weekdays = if (k in weekdays) (weekdays - k).ifEmpty { weekdays } else if (weekdays.size >= 6) weekdays else (weekdays + k).sortedBy { d -> DAYS.indexOfFirst { it.first == d } }
				days = weekdays.size
			}
		}
		Label(tr("Focus"))
		Chips {
			Pill(tr("Full"), focus.isEmpty()) { focus = emptyList() }
			for ((k, l) in FOCUS) Pill(tr(l), k in focus) { focus = if (k in focus) focus - k else focus + k }
		}
		Label(tr("Posture"))
		Chips { for ((k, l) in POSTURE) Pill(tr(l), k in posture) { posture = if (k in posture) posture - k else posture + k } }
		StretchSettingsSection(app, nav, p) { key, on ->
			app.repo.training.put("profile", mapOf("features" to p.features.values + (key to on)))
			train.flushSoon()
		}
		Label(tr("Minutes per session"))
		Chips { for (n in MINUTES) Pill("$n", minutes == n) { minutes = n } }
		Label(tr("Limits"))
		Chips { for ((k, l) in LIMITS) Pill(tr(l), k in limits) { limits = if (k in limits) limits - k else limits + k } }
		if (sex == "female" && p.features.cycle) {
			Label(tr("Cycle"))
			Row(Modifier.padding(bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				NumTile(tr("Last period started"), cycleStart, "", Modifier.weight(2f)) { cycleStart = it.filter { c -> c.isDigit() || c == '-' }.take(10) }
				NumTile(tr("Length"), cycleLength, tr("days"), Modifier.weight(1f)) { cycleLength = it.filter(Char::isDigit).take(2) }
			}
		}
		Gap(16)
		Btn(if (first) tr("Make my plan") else tr("Save"), {
			val kit = EQUIPMENT.map { it.first }.filter { it in equipment }.map { k ->
				k
			}
			val fields = mutableMapOf<String, Any?>(
				"sex" to sex, "born" to born, "weight" to parse(weight), "height" to parse(height), "bodyfat" to parse(fat),
				"measures" to mapOf("chest" to parse(chest), "arm" to parse(arm), "waist" to parse(waist)).filterValues { it != null },
				"equipment" to kit, "goal" to goal, "experience" to experience, "days" to days, "minutes" to minutes,
				"weekdays" to weekdays, "focus" to focus, "posture" to posture,
				"limits" to LIMITS.map { it.first }.filter { it in limits },
				"weights" to weights.fields(),
			)
			if (sex == "female" && p.features.cycle && cycleStart.length == 10) fields["cycle"] = mapOf("start" to cycleStart, "length" to (cycleLength.toIntOrNull() ?: 28))
			val planned = listOf(p.sex != sex, p.equipment != kit, p.weights != weights, p.goal != goal, p.days != days, p.minutes != minutes, p.limits.toSet() != limits, p.experience != experience,
				p.weekdays != weekdays, p.focus != focus, p.posture != posture).any { it }
			app.repo.training.put("profile", fields)
			val measured = mapOf("weight" to parse(weight), "height" to parse(height), "bodyfat" to parse(fat), "chest" to parse(chest), "biceps_l" to parse(arm), "waist" to parse(waist))
				.mapNotNull { (k, v) -> v?.takeIf { it != body.current(k) }?.let { k to it } }.toMap()
			if (measured.isNotEmpty()) train.apply(Body.save(app.repo.training.all(), java.time.LocalDate.now().toString(), measured))
			val trainer = train.trainer()
			if (trainer.plan == null || planned) train.apply(trainer.rebuild(if (trainer.plan == null) "New plan" else "Profile changed"))
			else train.flushSoon()
			if (!first) nav.pop()
		}, Modifier.fillMaxWidth(), height = 50.dp, enabled = equipment.isNotEmpty() || first)
	}
}

/**
 * The one settings page (the cog on Plan): Profile, Training, Coach, Watch,
 * Notifications, Language last (docs/mockups/redesign/structure-daily.html).
 */
@Composable
fun HealthSettings(app: App, shell: Shell, nav: Nav) {
	val context = LocalContext.current
	val version by app.repo.version.collectAsState()
	val profile = remember(version) { Profile.of(app.repo.training.get("profile")) }
	val address by app.prefs.address.flow.collectAsState()
	val keep by app.prefs.keep.flow.collectAsState()
	val state by dev.pshell.health.watch.Link.flow.collectAsState()
	val ready = state.link == "ready"
	fun set(key: String, on: Boolean) {
		val features = profile.features.values + (key to on)
		app.repo.training.put("profile", mapOf("features" to features))
		app.repo.train.flushSoon()
	}
	dev.pshell.lib.ui.SettingsPage(nav::pop) {
		dev.pshell.lib.ui.SettingsGroup(label = tr("Profile")) {
			dev.pshell.lib.ui.SettingRow("account_outline", tr("Profile"), nav = true, onClick = { nav.push(Page.Profile) })
		}
		dev.pshell.lib.ui.SettingsGroup(label = tr("Training")) {
			dev.pshell.lib.ui.SettingToggle("cards_outline", tr("Collection cards"), profile.features.cards, { set("cards", it) })
			dev.pshell.lib.ui.SettingToggle("creation", tr("Reveal effects"), profile.features["effects"], { set("effects", it) }, enabled = profile.features.cards)
			dev.pshell.lib.ui.SettingToggle("stairs_up", tr("Levels and variants"), profile.features.levels, { set("levels", it) })
			dev.pshell.lib.ui.SettingToggle("arrow_down_bold", tr("Lose levels when skipping"), profile.features["lose_levels"], { set("lose_levels", it) }, enabled = profile.features.levels)
			dev.pshell.lib.ui.SettingToggle("fire", tr("Streak"), profile.features.streak, { set("streak", it) })
			dev.pshell.lib.ui.SettingToggle("calendar_today", tr("Sunday review"), profile.features.review, {
				set("review", it)
				app.repo.scope.launch { runCatching { app.repo.progress.schedule() } }
			})
			if (profile.sex == "female") dev.pshell.lib.ui.SettingToggle("calendar_today", tr("Cycle"), profile.features.cycle, { set("cycle", it) })
			dev.pshell.lib.ui.SettingRow("camera_outline", tr("Progress photos"), nav = true, onClick = { nav.push(Page.PhotoSettings) })
		}
		dev.pshell.lib.ui.SettingsGroup(label = tr("Coach")) {
			dev.pshell.lib.ui.SettingToggle("monitor", tr("On the PC"), profile.features.coachPc, { set("coach_pc", it) })
			dev.pshell.lib.ui.SettingToggle("watch", tr("Watch buzzes and counts"), profile.features["watch"], { set("watch", it) })
			dev.pshell.lib.ui.SettingToggle("music", tr("Start the workout playlist"), profile.features.playlist, { set("playlist", it) }, enabled = profile.features.coachPc)
		}
		dev.pshell.lib.ui.SettingsGroup(label = tr("Watch")) {
			dev.pshell.lib.ui.SettingRow(
				"watch", tr("Device"), value = if (address.isEmpty()) tr("None") else if (ready) tr("Connected") else tr("Not connected"), nav = true,
				onClick = { nav.push(if (address.isEmpty()) Page.Setup else Page.Device) },
			)
			if (address.isNotEmpty()) {
				dev.pshell.lib.ui.SettingRow("watch_variant", tr("Faces"), nav = true, enabled = ready, onClick = { nav.push(Page.Faces) })
				dev.pshell.lib.ui.SettingToggle("bluetooth_connect", tr("Keep connected"), keep, { on ->
					app.prefs.keep.value = on
					if (on) {
						shell.ask(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.ACCESS_COARSE_LOCATION)
						dev.pshell.health.watch.WatchService.start(context)
					}
				})
				dev.pshell.lib.ui.SettingRow("tune_variant", tr("Watch settings"), nav = true, enabled = ready, onClick = { nav.push(Page.WatchSettings) })
			}
		}
		dev.pshell.lib.ui.SettingsGroup(label = tr("Notifications")) {
			dev.pshell.lib.ui.SettingRow("bell_outline", tr("Notify"), nav = true, onClick = { nav.push(Page.Notify) })
			dev.pshell.lib.ui.SettingRow("cup_water", tr("Water & breaks"), nav = true, onClick = { nav.push(Page.Water) })
		}
	}
}

/** Settings › Progress photos: how often, when, the NAS, measurements (`profile.body`). */
@Composable
fun PhotoSettingsPage(app: App, nav: Nav) {
	Screen {
		Head(tr("Progress photos"), back = nav::pop)
		BodySettingsSection(app)
	}
}

private val PLATE_SIZES = listOf(0.5, 1.0, 1.25, 2.0, 2.5, 5.0, 10.0, 15.0, 20.0)
private val PAIR_SIZES = listOf(1.0, 2.0, 2.5, 4.0, 5.0, 6.0, 8.0, 10.0, 12.5, 15.0, 20.0)

/** Dumbbells (handle and plates, or fixed pairs), the bar, the plates both share; what they make under each. */
@Composable
private fun WeightsSection(w: Weights, dumbbells: Boolean, barbell: Boolean, onChange: (Weights) -> Unit) {
	val plates = w.mode == Weights.PLATES
	if (dumbbells) {
		Label(tr("Dumbbells"))
		dev.pshell.lib.ui.Segmented(listOf(tr("Plates"), tr("Fixed pairs")), if (plates) 0 else 1, { onChange(w.copy(mode = if (it == 0) Weights.PLATES else Weights.PAIRS)) }, Modifier.fillMaxWidth())
		if (plates) WeightPanel {
			KgLine(tr("Handle"), w.handle, 0.5) { onChange(w.copy(handle = it)) }
		} else WeightPanel {
			for (kg in w.pairs) Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
				Text("${num(kg)} kg", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f))
				Box(Modifier.size(32.dp).clip(CircleShape).clickable { onChange(w.copy(pairs = w.pairs - kg)) }, contentAlignment = Alignment.Center) {
					dev.pshell.lib.ui.Glyph("close", 16f, Theme.colors.faint)
				}
			}
			AddRow(PAIR_SIZES.filter { it !in w.pairs }) { onChange(w.copy(pairs = (w.pairs + it).sorted())) }
		}
		Range(w.dumbbell(), tr(" each"))
	}
	if (barbell) {
		Label(tr("Barbell"))
		WeightPanel { KgLine(tr("Bar"), w.bar, 2.5) { onChange(w.copy(bar = it)) } }
		Range(w.barbell(), "")
	}
	if (barbell || (dumbbells && plates)) {
		Label(tr("Plates"))
		WeightPanel {
			for ((kg, count) in w.plates.toSortedMap(compareByDescending { it })) Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
				Text("${num(kg)} kg", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f))
				Round("−") { onChange(w.copy(plates = if (count <= 1) w.plates - kg else w.plates + (kg to count - 1))) }
				Text("$count", Modifier.width(40.dp), color = Theme.colors.fg, style = Theme.text(15f, 650), textAlign = TextAlign.Center)
				Text("×", Modifier.padding(end = 6.dp), color = Theme.colors.muted, style = Theme.text(12f))
				Round("+") { onChange(w.copy(plates = w.plates + (kg to count + 1))) }
			}
			AddRow(PLATE_SIZES.filter { it !in w.plates }) { onChange(w.copy(plates = w.plates + (it to 2))) }
		}
	}
}

@Composable
private fun WeightPanel(content: @Composable ColumnScope.() -> Unit) =
	Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 4.dp), content = content)

@Composable
private fun Round(sign: String, onClick: () -> Unit) {
	Box(Modifier.size(32.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Text(sign, color = Theme.colors.fg, style = Theme.text(17f))
	}
}

/** a kg value with − and +, typed in as well */
@Composable
private fun KgLine(label: String, value: Double?, step: Double, onChange: (Double?) -> Unit) {
	var text by remember(value) { mutableStateOf(num(value)) }
	Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
		Text(label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f))
		Round("−") { onChange(((value ?: 0.0) - step).takeIf { it > 0 }) }
		BasicTextField(
			text, { text = it; parse(it)?.let(onChange) ?: run { if (it.isBlank()) onChange(null) } }, Modifier.width(52.dp),
			textStyle = Theme.text(15f, 650).copy(color = Theme.colors.fg, textAlign = TextAlign.Center), singleLine = true,
			keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cursorBrush = SolidColor(Theme.colors.primary),
		)
		Text("kg", Modifier.padding(end = 6.dp), color = Theme.colors.muted, style = Theme.text(12f))
		Round("+") { onChange((value ?: 0.0) + step) }
	}
}

@Composable
private fun AddRow(sizes: List<Double>, onAdd: (Double) -> Unit) {
	Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (kg in sizes) Box(
			Modifier.height(30.dp).clip(CircleShape).border(1.dp, Theme.colors.surface3, CircleShape).clickable { onAdd(kg) }.padding(horizontal = 11.dp),
			contentAlignment = Alignment.Center,
		) { Text("+ ${num(kg)} kg", color = Theme.colors.muted, style = Theme.text(12.5f)) }
	}
}

/** the loads they make: "2 · 7 · 12 kg each" */
@Composable
private fun Range(loads: List<Double>, suffix: String) {
	if (loads.isEmpty()) return
	val shown = if (loads.size > 7) loads.take(3).joinToString(" · ") { num(it) } + " … " + num(loads.last()) else loads.joinToString(" · ") { num(it) }
	Row(Modifier.padding(top = 6.dp, start = 2.dp)) {
		Text(shown, color = Theme.colors.fg, style = Theme.text(12.5f, 600))
		Text(" kg$suffix", color = Theme.colors.muted, style = Theme.text(12.5f))
	}
}

