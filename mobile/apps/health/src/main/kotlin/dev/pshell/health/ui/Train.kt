package dev.pshell.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.train.DishPart
import dev.pshell.health.train.Group
import dev.pshell.health.train.Ladders
import dev.pshell.health.train.Leveling
import dev.pshell.health.train.Trainer
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

enum class TrainTab(val label: String) { Plan("Plan"), Food("Food"), Progress("Progress"), Album("Album") }

/** What the Train tab keeps while the app runs: the area, today's chosen variants, the running session, the dish being built. */
class TrainNav {
	var tab by mutableStateOf(TrainTab.Plan)

	/** ladder key → the variant picked for today (Levels) */
	val swaps = mutableStateMapOf<String, String>()
	var swapsDay by mutableStateOf("")

	var session by mutableStateOf<Session?>(null)

	/** Album: the muscle group shown (or "achievements") */
	var albumGroup by mutableStateOf(Group.CHEST.key)

	/** new cards already opened by themselves after a workout */
	val autoShown = HashSet<String>()

	/** New dish */
	var dishId by mutableStateOf<String?>(null)
	var dishName by mutableStateOf("")
	var servings by mutableStateOf(1.0)
	val parts = mutableStateListOf<DishPart>()

	fun clearDish() {
		dishId = null
		dishName = ""
		servings = 1.0
		parts.clear()
	}
}

/** Train: Plan · Food · Progress, profile and settings in the head; a first start asks for the profile. */
@Composable
fun TrainScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val trainer = remember(version) { repo.train.trainer() }
	if (!remember(version) { repo.train.hasProfile() }) {
		ProfilePage(app, nav, first = true)
		return
	}
	val cards = trainer.profile.features.cards
	if (!cards && nav.train.tab == TrainTab.Album) nav.train.tab = TrainTab.Plan
	// cards earned by a workout just finished open by themselves
	val pending = if (cards) trainer.album.pending else emptyList()
	LaunchedEffect(pending.map { it.id }) {
		val fresh = pending.filter { it.id !in nav.train.autoShown && (trainer.album.stored[it.id]?.at ?: 0) > System.currentTimeMillis() - 3 * 60_000L }
		if (fresh.isEmpty() || nav.pages.isNotEmpty()) return@LaunchedEffect
		nav.train.autoShown += pending.map { it.id }
		nav.push(CardsPage.Reveal(pending.map { it.id }))
	}
	Screen {
		TrainHead(nav, cards)
		when (nav.train.tab) {
			TrainTab.Plan -> PlanTab(app, nav, trainer)
			TrainTab.Food -> FoodTab(app, shell, nav, trainer)
			TrainTab.Progress -> ProgressTab(app, nav, trainer)
			TrainTab.Album -> AlbumTab(app, nav, trainer)
		}
	}
}

@Composable
private fun TrainHead(nav: Nav, cards: Boolean) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text("Train", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(26f, 700, (-0.4).sp))
		SmallIcon("account_outline") { nav.push(Page.Profile) }
		SmallIcon("cog_outline") { nav.push(Page.TrainSettings) }
	}
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(CircleShape).background(Theme.colors.surface).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		for (t in TrainTab.entries.filter { cards || it != TrainTab.Album }) {
			val on = t == nav.train.tab
			Box(
				Modifier.weight(1f).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Color.Transparent).clickable { nav.train.tab = t }.padding(vertical = 8.dp),
				contentAlignment = Alignment.Center,
			) { Text(t.label, color = if (on) Theme.colors.primary else Theme.colors.muted, style = Theme.text(13f, if (on) 700 else 400)) }
		}
	}
}

@Composable
fun SmallIcon(icon: String, onClick: () -> Unit) {
	Box(Modifier.size(36.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, 18f) }
}

/** a sub-page's head: back and the title */
@Composable
fun SubHead(title: String, nav: Nav, icon: String = "arrow_left", trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.IconBtn(icon) { nav.pop() }
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(24f, 700, (-0.4).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** `.fd`: a food (or anything) with a thumb, two lines and an action */
@Composable
fun FoodRow(icon: String, title: String, sub: String, action: String? = null, onAction: () -> Unit = {}, muted: Boolean = false, onClick: (() -> Unit)? = null) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 4.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 19f, Theme.colors.muted) }
		Column(Modifier.weight(1f)) {
			Text(title, color = if (muted) Theme.colors.muted else Theme.colors.fg, style = Theme.text(14f, if (muted) 400 else 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (action != null) ActionPill(action, onAction)
	}
}

@Composable
fun ActionPill(text: String, onClick: () -> Unit) {
	Box(Modifier.clip(CircleShape).background(Theme.colors.primarySoft).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp)) {
		Text(text, color = Theme.colors.primary, style = Theme.text(12.5f, 600))
	}
}

/** `.kcal` / `.tot2`: numbers in tiles */
@Composable
fun Tiles(vararg tiles: Pair<String, String>, onClick: (() -> Unit)? = null) {
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for ((value, label) in tiles) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 11.dp, vertical = 9.dp)) {
				Text(value, color = Theme.colors.fg, style = Theme.text(18f, 700), maxLines = 1)
				Text(label, color = Theme.colors.muted, style = Theme.text(10.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

/** `.when2`: two or more choices in a pill */
@Composable
fun Segments(options: List<String>, selected: Int, bottom: Int = 12, onSelect: (Int) -> Unit) {
	Row(Modifier.padding(bottom = bottom.dp).fillMaxWidth().clip(CircleShape).background(Theme.colors.surface2).padding(3.dp)) {
		options.forEachIndexed { i, text ->
			val on = i == selected
			Box(Modifier.weight(1f).clip(CircleShape).background(if (on) Theme.colors.surface3 else Color.Transparent).clickable { onSelect(i) }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
				Text(text, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13f, if (on) 600 else 400), maxLines = 1)
			}
		}
	}
}

/** `.chg`: a change with its reason and an action */
@Composable
fun ChangeRow(icon: String, color: Color, title: String, why: String, action: String? = null, onAction: () -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Glyph(icon, 18f, color)
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(13f))
			if (why.isNotEmpty()) Text(why, color = Theme.colors.muted, style = Theme.text(11.5f))
		}
		if (action != null) Text(action, Modifier.clickable(onClick = onAction).padding(4.dp), color = Theme.colors.primary, style = Theme.text(12.5f, 600))
	}
}

fun kcalText(value: Double?): String = value?.let { dev.pshell.health.data.Format.count(Math.round(it).toInt()) } ?: "–"

fun grams(value: Double): String = if (value >= 10 || value == Math.floor(value)) Math.round(value).toString() else "%.1f".format(Locale.ROOT, value)

fun kg(value: Double): String = if (value == Math.floor(value)) value.toLong().toString() else "%.1f".format(Locale.ROOT, value)

private val SHORT = mapOf("mon" to "Mo", "tue" to "Tu", "wed" to "We", "thu" to "Th", "fri" to "Fr", "sat" to "Sa", "sun" to "Su")
private val KEYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

/** The days trained (plan sessions and the watch's workouts), by date. */
fun trainedDates(app: App, trainer: Trainer): Set<String> {
	val zone = ZoneId.systemDefault()
	val plan = trainer.sessions.keys.mapNotNull { it.removePrefix("ses:").toLongOrNull() }.map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
	val watch = app.repo.store.workouts.values.map { it.optString("date") }.filter { it.isNotEmpty() }
	return (plan + watch).toSet()
}

/** Today's items as the session runs them: with the variants picked in Levels. */
fun todayItems(trainer: Trainer, nav: Nav): Trainer.Today {
	val today = trainer.today()
	val t = nav.train
	if (t.swapsDay != trainer.today.toString()) {
		t.swaps.clear()
		t.swapsDay = trainer.today.toString()
	}
	if (t.swaps.isEmpty()) return today
	val items = today.items.map { item ->
		val key = item.exercise.ladder ?: Ladders.ladderOf(item.exercise.id)?.key
		val id = key?.let { t.swaps[it] }
		if (id == null || id == item.exercise.id) item
		else {
			val e = trainer.swapTo(item.exercise, id)
			val ladder = key.let(Ladders::byKey)
			Trainer.Item(e, ladder?.rungs?.firstOrNull { it.id == id }?.let { Ladders.label(it, trainer.library) } ?: trainer.library[id]?.name ?: id, item.variants)
		}
	}
	return today.copy(items = items)
}

private fun equipmentOf(trainer: Trainer, items: List<Trainer.Item>): String {
	val names = items.mapNotNull { trainer.library[it.exercise.id]?.equipment }.filter { it.isNotEmpty() && it != "body only" && it != "other" }.map {
		when (it) {
			"dumbbell" -> "dumbbells"
			"cable", "machine" -> "gym"
			"e-z curl bar" -> "barbell"
			"exercise ball" -> "ball"
			else -> it
		}
	}.distinct()
	return names.joinToString(", ")
}

@Composable
private fun PlanTab(app: App, nav: Nav, trainer: Trainer) {
	val repo = app.repo
	val today = remember(trainer, nav.train.swaps.toMap()) { todayItems(trainer, nav) }
	val totals = remember(trainer) { trainer.totals() }
	val targets = remember(trainer) { trainer.targets }
	val weekday = trainer.today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(16.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("calendar_today", 14f, Theme.colors.muted)
			Text("Today · $weekday", color = Theme.colors.muted, style = Theme.text(12f))
		}
		Text(today.name, Modifier.padding(top = 6.dp, bottom = 2.dp), color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.4).sp))
		if (!today.rest) {
			val equipment = equipmentOf(trainer, today.items)
			Text(
				"${today.items.size} exercises · about ${today.minutes} min" + if (equipment.isNotEmpty()) " · $equipment" else "",
				color = Theme.colors.muted, style = Theme.text(13f),
			)
			Gap(12)
			Chips(bottom = 0) {
				for (item in today.items.take(3)) Pill(item.name) {
					val ladder = item.exercise.ladder ?: Ladders.ladderOf(item.exercise.id)?.key
					val group = item.exercise.group ?: trainer.library[item.exercise.id]?.group ?: Group.CORE
					nav.push(Page.Levels(ladder, group.key))
				}
				if (today.items.size > 3) Pill("+${today.items.size - 3}")
			}
		}
		for (reason in today.reasons) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("swap_horizontal", 15f, Theme.colors.amber)
			Text(reason, color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		if (today.warmup && !today.rest) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("fire", 15f, Theme.colors.amber)
			Text("Longer warm-up", color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			dev.pshell.lib.ui.Btn("How I feel", { nav.push(Page.Feel) }, Modifier.weight(1f), primary = false, icon = "emoticon_outline", height = 46.dp, padding = 10.dp)
			if (!today.rest || nav.train.session != null) {
				val running = nav.train.session != null
				dev.pshell.lib.ui.Btn(if (running) "Resume" else "Start", {
					if (!running) nav.train.session = Session.start(app, todayItems(repo.train.trainer(), nav)).also { s ->
						s.ended = {
							if (nav.train.session === s) nav.train.session = null
							s.finish()
						}
					}
					nav.push(Page.Workout)
				}, Modifier.weight(1f), icon = "play", height = 46.dp, padding = 10.dp)
			}
		}
	}
	if (trainer.profile.features.cards) {
		val pending = trainer.album.pending
		if (pending.isNotEmpty()) NewCardsRow(pending.size) { nav.push(CardsPage.Reveal(pending.map { it.id })) }
	}
	// Ate something
	Row(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.green.copy(alpha = 0.14f))
			.clickable { nav.push(Page.AddFood()) }.padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.green), contentAlignment = Alignment.Center) {
			Glyph("silverware_fork_knife", 22f, Color(0xFF0F1A10))
		}
		Column(Modifier.weight(1f)) {
			Text("Ate something", color = Theme.colors.fg, style = Theme.text(15.5f, 700))
			Text(
				kcalText(totals["kcal"] ?: 0.0) + (targets.kcal?.let { " of ${dev.pshell.health.data.Format.count(it)}" } ?: "") + " kcal today",
				color = Theme.colors.muted, style = Theme.text(11.5f),
			)
		}
	}
	Week(app, trainer)
	val changes = remember(trainer) {
		trainer.changes.filter { !it.undone && it.ended == null && it.activeOn(trainer.today) && it.what.isNotEmpty() }.sortedByDescending { it.id }
	}
	if (changes.isNotEmpty()) {
		Label("The plan changed")
		Panel(tight = true) {
			for (c in changes) ChangeRow(
				if (c.key.startsWith("fb:")) "emoticon_outline" else if (c.key == "rebuild") "refresh" else "swap_horizontal", Theme.colors.amber,
				c.what, c.why, "Undo",
			) { repo.train.apply(repo.train.trainer().undo(c.id)) }
		}
	}
}

@Composable
private fun Week(app: App, trainer: Trainer) {
	val plan = trainer.plan ?: return
	val monday = trainer.today.minusDays((trainer.today.dayOfWeek.value - 1).toLong())
	val trained = remember(trainer) { trainedDates(app, trainer) }
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
		KEYS.forEachIndexed { i, key ->
			val date = monday.plusDays(i.toLong())
			val day = plan.split[key]
			val now = date == trainer.today
			val done = date.toString() in trained && !date.isAfter(trainer.today)
			val bg = when {
				done -> Theme.colors.green.copy(alpha = 0.13f)
				now -> Theme.colors.primarySoft
				else -> Theme.colors.surface
			}
			val fg = when {
				done -> Theme.colors.green
				now -> Theme.colors.primary
				day == null -> Theme.colors.faint
				else -> Theme.colors.fg
			}
			Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(bg).padding(top = 8.dp, bottom = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				Text(SHORT.getValue(key), color = Theme.colors.muted, style = Theme.text(11f))
				Text(day?.name?.substringBefore(' ') ?: "Rest", Modifier.padding(top = 3.dp), color = fg, style = Theme.text(12f, if (day == null) 400 else 600), maxLines = 1, overflow = TextOverflow.Clip, textAlign = TextAlign.Center)
			}
		}
	}
}

/** Levels: the variants of a ladder (or of every ladder of a group) for the group's level, easier a tap away. */
@Composable
fun LevelsPage(app: App, nav: Nav, page: Page.Levels) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val trainer = remember(version) { repo.train.trainer() }
	val group = Group.of(page.group) ?: Group.CORE
	val ladders = remember(trainer, page) {
		val own = page.ladder?.let(Ladders::byKey)
		if (own != null) listOf(own) else Ladders.CORE.filter { it.group == group }.ifEmpty { listOf(Ladders.generated(trainer.library, group)) }
	}
	val title = if (ladders.size == 1) ladders[0].name else group.label
	Screen {
		SubHead(title, nav)
		val levels = trainer.levels
		val g = levels.of(group)
		Row(
			Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(horizontal = 16.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Glyph("arm_flex_outline", 30f, Theme.colors.primary)
			Column {
				Text("${group.label} · level ${g.level}", color = Theme.colors.fg, style = Theme.text(15f, 700))
				if (g.level < Leveling.MAX) Text("${Math.round(levels.progress(group) * 100)} % to level ${g.level + 1}", color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
		val profile = trainer.profile
		for (ladder in ladders) {
			val variants = Ladders.variants(ladder, g.level, trainer.library, profile.have, profile.limits)
			if (ladders.size > 1) Label(ladder.name) else Label("Variant for your level")
			if (variants == null) {
				Panel { Muted("Not possible with your equipment and limits") }
				continue
			}
			val chosen = nav.train.swaps[ladder.key].takeIf { nav.train.swapsDay == trainer.today.toString() } ?: variants.default.id
			val rungs = (variants.easier + variants.default + variants.harder).sortedBy { it.level }
			Panel(tight = true) {
				for (rung in rungs) {
					val locked = rung in variants.harder && !trainer.album.unlocked(rung.id)
					val on = rung.id == chosen
					Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primarySoft else Color.Transparent)
							.clickable(enabled = !locked) {
								nav.train.swapsDay = trainer.today.toString()
								if (rung.id == variants.default.id) nav.train.swaps.remove(ladder.key) else nav.train.swaps[ladder.key] = rung.id
							}.padding(10.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
					) {
						Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface3), contentAlignment = Alignment.Center) {
							Text("${rung.level}", color = if (on) Theme.colors.onPrimary else Theme.colors.muted, style = Theme.text(12.5f, 700))
						}
						Column(Modifier.weight(1f)) {
							Text(Ladders.label(rung, trainer.library), color = if (locked) Theme.colors.faint else Theme.colors.fg, style = Theme.text(14f))
							val sub = when {
								locked -> "From level ${rung.level}"
								rung in variants.harder -> "Unlocked"
								rung == variants.default -> "Default now"
								else -> ""
							}
							if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(11.5f))
						}
						if (locked) Glyph("lock_outline", 19f, Theme.colors.faint) else if (on) Glyph("check_circle", 19f, Theme.colors.primary)
					}
				}
			}
		}
		val fell = g.fell
		if (fell != null) {
			val back = remember(trainer) { trainer.sessionsBack(group) }
			Row(
				Modifier.padding(top = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.red.copy(alpha = 0.1f)).padding(horizontal = 12.dp, vertical = 10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Glyph("arrow_down_bold", 18f, Theme.colors.red)
				Column {
					Text("${group.label} fell to level ${g.level}", color = Theme.colors.fg, style = Theme.text(13f))
					if (back != null) Text("Back to level $fell with about $back session${if (back == 1) "" else "s"}", color = Theme.colors.muted, style = Theme.text(11.5f))
				}
			}
		}
	}
}

@Composable
fun Gap(h: Int) = Box(Modifier.height(h.dp))

fun dayOfMs(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
