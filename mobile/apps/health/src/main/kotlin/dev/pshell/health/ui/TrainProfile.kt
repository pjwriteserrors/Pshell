package dev.pshell.health.ui

import androidx.compose.foundation.background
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
	var dumbbells by remember(record) { mutableStateOf(num(Equipment.heaviest(p.equipment, Equipment.DUMBBELLS))) }
	var sex by remember(record) { mutableStateOf(p.sex) }
	var goal by remember(record) { mutableStateOf(p.goal) }
	var experience by remember(record) { mutableStateOf(p.experience) }
	var days by remember(record) { mutableStateOf(p.days) }
	var minutes by remember(record) { mutableStateOf(p.minutes) }
	var limits by remember(record) { mutableStateOf(p.limits.toSet()) }
	var cycleStart by remember(record) { mutableStateOf(p.cycle?.start?.toString().orEmpty()) }
	var cycleLength by remember(record) { mutableStateOf(p.cycle?.length?.toString() ?: "28") }
	Screen {
		if (first) Head("Profile") else SubHead("Profile", nav)
		Row(Modifier.padding(bottom = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			NumTile("Weight", weight, "kg", Modifier.weight(1f)) { weight = it }
			NumTile("Height", height, "cm", Modifier.weight(1f)) { height = it }
			NumTile("Born", born, "", Modifier.weight(1f)) { born = it.filter { c -> c.isDigit() || c == '-' }.take(10) }
		}
		Row(Modifier.padding(bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			NumTile("Body fat", fat, "%", Modifier.weight(1f)) { fat = it }
			NumTile("Chest", chest, "cm", Modifier.weight(1f)) { chest = it }
			NumTile("Arm", arm, "cm", Modifier.weight(1f)) { arm = it }
			NumTile("Waist", waist, "cm", Modifier.weight(1f)) { waist = it }
		}
		Label("Body")
		Chips { for ((k, l) in BODY) Pill(l, sex == k) { sex = k } }
		Label("Equipment")
		Chips {
			for ((k, l) in EQUIPMENT) {
				val on = k in equipment
				Pill(if (k == Equipment.DUMBBELLS && on && dumbbells.isNotEmpty()) "$l up to $dumbbells kg" else l, on, if (k == Equipment.DUMBBELLS) "dumbbell" else null) {
					equipment = if (on) equipment - k else equipment + k
				}
			}
		}
		if (Equipment.DUMBBELLS in equipment) Row(Modifier.padding(bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			NumTile("Heaviest dumbbell", dumbbells, "kg", Modifier.weight(1f)) { dumbbells = it }
			Box(Modifier.weight(2f))
		}
		Label("Goal")
		Chips { for ((k, l) in GOALS) Pill(l, goal == k) { goal = k } }
		Label("Experience")
		Chips { for ((k, l) in EXPERIENCE) Pill(l, experience == k) { experience = k } }
		Label("Days a week")
		Chips { for (n in 1..6) Pill("$n", days == n) { days = n } }
		Label("Minutes per session")
		Chips { for (n in MINUTES) Pill("$n", minutes == n) { minutes = n } }
		Label("Limits")
		Chips { for ((k, l) in LIMITS) Pill(l, k in limits) { limits = if (k in limits) limits - k else limits + k } }
		if (sex == "female" && p.features.cycle) {
			Label("Cycle")
			Row(Modifier.padding(bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				NumTile("Last period started", cycleStart, "", Modifier.weight(2f)) { cycleStart = it.filter { c -> c.isDigit() || c == '-' }.take(10) }
				NumTile("Length", cycleLength, "days", Modifier.weight(1f)) { cycleLength = it.filter(Char::isDigit).take(2) }
			}
		}
		Gap(16)
		Btn(if (first) "Make my plan" else "Save", {
			val kit = EQUIPMENT.map { it.first }.filter { it in equipment }.map { k ->
				if (k == Equipment.DUMBBELLS) parse(dumbbells)?.let { "$k:${num(it)}" } ?: k else k
			}
			val fields = mutableMapOf<String, Any?>(
				"sex" to sex, "born" to born, "weight" to parse(weight), "height" to parse(height), "bodyfat" to parse(fat),
				"measures" to mapOf("chest" to parse(chest), "arm" to parse(arm), "waist" to parse(waist)).filterValues { it != null },
				"equipment" to kit, "goal" to goal, "experience" to experience, "days" to days, "minutes" to minutes,
				"limits" to LIMITS.map { it.first }.filter { it in limits },
			)
			if (sex == "female" && p.features.cycle && cycleStart.length == 10) fields["cycle"] = mapOf("start" to cycleStart, "length" to (cycleLength.toIntOrNull() ?: 28))
			val planned = listOf(p.sex != sex, p.equipment != kit, p.goal != goal, p.days != days, p.minutes != minutes, p.limits.toSet() != limits, p.experience != experience).any { it }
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

/** Train settings: every feature on or off (`profile.features`). */
@Composable
fun TrainSettingsPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val profile = remember(version) { Profile.of(app.repo.training.get("profile")) }
	fun set(key: String, on: Boolean) {
		val features = profile.features.values + (key to on)
		app.repo.training.put("profile", mapOf("features" to features))
		app.repo.train.flushSoon()
	}
	Screen {
		SubHead("Train settings", nav)
		// without a watch there is no Watch tab: it is chosen here
		val address by app.prefs.address.flow.collectAsState()
		if (address.isEmpty()) Panel(tight = true) {
			Line("watch", "Watch", "None", onClick = { nav.push(Page.Setup) }) { dev.pshell.lib.ui.Chevron() }
		}
		Panel(tight = true) {
			Line("cards_outline", "Collection cards") { Switch(profile.features.cards) { set("cards", it) } }
			Line("creation", "Reveal effects") { Switch(profile.features["effects"], enabled = profile.features.cards) { set("effects", it) } }
			Line("stairs_up", "Levels and variants") { Switch(profile.features.levels) { set("levels", it) } }
			Line("arrow_down_bold", "Lose levels when skipping") { Switch(profile.features["lose_levels"], enabled = profile.features.levels) { set("lose_levels", it) } }
			Line("fire", "Streak") { Switch(profile.features.streak) { set("streak", it) } }
			Line("calendar_today", "Sunday review") {
				Switch(profile.features.review) {
					set("review", it)
					app.repo.scope.launch { runCatching { app.repo.progress.schedule() } }
				}
			}
			if (profile.sex == "female") Line("calendar_today", "Cycle") { Switch(profile.features.cycle) { set("cycle", it) } }
		}
		Label("Coach")
		Panel(tight = true) {
			Line("monitor", "On the PC") { Switch(profile.features.coachPc) { set("coach_pc", it) } }
			Line("watch", "Watch buzzes and counts") { Switch(profile.features["watch"]) { set("watch", it) } }
			Line("music", "Start the workout playlist") { Switch(profile.features.playlist, enabled = profile.features.coachPc) { set("playlist", it) } }
		}
		BodySettingsSection(app)
	}
}
