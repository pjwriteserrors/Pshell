package dev.pshell.streams.ui

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import androidx.compose.foundation.layout.ColumnScope
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.streams.App
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Maybe
import dev.pshell.streams.data.Ordering
import dev.pshell.streams.data.Series
import dev.pshell.streams.data.pictureOf
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

// ── the followed series (Library › Series) ─────────────────────────────────
@Composable
fun ColumnScope.SeriesContent(app: App, nav: Nav) {
	val snapshot by app.repo.snapshot.collectAsState()
	run {
		val shows = snapshot.series.sortedWith(compareBy<Series> { it.status != "active" }.thenByDescending { it.lastWatched })
		if (shows.isEmpty()) EmptyState("playlist_play", tr("No series yet"))
		else Card(tight = true) {
			for (show in shows) {
				val next = Ordering.nextUp(show, snapshot.progress)
				val left = show.episodes.size - Ordering.watchedCount(show, snapshot.progress)
				VideoRow(show.name, (next ?: show.episodes.lastOrNull())?.picture.orEmpty(), show.id, app.images, muted = show.status != "active",
					onClick = { nav.push(Page.Show(show.id)) },
					sub = { Small(listOf(show.channelName, if (left > 0) tr("%d left", left) else tr("All watched")).filter { it.isNotEmpty() }.joinToString(" · ")) },
					end = { if (show.maybe > 0) SmallPill("${show.maybe}") })
			}
		}
	}
}

// ── 4. a series ─────────────────────────────────────────────────────────────
private enum class SeriesTab(val pc: Boolean) {
	Episodes(false), Story(true), Who(true), Said(true);

	val label: String get() = when (this) {
		Episodes -> tr("Episodes")
		Story -> tr("Story")
		Who -> tr("Who's who")
		Said -> tr("Said")
	}
}

@Composable
fun SeriesPage(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val pc by repo.pc.collectAsState()
	val show = snapshot.seriesById[id] ?: run {
		Body({ repo.refresh() }) { BackHeader("", nav::pop); EmptyState("playlist_remove", tr("This series is gone")) }
		return
	}
	var tab by rememberSaveable { mutableStateOf(SeriesTab.Episodes) }
	var menu by remember { mutableStateOf(false) }
	val next = Ordering.nextUp(show, snapshot.progress)
	val watched = Ordering.watchedCount(show, snapshot.progress)
	Body({ repo.refresh() }) {
		Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left", nav::pop)
			Spacer(Modifier.weight(1f))
			IconBtn("tune_variant") { nav.push(Page.Workshop(show.id)) }
			Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					DropdownMenuItem({ Text(if (show.notify == "silent") tr("Notify of new episodes") else tr("No notifications"), color = Theme.colors.fg) }, { menu = false; repo.notifySeries(show, show.notify == "silent") })
					next?.let { episode -> DropdownMenuItem({ Text(tr("Watched up to here"), color = Theme.colors.fg) }, { menu = false; repo.mark(episode.id, true, upTo = show.id) }) }
				}
			}
		}
		// .hero-s
		val hero = (next ?: show.episodes.lastOrNull())
		Thumb(hero?.picture.orEmpty(), show.id, app.images, Modifier.fillMaxWidth().height(170.dp).padding(bottom = 0.dp), radius = 26.dp) {
			Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))))
			Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
				Text(show.name, color = Color.White, style = Theme.text(22f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
				Text(listOf(show.channelName, trn(show.episodes.size, "%d episode", "%d episodes"), tr("%d watched", watched)).filter { it.isNotEmpty() }.joinToString(" · "), color = Color.White.copy(alpha = 0.85f), style = Theme.text(12.5f), maxLines = 1)
			}
		}
		Spacer(Modifier.height(12.dp))
		if (next != null) {
			val recap = snapshot.tonight.firstOrNull { it.id == next.id }?.recap ?: 0.0
			Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Btn(if (recap > 0) tr("%s · with recap", Format.episode(next)) else Format.episode(next), { nav.push(Page.Play(video = next.id)) }, Modifier.weight(1f), icon = "play", height = 48.dp)
				if (pc != null) Btn("", { onPc(app, next.id, snapshot.progress[next.id]?.pos ?: 0.0) }, primary = false, icon = "monitor", height = 48.dp, padding = 16.dp)
			}
		}
		Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (item in SeriesTab.entries) if (!item.pc || pc != null) Tab(item.label, tab == item) { tab = item }
		}
		when (if (tab.pc && pc == null) SeriesTab.Episodes else tab) {
			SeriesTab.Episodes -> Card(tight = true) {
				for (episode in show.episodes.asReversed()) {
					val progress = snapshot.progress[episode.id]
					val done = progress?.watched == true
					var menuOpen by remember { mutableStateOf(false) }
					Box {
						VideoRow(
							"${Format.episode(episode)} · ${episode.title}", episode.picture, episode.id, app.images, duration = Format.clock(episode.duration),
							progress = if (done) 0.0 else progress?.fraction ?: 0.0, muted = done,
							onClick = { nav.push(Page.Play(video = episode.id)) }, onLongClick = { menuOpen = true },
							sub = {
								Small(when {
									done -> tr("Watched")
									(progress?.pos ?: 0.0) > 30 -> Format.left(progress, episode.duration)
									episode.new -> tr("%s · new", Format.day(episode.published).replaceFirstChar { it.uppercase() })
									else -> Format.day(episode.published).replaceFirstChar { it.uppercase() }
								})
							},
							end = { if (done) Glyph("check", 18f, Theme.colors.green) },
						)
						DropdownMenu(menuOpen, { menuOpen = false }, containerColor = Theme.colors.surface2) {
							DropdownMenuItem({ Text(if (done) tr("Not watched") else tr("Watched"), color = Theme.colors.fg) }, { menuOpen = false; repo.mark(episode.id, !done) })
							DropdownMenuItem({ Text(tr("Watched up to here"), color = Theme.colors.fg) }, { menuOpen = false; repo.mark(episode.id, true, upTo = show.id) })
						}
					}
				}
			}
			SeriesTab.Story -> FromPc(app, "story", mapOf("series" to show.id)) { data ->
				val episodes = data["episodes"].list
				if (episodes.isEmpty()) EmptyState("book_open_outline", tr("Nothing yet"))
				for (episode in episodes.asReversed()) {
					Label(tr("Ep. %d · %s", episode["n"].num?.toInt() ?: 0, episode["title"].str))
					Card {
						val points = episode["points"].list + episode["notes"].list
						if (points.isEmpty()) Small("–")
						for (point in points) Text("· " + point["text"].str, Modifier.padding(vertical = 3.dp), color = Theme.colors.fg, style = Theme.text(13.5f))
					}
				}
			}
			SeriesTab.Who -> FromPc(app, "sheets", mapOf("series" to show.id)) { data ->
				val people = data["sheets"].list
				if (people.isEmpty()) EmptyState("account_group_outline", tr("Nobody yet"))
				Card(tight = true) {
					for (person in people) {
						Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp)) {
							Text(listOf(person["name"].str, person["player"].str).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.fg, style = Theme.text(14f, 600))
							val facts = person["facts"].list.filter { it["state"].str != "maybe" }.take(4)
							for (fact in facts) Small("${fact["field"].str}: ${fact["value"].str}")
						}
					}
				}
			}
			SeriesTab.Said -> SaidTab(app, nav, show)
		}
	}
}

/** Something only the PC knows: asked when shown, again on a pull. */
@Composable
private fun FromPc(app: App, action: String, args: Map<String, Any?>, content: @Composable (JsonElement?) -> Unit) {
	var data by remember(action, args) { mutableStateOf<JsonElement?>(null) }
	var failed by remember(action, args) { mutableStateOf("") }
	LaunchedEffect(action, args) {
		runCatching { app.repo.pcCall(action, args) }.onSuccess { data = it }.onFailure { failed = it.message ?: tr("The PC did not answer") }
	}
	when {
		data != null -> content(data)
		failed.isNotEmpty() -> Text(failed, Modifier.fillMaxWidth().padding(vertical = 24.dp), color = Theme.colors.faint, style = Theme.text(13f))
		else -> Text("…", Modifier.fillMaxWidth().padding(vertical = 24.dp), color = Theme.colors.faint, style = Theme.text(13f))
	}
}

@Composable
private fun SaidTab(app: App, nav: Nav, show: Series) {
	var query by rememberSaveable { mutableStateOf("") }
	val hits = remember { mutableStateListOf<JsonElement>() }
	val scope = rememberCoroutineScope()
	Field(query, { query = it }, tr("Something somebody said"), icon = "magnify", onDone = {
		scope.launch {
			hits.clear()
			runCatching { app.repo.pcCall("said", mapOf("query" to query)) }.onSuccess { found -> hits += found.list }.onFailure { app.repo.message.value = it.message }
		}
	})
	Spacer(Modifier.height(10.dp))
	if (hits.isNotEmpty()) Card(tight = true) {
		for (hit in hits) {
			val video = hit["video"].str
			val at = hit["at"].num ?: 0.0
			VideoRow(hit["text"].str, pictureOf(video, ""), video, app.images, onClick = { nav.push(Page.Play(video = video, at = at)) },
				sub = { Small("${hit["title"].str} · ${Format.clock(at)}") })
		}
	}
}

fun onPc(app: App, video: String, at: Double) {
	app.scope.launch {
		runCatching { app.repo.pcCall("play", mapOf("video" to video, "at" to at)) }
			.onSuccess { app.repo.message.value = tr("Playing on the PC") }
			.onFailure { app.repo.message.value = it.message }
	}
}

// ── 6. the workshop: "maybe" and the rules ──────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkshopPage(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val show = snapshot.seriesById[id]
	val decided = remember { mutableStateListOf<String>() }
	var adding by remember { mutableStateOf(false) }
	val waiting = snapshot.maybe.filter { it.series == id && it.video !in decided }
	Body({ repo.refresh() }) {
		BackHeader(show?.name.orEmpty(), nav::pop)
		if (waiting.isNotEmpty()) Row(Modifier.padding(bottom = 10.dp)) { SmallPill(tr("%d to decide", waiting.size)) }
		for (maybe in waiting.take(5)) MaybeCard(app, maybe, onAnswer = { belongs -> decided += maybe.video; repo.teach(maybe, belongs) })
		if (show != null) {
			Label(tr("Rules"))
			Card {
				FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
					for (word in show.rule.title) RuleChip(tr("Title: %s", word)) { repo.rule(show, mapOf("title" to show.rule.title - word)) }
					for (word in show.rule.desc) RuleChip(tr("Description: %s", word)) { repo.rule(show, mapOf("desc" to show.rule.desc - word)) }
					for (word in show.rule.not) RuleChip(tr("Not: %s", word), no = true) { repo.rule(show, mapOf("not" to show.rule.not - word)) }
					if (show.rule.noShorts) RuleChip(tr("Not: Shorts"), no = true) { repo.rule(show, mapOf("noShorts" to false)) }
					if (show.rule.minMinutes > 0) RuleChip(tr("≥ %d min", show.rule.minMinutes.toInt())) { repo.rule(show, mapOf("minMinutes" to 0)) }
					Row(
						Modifier.height(28.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { adding = true }.padding(horizontal = 11.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
					) {
						Glyph("plus", 15f)
						Text(tr("Rule"), color = Theme.colors.fg, style = Theme.text(12f))
					}
				}
			}
		}
	}
	if (adding && show != null) {
		var word by remember { mutableStateOf("") }
		var kind by remember { mutableStateOf("title") }
		ConfirmSheet(tr("Rule"), tr("Add"), onDismiss = { adding = false }, onConfirm = {
			adding = false
			val clean = word.trim()
			if (clean.isNotEmpty()) when (kind) {
				"title" -> repo.rule(show, mapOf("title" to show.rule.title + clean))
				"desc" -> repo.rule(show, mapOf("desc" to show.rule.desc + clean))
				"not" -> repo.rule(show, mapOf("not" to show.rule.not + clean))
				"min" -> clean.toIntOrNull()?.let { repo.rule(show, mapOf("minMinutes" to it)) }
			}
		}) {
			Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for ((key, label) in listOf("title" to tr("Title"), "desc" to tr("Description"), "not" to tr("Not"), "min" to tr("Minutes"))) Tab(label, kind == key) { kind = key }
			}
			Field(word, { word = it }, if (kind == "min") "10" else tr("Words"))
		}
	}
}

/** `.rules .chip` (`.no`: red); a tap takes it away. */
@Composable
private fun RuleChip(text: String, no: Boolean = false, onRemove: () -> Unit) {
	var asking by remember { mutableStateOf(false) }
	Text(
		text, Modifier.height(28.dp).clip(CircleShape).background(if (no) Theme.colors.red.copy(alpha = 0.12f) else Theme.colors.surface2).clickable { asking = true }
			.padding(horizontal = 11.dp, vertical = 6.dp),
		color = if (no) Theme.colors.red else Theme.colors.fg, style = Theme.text(12f), maxLines = 1,
	)
	if (asking) ConfirmSheet(text, tr("Remove"), onConfirm = { asking = false; onRemove() }, onDismiss = { asking = false })
}

/** `.maybe` */
@Composable
fun MaybeCard(app: App, maybe: Maybe, withSeries: Boolean = false, onAnswer: (Boolean) -> Unit) {
	val snapshot by app.repo.snapshot.collectAsState()
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(14.dp)) {
		Thumb(pictureOf(maybe.video, ""), maybe.video, app.images, Modifier.fillMaxWidth().height(150.dp), radius = 18.dp, duration = if (maybe.duration > 0) Format.clock(maybe.duration) else "")
		Spacer(Modifier.height(12.dp))
		Text(maybe.title, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
		val series = snapshot.seriesById[maybe.series]
		val channel = if (withSeries) series?.name.orEmpty() else series?.channelName.orEmpty()
		Text(listOf(channel, Format.day(maybe.published)).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(12f))
		val hit = maybe.hit
		if (hit != null) {
			val primary = Theme.colors.primary
			val fg = Theme.colors.fg
			Text(
				buildAnnotatedString {
					append(hit.before)
					append(" ")
					withStyle(SpanStyle(background = primary.copy(alpha = 0.3f), color = fg)) { append(hit.word) }
					append(" ")
					append(hit.after)
				},
				Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(horizontal = 10.dp, vertical = 8.dp),
				color = Theme.colors.muted, style = Theme.text(12.5f),
			)
		} else if (maybe.why.isNotEmpty()) {
			Small(maybe.why)
		}
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Btn(tr("Not in it"), { onAnswer(false) }, Modifier.weight(1f), primary = false, icon = "close", height = 52.dp, size = 15f)
			Btn(tr("Belongs"), { onAnswer(true) }, Modifier.weight(1f), icon = "check", height = 52.dp, size = 15f)
		}
	}
}
