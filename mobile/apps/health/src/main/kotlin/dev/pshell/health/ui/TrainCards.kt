package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.Lang
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.PcCoach
import dev.pshell.health.train.Album
import dev.pshell.health.train.Card
import dev.pshell.health.train.CardKind
import dev.pshell.health.train.Change
import dev.pshell.health.train.Frame
import dev.pshell.health.train.Group
import dev.pshell.health.train.Ladders
import dev.pshell.health.train.Mark
import dev.pshell.health.train.Moves
import dev.pshell.health.train.Rarity
import dev.pshell.health.train.Tone
import dev.pshell.health.train.Trainer
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlin.math.max
import kotlinx.coroutines.launch
import kotlin.random.Random

/** The collection's pages (docs/mockups/workout-planner.html: New card, Album, Rarities, Sunday). */
sealed interface CardsPage : Page {
	/** cards to reveal one after the other */
	data class Reveal(val ids: List<String>) : CardsPage
	data class Detail(val id: String) : CardsPage
	data object Rarities : CardsPage
	data object Unlocks : CardsPage
	data object Week : CardsPage
}

@Composable
fun CardsPages(app: App, nav: Nav, page: CardsPage) {
	when (page) {
		is CardsPage.Reveal -> androidx.compose.runtime.key(page) { RevealPage(app, nav, page.ids) }
		is CardsPage.Detail -> androidx.compose.runtime.key(page) { CardDetailPage(app, nav, page.id) }
		CardsPage.Rarities -> RaritiesPage(app, nav)
		CardsPage.Unlocks -> UnlocksPage(app, nav)
		CardsPage.Week -> WeekPage(app, nav)
	}
}

// ── colours ────────────────────────────────────────────────────────────────

fun Rarity.color(): Color = when (this) {
	Rarity.COMMON -> Color(0xFFB8B0A8)
	Rarity.UNCOMMON -> Color(0xFF84D487)
	Rarity.RARE -> Color(0xFF86B1FF)
	Rarity.EPIC -> Color(0xFFC58BFF)
	Rarity.LEGENDARY -> Color(0xFFFFC671)
	Rarity.MYTHIC -> Color(0xFFFF6FB5)
}

private fun Frame.color(): Color = when (this) {
	Frame.BRONZE -> Color(0xFFC98A56)
	Frame.SILVER -> Color(0xFFCDD3DC)
	Frame.GOLD -> Color(0xFFE8B74A)
}

// ── the art ────────────────────────────────────────────────────────────────

private val marksCache = HashMap<String, List<Mark>>()

/** A card's picture: the movement as a figure (exercises), an icon (achievements, sets). */
@Composable
fun CardArt(card: Card, color: Color, modifier: Modifier = Modifier) {
	val exercise = card.exercise
	if (exercise == null) {
		BoxWithConstraints(modifier.aspectRatio(100f / 70f), contentAlignment = Alignment.Center) {
			Glyph(card.icon ?: "trophy", with(LocalDensity.current) { (maxHeight * 0.62f).toPx() / density }, color)
		}
		return
	}
	if (exercise.category == "stretching" || exercise.id.startsWith("PS_")) {
		val guide = remember(card.id) { dev.pshell.health.train.Form.guide(exercise) }
		FormFigure(guide, exercise.equipment, modifier.aspectRatio(100f / 70f), color)
		return
	}
	val marks = remember(card.id) { synchronized(marksCache) { marksCache.getOrPut(card.id) { Moves.marks(exercise) } } }
	val prop = Theme.colors.surface3
	val faint = Theme.colors.faint
	Canvas(modifier.aspectRatio(100f / 70f)) {
		val s = size.width / 100f
		fun tone(t: Tone): Color = when (t) {
			Tone.FIGURE -> color
			Tone.FAR -> color.copy(alpha = color.alpha * 0.55f)
			Tone.PROP -> prop
			Tone.GROUND -> faint
			Tone.MOTION -> color.copy(alpha = color.alpha * 0.7f)
		}
		for (m in marks) when (m) {
			is Mark.Stroke -> {
				val path = Path()
				m.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x * s, p.y * s) else path.lineTo(p.x * s, p.y * s) }
				drawPath(path, tone(m.tone), style = Stroke(m.width * s, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (m.dashed) PathEffect.dashPathEffect(floatArrayOf(3 * s, 4 * s)) else null))
			}
			is Mark.Dot -> if (m.fill) drawCircle(tone(m.tone), m.r * s, Offset(m.c.x * s, m.c.y * s))
			else drawCircle(tone(m.tone), m.r * s, Offset(m.c.x * s, m.c.y * s), style = Stroke(1.6f * s))
			is Mark.Box -> drawRoundRect(tone(m.tone), Offset(m.x * s, m.y * s), Size(m.w * s, m.h * s), CornerRadius(m.r * s, m.r * s))
		}
	}
}

// ── the card ───────────────────────────────────────────────────────────────

/** How much of the card shows: the grid's (rarity, art, name), the full one. */
enum class CardSize { SMALL, FULL }

/**
 * `.tcard`: rarity and number, the art, the name (✦ = foil), what it is,
 * the frame; rare and up shimmer, epic and up glow; a locked one is a
 * silhouette with a lock. [tilt] moves the shimmer (the gyro on the reveal).
 */
@Composable
fun TradingCard(
	card: Card,
	album: Album,
	modifier: Modifier = Modifier,
	size: CardSize = CardSize.FULL,
	locked: Boolean = !album.has(card.id),
	effects: Boolean = true,
	tilt: Offset = Offset.Zero,
	onClick: (() -> Unit)? = null,
) {
	val c = card.rarity.color()
	val frame = if (card.kind == CardKind.EXERCISE) album.frame(card.id) else null
	val foil = card.kind == CardKind.EXERCISE && album.foil(card.id)
	val shimmer = effects && !locked && card.rarity >= Rarity.RARE
	val glow = effects && !locked && card.rarity >= Rarity.EPIC
	val time = if (shimmer || glow) rememberInfiniteTransition(label = "card") else null
	val sweep = time?.animateFloat(-0.35f, 0.35f, infiniteRepeatable(tween(if (card.rarity >= Rarity.LEGENDARY) 2200 else 3200, easing = LinearEasing), RepeatMode.Reverse), label = "holo")
	val pulse = time?.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "glow")
	BoxWithConstraints(modifier.aspectRatio(150f / 214f)) {
		val w = maxWidth
		val k = w.value / 150f
		val radius = (16 * k).coerceAtLeast(8f).dp
		val shape = RoundedCornerShape(radius)
		val bg = when {
			locked -> Brush.linearGradient(listOf(Theme.colors.surface, Theme.colors.surface))
			card.rarity == Rarity.MYTHIC -> Brush.linearGradient(listOf(Color(0xFF3A1630), Color(0xFF120A10)))
			else -> Brush.linearGradient(listOf(lerp(Theme.colors.surface2, c, 0.16f), Theme.colors.surface))
		}
		val edge = when {
			locked -> Theme.colors.line
			frame != null -> frame.color()
			else -> c.copy(alpha = 0.55f)
		}
		Box(
			Modifier.fillMaxSize().clip(shape).background(bg).border((if (frame != null && !locked) 2.5f * k.coerceAtLeast(0.6f) else 1.2f).dp, edge, shape)
				.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
				.drawWithContent {
					drawContent()
					if (sweep != null && shimmer) {
						val x = (sweep.value + tilt.x * 0.4f) * this.size.width
						val y = (sweep.value * 0.3f + tilt.y * 0.4f) * this.size.height
						drawRect(Brush.linearGradient(
							listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), c.copy(alpha = 0.18f), Color.White.copy(alpha = 0.1f), Color.Transparent),
							start = Offset(x - this.size.width * 0.4f, y), end = Offset(x + this.size.width * 0.6f, y + this.size.height),
						))
					}
					if (pulse != null && glow) drawRoundRect(c.copy(alpha = 0.55f * pulse.value), cornerRadius = CornerRadius(radius.toPx()), style = Stroke(3.dp.toPx()))
				},
		) {
			Column(Modifier.fillMaxSize().padding(horizontal = (10 * k).dp, vertical = (8 * k).dp).alpha(if (locked) 0.3f else 1f)) {
				Row(Modifier.fillMaxWidth()) {
					Text(if (locked) "" else tr(card.rarity.label).uppercase(), Modifier.weight(1f), color = c, style = Theme.text(9.5f * k, 700, (0.8f * k).sp), maxLines = 1, overflow = TextOverflow.Clip)
					Text(card.numberText, color = if (locked) Theme.colors.muted else c, style = Theme.text(9.5f * k, 700), maxLines = 1)
				}
				Box(Modifier.padding(top = (6 * k).dp).fillMaxWidth().height((96 * k).dp).clip(RoundedCornerShape((10 * k).dp)).background(Color.Black.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
					CardArt(card, if (locked) Theme.colors.muted else c, Modifier.fillMaxWidth(0.88f))
				}
				Text(
					card.name + if (foil && !locked) " ✦" else "", Modifier.padding(top = (8 * k).dp),
					color = Theme.colors.fg, style = Theme.text(14f * k, 700), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = (16 * k).sp,
				)
				if (size == CardSize.FULL) {
					Text(subOf(card), Modifier.padding(top = (4 * k).dp), color = Theme.colors.muted, style = Theme.text(10.5f * k), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Box(Modifier.weight(1f))
					if (!locked) Text(frameText(card, album), color = Theme.colors.faint, style = Theme.text(9.5f * k), maxLines = 1)
				}
			}
			if (locked) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph("lock_outline", 22f * k.coerceAtLeast(0.7f), Theme.colors.muted) }
		}
	}
}

fun subOf(card: Card): String = when (card.kind) {
	CardKind.EXERCISE -> tr("%s · level %d", card.group?.label?.let { tr(it) } ?: "", card.level)
	CardKind.SET -> tr("%s · set", card.group?.label?.let { tr(it) } ?: "")
	CardKind.ACHIEVEMENT -> tr("Achievement")
}

fun frameText(card: Card, album: Album): String = when (card.kind) {
	CardKind.EXERCISE -> {
		val n = album.sets(card.id)
		val f = album.frame(card.id)
		(if (f != null) "${tr(f.label)} · " else "") + trn(n, "%d set", "%d sets")
	}
	else -> tr("1 of 1")
}

// ── Album ──────────────────────────────────────────────────────────────────

private const val ACHIEVEMENTS = "achievements"

/** Album: how many of all, the rarities, the sets of a group, the cards (locked ones as silhouettes). */
@Composable
fun AlbumTab(app: App, nav: Nav, trainer: Trainer) {
	val album = trainer.album
	val catalog = album.catalog
	val pending = album.pending
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
		Text("${album.ownedCount}", color = Theme.colors.fg, style = Theme.text(30f, 700, (-1).sp))
		Text(tr(" of %d", album.total), Modifier.padding(bottom = 5.dp), color = Theme.colors.muted, style = Theme.text(14f))
	}
	RarityRings(album) { nav.push(CardsPage.Rarities) }
	if (pending.isNotEmpty()) NewCardsRow(pending.size) { nav.push(CardsPage.Reveal(pending.map { it.id })) }
	val selected = nav.train.albumGroup
	ChipRow {
		for (g in Group.entries) Pill(tr(g.label), selected == g.key) { nav.train.albumGroup = g.key }
		Pill(tr("Achievements"), selected == ACHIEVEMENTS) { nav.train.albumGroup = ACHIEVEMENTS }
	}
	val group = Group.of(selected)
	val cards = remember(trainer, selected) {
		if (group == null) catalog.achievements
		else {
			val sets = catalog.sets.filter { it.group == group }
			val inSets = sets.flatMap { s -> s.members + s.bonus }.distinct().mapNotNull { catalog[it] }
			inSets + catalog.forGroup(group).filter { it !in inSets }.sortedWith(compareBy({ !album.has(it.id) }, { it.level }, { it.name }))
		}
	}
	if (group != null) for (set in catalog.sets.filter { it.group == group }) {
		val n = album.progress(set)
		Row(Modifier.padding(bottom = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Text(tr(set.name), Modifier.width(130.dp), color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(Theme.colors.surface3)) {
				Box(Modifier.fillMaxWidth(n.toFloat() / set.members.size).height(6.dp).clip(CircleShape).background(if (n == set.members.size) Theme.colors.green else Theme.colors.primary))
			}
			Text("$n/${set.members.size}", color = Theme.colors.muted, style = Theme.text(12f, 600))
		}
	}
	var all by remember(selected) { mutableStateOf(false) }
	val shown = if (all) cards else cards.take(24)
	Gap(4)
	CardGrid(shown, album, effects = trainer.profile.features.effects) { nav.push(CardsPage.Detail(it.id)) }
	if (!all && cards.size > shown.size) Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
		Pill(tr("All %d", cards.size)) { all = true }
	}
}

@Composable
fun CardGrid(cards: List<Card>, album: Album, columns: Int = 4, effects: Boolean = true, onClick: (Card) -> Unit) {
	for (row in cards.chunked(columns)) Row(Modifier.padding(bottom = 7.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
		for (card in row) TradingCard(card, album, Modifier.weight(1f), CardSize.SMALL, effects = effects) { onClick(card) }
		repeat(columns - row.size) { Box(Modifier.weight(1f)) }
	}
}

@Composable
private fun RarityRings(album: Album, onClick: () -> Unit) {
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().clickable(onClick = onClick), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (r in Rarity.entries) {
			val (have, total) = album.count(r)
			Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
				Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
					RingArc(if (total == 0) 0f else max(have.toFloat() / total, if (have > 0) 0.04f else 0f), r.color(), Modifier.size(38.dp), 4f)
					Text("$have", color = Theme.colors.fg, style = Theme.text(11f, 700))
				}
				Text(r.short, Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(10f), maxLines = 1)
			}
		}
	}
}

@Composable
fun NewCardsRow(count: Int, onOpen: () -> Unit) {
	Row(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Rarity.EPIC.color().copy(alpha = 0.14f)).clickable(onClick = onOpen)
			.padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph("cards_outline", 22f, Rarity.EPIC.color())
		Text(trn(count, "%d new card", "%d new cards"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 700))
		ActionPill(tr("Open"), onOpen)
	}
}

// ── one card ───────────────────────────────────────────────────────────────

@Composable
fun CardDetailPage(app: App, nav: Nav, id: String) {
	val version by app.repo.version.collectAsState()
	val trainer = remember(version) { app.repo.train.trainer() }
	val album = trainer.album
	val card = album.catalog[id] ?: return
	val owned = album.has(id)
	Screen {
		SubHead(if (owned || card.kind != CardKind.EXERCISE) card.name else card.name, nav)
		Box(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) {
			TradingCard(card, album, Modifier.width(220.dp), effects = trainer.profile.features.effects)
		}
		Panel(tight = true) {
			if (card.kind == CardKind.EXERCISE) {
				Line("stairs_up", tr("%s · level %d", tr(card.group?.label ?: ""), card.level), tr(card.rarity.label))
				val n = album.sets(id)
				val next = Frame.next(n)
				Line("check_circle", trn(n, "%d clean set", "%d clean sets"), listOfNotNull(album.frame(id)?.label?.let { tr(it) }, next?.let { tr("%d to %s", it.sets - n, tr(it.label)) }).joinToString(" · "))
				val records = album.records[id].orEmpty()
				if (records.isNotEmpty()) Line("trophy_outline", trn(records.size, "%d record", "%d records") + " ✦", records.last().toString())
				for (set in album.catalog.setsOf(id)) Line("cards_outline", tr(set.name), tr("%d of %d", album.progress(set), set.members.size))
				val ladder = Ladders.ladderOf(id)
				val group = card.group
				if (group != null) Line("swap_horizontal", ladder?.name ?: tr(group.label), tr("Variants"), onClick = { nav.push(Page.Levels(ladder?.key, group.key)) }) {
					Glyph("chevron_right", 18f, Theme.colors.muted)
				}
			} else {
				Line(card.icon ?: "trophy", tr(card.about), if (owned) tr(card.rarity.label) else tr("Locked"))
				if (card.kind == CardKind.SET) {
					val set = album.catalog.sets.firstOrNull { it.bonus == id }
					if (set != null) Line("cards_outline", tr(set.name), tr("%d of %d", album.progress(set), set.members.size))
				}
			}
		}
		val how = card.exercise?.how.orEmpty()
		if (how.isNotEmpty()) {
			Label(tr("How to"))
			Panel { Text(how, color = Theme.colors.fg, style = Theme.text(13.5f), lineHeight = 20.sp) }
		}
	}
}

// ── rarities ───────────────────────────────────────────────────────────────

@Composable
fun RaritiesPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val trainer = remember(version) { app.repo.train.trainer() }
	val album = trainer.album
	Screen {
		SubHead(tr("Rarities"), nav)
		for (r in Rarity.entries) {
			val (have, total) = album.count(r)
			val sample = remember(trainer, r) { album.catalog.cards.filter { it.rarity == r }.let { list -> list.firstOrNull { album.has(it.id) } ?: list.firstOrNull() } }
			Row(
				Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				if (sample != null) TradingCard(sample, album, Modifier.width(64.dp), CardSize.SMALL, effects = trainer.profile.features.effects) { nav.push(CardsPage.Detail(sample.id)) }
				Column(Modifier.weight(1f)) {
					Text(tr(r.label), color = r.color(), style = Theme.text(16f, 700))
					Text(r.levels?.let { tr("Level %d–%d", it.first, it.last) } ?: tr("Achievements"), color = Theme.colors.muted, style = Theme.text(12.5f))
				}
				Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
					RingArc(if (total == 0) 0f else max(have.toFloat() / total, if (have > 0) 0.04f else 0f), r.color(), Modifier.size(52.dp), 5f)
					Text("$have", color = Theme.colors.fg, style = Theme.text(13f, 700))
				}
				Text(tr("of %d", total), Modifier.width(48.dp), color = Theme.colors.muted, style = Theme.text(12f))
			}
		}
		Panel(tight = true) {
			Line(null, tr("✦ Foil"), tr("After a record"))
			for (f in Frame.entries) Line(null, tr(f.label), tr("%d clean sets", f.sets)) {
				Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).border(2.5.dp, f.color(), RoundedCornerShape(4.dp)))
			}
		}
	}
}

// ── unlocks ────────────────────────────────────────────────────────────────

@Composable
fun UnlocksPage(app: App, nav: Nav) {
	val train = app.repo.train
	val version by app.repo.version.collectAsState()
	val trainer = remember(version) { train.trainer() }
	val options = remember(trainer) { trainer.unlockOptions() }
	val ready = trainer.levels.unlocks
	Screen {
		SubHead(tr("Unlocks"), nav) {
			Text(tr("%d ready", ready), color = Rarity.EPIC.color(), style = Theme.text(13f, 600))
		}
		if (ready <= 0 || options.isEmpty()) {
			Empty("cards_outline", if (ready <= 0) tr("No unlocks ready") else tr("Every variant is yours"))
			return@Screen
		}
		for (row in options.chunked(3)) Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (card in row) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
				TradingCard(card, trainer.album, Modifier.fillMaxWidth(), CardSize.SMALL, locked = true) {
					val puts = train.trainer().spend(card.id)
					if (puts.isEmpty()) return@TradingCard
					train.apply(puts)
					val ids = puts.filter { it.id == "cards" }.flatMap { it.fields.keys }.filter { !it.startsWith("b:") }
					nav.pop()
					nav.push(CardsPage.Reveal(listOf(card.id) + (ids - card.id)))
				}
				Text(tr(card.group?.label ?: ""), Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
			}
			repeat(3 - row.size) { Box(Modifier.weight(1f)) }
		}
	}
}

// ── the reveal ─────────────────────────────────────────────────────────────

/** The phone's tilt from gravity (−1..1 each way), for the holo shimmer; zero without a sensor. */
@Composable
private fun rememberTilt(on: Boolean): Offset {
	var tilt by remember { mutableStateOf(Offset.Zero) }
	val context = LocalContext.current
	DisposableEffect(on) {
		val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
		val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
		val listener = object : SensorEventListener {
			override fun onSensorChanged(event: SensorEvent) {
				val x = (-event.values[0] / 9.81f).coerceIn(-1f, 1f)
				val y = ((event.values[1] - 6.5f) / 9.81f).coerceIn(-1f, 1f)
				tilt = Offset(tilt.x * 0.8f + x * 0.2f, tilt.y * 0.8f + y * 0.2f)
			}

			override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
		}
		if (on && manager != null && sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
		onDispose { manager?.unregisterListener(listener) }
	}
	return tilt
}

/** What a PC shows of a card (PcCoach.showCard). */
private fun payload(card: Card, album: Album): Map<String, Any?> = mapOf(
	"name" to card.name, "rarity" to card.rarity.key, "sub" to subOf(card), "number" to card.numberText,
	"frame" to album.frame(card.id)?.label, "foil" to album.foil(card.id), "kick" to "${card.rarity.label} unlocked",
)

@Composable
fun RevealPage(app: App, nav: Nav, ids: List<String>) {
	val repo = app.repo
	val train = repo.train
	val version by repo.version.collectAsState()
	val trainer = remember(version) { train.trainer() }
	val album = trainer.album
	val cards = remember(ids) { ids.mapNotNull { album.catalog[it] } }
	var index by remember { mutableIntStateOf(0) }
	if (cards.isEmpty()) {
		LaunchedEffect(Unit) { nav.pop() }
		return
	}
	val card = cards[index.coerceIn(0, cards.lastIndex)]
	val features = trainer.profile.features
	val effects = features.effects
	val c = card.rarity.color()
	val big = card.rarity >= Rarity.LEGENDARY
	val flip = remember(card.id) { Animatable(if (effects) 180f else 0f) }
	val flash = remember(card.id) { Animatable(0f) }
	LaunchedEffect(card.id) {
		train.apply(train.trainer().seen(listOf(card.id)))
		if (features.watch) runCatching { dev.pshell.health.watch.Link.buzz(dev.pshell.zepp.Buzz.Kind.SET_DONE) }
		if (!effects) return@LaunchedEffect
		kotlinx.coroutines.coroutineScope {
			launch { flip.animateTo(0f, tween(1400, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f))) }
			kotlinx.coroutines.delay(520)
			flash.snapTo(if (big) 0.85f else 0.55f)
			flash.animateTo(0f, tween(if (big) 900 else 600))
		}
	}
	val tilt = rememberTilt(effects)
	val time = rememberInfiniteTransition(label = "reveal")
	val spin = time.animateFloat(0f, 360f, infiniteRepeatable(tween(if (big) 14_000 else 18_000, easing = LinearEasing)), label = "rays")
	val rise = time.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "sparks")
	val sparks = remember(card.id) {
		val n = when (card.rarity) {
			Rarity.COMMON -> 0
			Rarity.UNCOMMON -> 6
			Rarity.RARE -> 10
			Rarity.EPIC -> 14
			else -> 24
		}
		val r = Random(card.number)
		List(n) { Triple(0.15f + r.nextFloat() * 0.7f, r.nextFloat(), 2f + r.nextFloat() * 2.5f) }
	}
	val dark = Color(0xFF0A0807)
	Box(
		Modifier.fillMaxSize().background(if (effects) Brush.radialGradient(listOf(c.copy(alpha = 0.38f), dark), radius = 1400f) else Brush.linearGradient(listOf(Theme.colors.bg, Theme.colors.bg))),
	) {
		if (effects) Canvas(Modifier.fillMaxSize()) {
			val center = Offset(size.width / 2, size.height * 0.42f)
			if (card.rarity >= Rarity.EPIC) {
				val r = max(size.width, size.height) * 1.1f
				rotate(spin.value, center) {
					val wedges = if (big) 30 else 20
					for (i in 0 until wedges) drawArc(
						c.copy(alpha = if (big) 0.24f else 0.14f), i * 360f / wedges, 360f / wedges / 3f, true,
						Offset(center.x - r, center.y - r), Size(r * 2, r * 2),
					)
				}
			}
			for ((x, delay, radius) in sparks) {
				val t = (rise.value + delay) % 1f
				val y = size.height * (0.66f - 0.36f * t)
				val a = (1f - t) * 0.9f
				drawCircle(c.copy(alpha = a * 0.35f), radius * 3f * density, Offset(size.width * x, y))
				drawCircle(c.copy(alpha = a), radius * density, Offset(size.width * x, y))
			}
		}
		Column(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(
				tr("%s unlocked", tr(card.rarity.label)) + if (cards.size > 1) " · " + tr("%d of %d", index + 1, cards.size) else "",
				Modifier.padding(bottom = 16.dp), color = if (effects) c else Theme.colors.muted, style = Theme.text(12f, 700, 3.sp),
			)
			val width = if (big) 230.dp else 200.dp
			Box(
				Modifier.width(width).graphicsLayer {
					val f = flip.value
					rotationY = f + if (f == 0f) tilt.x * 8f else 0f
					rotationX = if (f == 0f) -tilt.y * 6f else 0f
					cameraDistance = 14f * density
					val sc = 0.6f + 0.4f * (1f - f / 180f) + if (f in 0.5f..40f) 0.06f * (f / 40f) else 0f
					scaleX = sc
					scaleY = sc
				},
			) {
				if (flip.value > 90f) CardBack(card.rarity, Modifier.fillMaxWidth())
				else TradingCard(card, album, Modifier.fillMaxWidth(), locked = false, effects = effects, tilt = tilt)
			}
			Text(reason(card, album, trainer), Modifier.padding(top = 22.dp), color = Theme.colors.muted, style = Theme.text(13.5f), textAlign = TextAlign.Center)
			setLine(card, album)?.let { Text(it, color = Theme.colors.fg, style = Theme.text(13.5f, 700), textAlign = TextAlign.Center) }
			Box(Modifier.weight(1f))
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				if (features.coachPc) Btn(tr("Show on the PC"), {
					val shown = payload(card, album)
					repo.scope.launch { if (!PcCoach.showCard(app.core, shown)) repo.say(tr("No PC to show it")) }
				}, Modifier.weight(1f), primary = false, height = 52.dp, padding = 8.dp)
				val last = index >= cards.lastIndex
				Btn(if (last) tr("To the album") else tr("Next"), {
					if (!last) index++
					else {
						train.apply(train.trainer().seen(ids))
						progressSeg = "cards"
						nav.go(TabId.Progress)
						card.group?.let { nav.train.albumGroup = it.key } ?: run { if (card.kind == CardKind.ACHIEVEMENT) nav.train.albumGroup = ACHIEVEMENTS }
					}
				}, Modifier.weight(1f), height = 52.dp, padding = 8.dp)
			}
		}
		if (flash.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value)))
	}
}

@Composable
private fun CardBack(rarity: Rarity, modifier: Modifier) {
	val c = rarity.color()
	Box(
		modifier.aspectRatio(150f / 214f).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(lerp(Color(0xFF15110F), c, 0.35f), Color(0xFF15110F))))
			.border(2.dp, c.copy(alpha = 0.7f), RoundedCornerShape(16.dp)),
		contentAlignment = Alignment.Center,
	) { Text("✦", color = c, style = Theme.text(54f, 700)) }
}

private fun reason(card: Card, album: Album, trainer: Trainer): String {
	val owned = album.stored[card.id]
	return when (owned?.how) {
		"done" -> if (owned.at > 0 && dayOfMs(owned.at) == trainer.today) tr("First clean set today") else tr("First clean set")
		"unlock" -> tr("Unlocked")
		"booster" -> tr("Sunday booster")
		else -> card.about.ifEmpty { subOf(card) }
	}
}

private fun setLine(card: Card, album: Album): String? {
	val set = album.catalog.setsOf(card.id).maxByOrNull { album.progress(it) } ?: return null
	val n = album.progress(set)
	return if (n == set.members.size) tr("%s %d of %d complete · bonus card", tr(set.name), n, set.members.size) else tr("%s %d of %d", tr(set.name), n, set.members.size)
}

// ── the week ───────────────────────────────────────────────────────────────

private fun hours(minutes: Int): String = if (minutes >= 60) "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')}" else tr("%d min", minutes)

/** Sunday: the week in review, what changes next week (Adjust / Looks good), the booster. */
@Composable
fun WeekPage(app: App, nav: Nav) {
	val repo = app.repo
	val train = repo.train
	val version by repo.version.collectAsState()
	val trainer = remember(version) { train.trainer() }
	val features = trainer.profile.features
	val week = remember(trainer) { trainer.week() }
	val streak = remember(trainer) { trainer.streak(trainedDates(app, trainer), train.headaches()) }
	val (review, recent) = remember(trainer) { trainer.nextWeek(train.days(), train.headaches()) }
	val resting = remember(trainer) {
		val from = week.monday.toString()
		val to = week.monday.plusDays(6).toString()
		repo.days().filter { it.date in from..to && it.resting > 0 }.map { it.resting }.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }
	}
	var adjust by remember { mutableStateOf(false) }
	val skip = remember { mutableStateListOf<String>() }
	Screen {
		Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) { dev.pshell.lib.ui.IconBtn("arrow_left") { nav.pop() } }
		Text(tr("Your week"), Modifier.padding(top = 4.dp, bottom = 2.dp), color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.4).sp))
		val parts = listOfNotNull(
			if (week.planned > 0) tr("%d of %d sessions", week.sessions, week.planned) else trn(week.sessions, "%d session", "%d sessions"),
			week.minutes.takeIf { it > 0 }?.let(::hours),
			streak.takeIf { features.streak && it > 0 }?.let { trn(it, "%d week in a row", "%d weeks in a row") },
		)
		Text(parts.joinToString(" · "), Modifier.padding(bottom = 14.dp), color = Theme.colors.muted, style = Theme.text(13f))
		val tiles = listOfNotNull(
			week.change?.let { (if (it > 0) "+$it %" else if (it < 0) "−${-it} %" else "±0 %") to tr("volume") },
			"${week.records}" to if (week.records == 1) tr("record") else tr("records"),
			resting?.let { "$it" to tr("avg rest HR") },
		)
		Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for ((value, label) in tiles) Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 11.dp)) {
				Text(value, color = Theme.colors.green, style = Theme.text(17f, 700), maxLines = 1)
				Text(tr(label), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
			repeat(3 - tiles.size) { Box(Modifier.weight(1f)) }
		}
		Label(tr("Next week"))
		Panel(tight = true) {
			val rows = proposals(review.added, false) + proposals(recent, true)
			if (rows.isEmpty()) ChangeRow("check", Theme.colors.green, tr("No changes"), "")
			for (row in rows) {
				val off = row.change.id in skip
				ChangeRow(
					row.icon, if (off) Theme.colors.faint else row.color, row.what, row.why,
					if (!adjust || !row.first) null else if (row.applied) tr("Undo") else if (off) tr("Keep") else tr("Skip"),
				) {
					if (row.applied) train.apply(train.trainer().undo(row.change.id))
					else if (off) skip.remove(row.change.id) else skip.add(row.change.id)
				}
			}
		}
		Row(Modifier.padding(top = 2.dp, bottom = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Btn(if (adjust) tr("Done") else tr("Adjust"), { adjust = !adjust }, Modifier.weight(1f), primary = false, height = 48.dp)
			Btn(tr("Looks good"), {
				train.apply(train.trainer().accept(review, skip.toSet()))
				nav.pop()
			}, Modifier.weight(1f), height = 48.dp)
		}
		if (features.cards) {
			val boosters = remember(trainer) { trainer.boosters() }
			for (monday in boosters) Row(
				Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
					.background(Brush.linearGradient(listOf(Rarity.LEGENDARY.color().copy(alpha = 0.18f), Rarity.EPIC.color().copy(alpha = 0.12f))))
					.clickable {
						val (cards, puts) = train.trainer().openBooster(monday)
						if (cards.isEmpty()) return@clickable
						train.apply(puts)
						val ids = puts.flatMap { it.fields.keys }.filter { !it.startsWith("b:") }
						nav.push(CardsPage.Reveal(cards.map { it.id } + (ids - cards.map { it.id }.toSet())))
					}.padding(14.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				CardBack(Rarity.LEGENDARY, Modifier.width(46.dp))
				Column(Modifier.weight(1f)) {
					Text(tr("Sunday booster"), color = Theme.colors.fg, style = Theme.text(15f, 700))
					Text(tr("3 cards · week of %d %s", monday.dayOfMonth, monday.month.getDisplayName(java.time.format.TextStyle.SHORT, Lang.locale)), color = Theme.colors.muted, style = Theme.text(12f))
				}
				ActionPill(tr("Open")) {
					val (cards, puts) = train.trainer().openBooster(monday)
					if (cards.isNotEmpty()) {
						train.apply(puts)
						val ids = puts.flatMap { it.fields.keys }.filter { !it.startsWith("b:") }
						nav.push(CardsPage.Reveal(cards.map { it.id } + (ids - cards.map { it.id }.toSet())))
					}
				}
			}
		}
	}
}

private class Proposal(val change: Change, val what: String, val why: String, val icon: String, val color: Color, val applied: Boolean, val first: Boolean)

/** Changes as rows: a new block splits into its lines (fewer days, one more set, swaps). */
private fun proposals(changes: List<Change>, applied: Boolean): List<Proposal> = changes.filter { it.what.isNotEmpty() }.flatMap { c ->
	val lines = if (c.key == "block") c.why.split(". ").filter { it.isNotBlank() } else emptyList()
	if (lines.isEmpty()) listOf(Proposal(c, c.what, c.why, iconOf(c.key, c.what).first, iconOf(c.key, c.what).second, applied, true))
	else lines.mapIndexed { i, line ->
		val (what, why) = if (": " in line) line.substringBefore(": ") to line.substringAfter(": ") else line to (if (i == 0) c.what else "")
		val (icon, color) = iconOf(c.key, line)
		Proposal(c, what, why, icon, color, applied, i == 0)
	}
}

private fun iconOf(key: String, what: String): Pair<String, Color> = when {
	key.startsWith("progress:") -> "arrow_up_bold" to Color(0xFF84D487)
	"→" in what -> "swap_horizontal" to Color(0xFFFFC671)
	(what.startsWith("One more") || what.startsWith("Ein Satz mehr")) -> "plus" to Color(0xFF86B1FF)
	key == "block" -> "calendar_today" to Color(0xFF86B1FF)
	else -> "swap_horizontal" to Color(0xFFFFC671)
}
