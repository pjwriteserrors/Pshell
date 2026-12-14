package dev.pshell.streams.ui

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.streams.App
import dev.pshell.streams.data.Continue
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Slot
import dev.pshell.streams.data.Suggestion
import dev.pshell.streams.data.Tonight
import dev.pshell.streams.data.Week
import dev.pshell.streams.data.pictureOf
import dev.pshell.lib.ui.Theme
import java.time.Instant
import java.time.ZoneId

// ── 1. Tonight ──────────────────────────────────────────────────────────────
@Composable
fun TonightScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val images = app.images
	Body({ repo.refresh() }) {
		BigHead("Tonight") { IconBtn("magnify") { nav.push(Page.Search) } }
		if (snapshot.live.isNotEmpty()) {
			Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				LiveDot()
				Text("Live now", color = Theme.colors.muted, style = Theme.text(12f, 600))
			}
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				for (live in snapshot.live) {
					LiveFace(live.name, live.avatar.ifEmpty { snapshot.channelById[live.source]?.avatar.orEmpty() }, live.platform == "twitch" || snapshot.channelById[live.source]?.twitch == true,
						if (live.viewers > 0) Format.viewers(live.viewers) else "", images) { nav.push(Page.Play(source = live.source)) }
				}
			}
		}
		val begun = Continue.of(snapshot)
		// `.hero`: what to go on with, big, in its own picture
		begun.firstOrNull()?.let { first ->
			Column(
				Modifier.padding(top = 6.dp, bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Play(video = first.video)) },
			) {
				Thumb(first.picture, first.video, images, Modifier.fillMaxWidth().aspectRatio(16f / 9f), 0.dp, Format.clock(first.progress.dur), progress = first.progress.fraction)
				Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					Column(Modifier.weight(1f)) {
						dev.pshell.lib.ui.Kicker("Continue")
						Text(first.title, Modifier.padding(top = 2.dp), color = Theme.colors.fg, style = Theme.text(18f, 750, (-0.4).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
						Small(Format.left(first.progress, first.progress.dur))
					}
					Box(Modifier.size(56.dp).clip(dev.pshell.lib.ui.SquircleShape).background(Theme.colors.primary), contentAlignment = Alignment.Center) {
						Glyph("play", 28f, Theme.colors.onPrimary)
					}
				}
			}
		}
		if (begun.size > 1) {
			Label("Also begun")
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				for (item in begun.drop(1)) {
					Column(Modifier.width(190.dp).clickable { nav.push(Page.Play(video = item.video)) }) {
						Thumb(item.picture, item.video, images, Modifier.fillMaxWidth().height(106.dp), 14.dp, Format.clock(item.progress.dur), progress = item.progress.fraction)
						Text(item.title, Modifier.padding(top = 7.dp), color = Theme.colors.fg, style = Theme.text(13f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Small(Format.left(item.progress, item.progress.dur))
					}
				}
			}
		}
		val list = Tonight.of(snapshot, Format.today())
		if (list.isNotEmpty()) {
			Label("Tonight's list")
			Card(tight = true) {
				list.forEachIndexed { index, item ->
					var menu by remember { mutableStateOf(false) }
					val episode = snapshot.episodeById[item.id]?.second
					Box {
						VideoRow(
							"${item.seriesName} · ${episode?.let(Format::episode) ?: "Ep. ${item.n}"}", episode?.picture ?: pictureOf(item.id, ""), item.id, images,
							duration = Format.clock(episode?.duration?.takeIf { it > 0 } ?: item.seconds), number = "${index + 1}",
							progress = snapshot.progress[item.id]?.fraction ?: 0.0,
							onClick = { nav.push(Page.Play(video = item.id)) }, onLongClick = { menu = true },
							sub = { Small(listOfNotNull(snapshot.seriesById[item.series]?.channelName?.takeIf { it.isNotEmpty() }, if (item.recap > 0) "recap ${Format.clock(item.recap)}" else null).joinToString(" · ")) },
						)
						DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
							val ids = list.map { it.id }
							if (index > 0) DropdownMenuItem({ Text("Move up", color = Theme.colors.fg) }, { menu = false; repo.tonightOrder(Tonight.move(ids, index, index - 1)) })
							if (index < ids.lastIndex) DropdownMenuItem({ Text("Move down", color = Theme.colors.fg) }, { menu = false; repo.tonightOrder(Tonight.move(ids, index, index + 1)) })
							DropdownMenuItem({ Text("Watched", color = Theme.colors.fg) }, { menu = false; repo.mark(item.id, true) })
						}
					}
				}
			}
		}
		if (snapshot.series.isEmpty() && snapshot.live.isEmpty()) Quiet("Nothing from the PC yet")
	}
}

// ── 2. Plan ─────────────────────────────────────────────────────────────────
@Composable
fun PlanScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val zone = ZoneId.systemDefault()
	val now = Instant.now()
	val days = Week.of(snapshot.plan, now, zone)
	var selected by rememberSaveable { mutableStateOf(Week.initial(days)) }
	Body({ repo.refresh() }) {
		BigHead("This week")
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			days.forEachIndexed { index, day ->
				val on = index == selected
				Column(
					Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface).clickable { selected = index }.padding(vertical = 7.dp),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					Text(Format.weekday(day.date), color = if (on) Theme.colors.onPrimary else Theme.colors.muted, style = Theme.text(11f))
					Text("${day.date.dayOfMonth}", Modifier.padding(top = 2.dp), color = if (on) Theme.colors.onPrimary else if (day.past) Theme.colors.muted else Theme.colors.fg, style = Theme.text(15f, 700))
				}
			}
		}
		val day = days.getOrNull(selected)
		if (day == null || day.slots.isEmpty()) Quiet("Nothing this day")
		else Card(tight = true) {
			for (slot in day.slots) SlotRow(app, slot)
		}
		val fresh = Week.newEpisodes(snapshot.series, now, zone)
		if (fresh.isNotEmpty()) {
			Label("New episodes")
			Card(tight = true) {
				for ((series, episode) in fresh.take(12)) {
					VideoRow("${series.name} · ${Format.episode(episode)}", episode.picture, episode.id, app.images, duration = Format.clock(episode.duration),
						progress = snapshot.progress[episode.id]?.fraction ?: 0.0, muted = snapshot.progress[episode.id]?.watched == true,
						onClick = { nav.push(Page.Play(video = episode.id)) }, sub = { Small(Format.day(episode.published, withTime = true).replaceFirstChar { it.uppercase() }) })
				}
			}
		}
	}
}

/** `.slot`: a stream of the day; `.missed` amber, `.faint` for the usual hours. */
@Composable
private fun SlotRow(app: App, slot: Slot) {
	val snapshot by app.repo.snapshot.collectAsState()
	val channel = snapshot.channelById[slot.source]
	val faint = !slot.sure
	val barColor = if (slot.missed) Theme.colors.amber else Theme.colors.primary
	val muted = Theme.colors.muted
	Row(Modifier.fillMaxWidth().alpha(if (faint) 0.5f else 1f).padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Text(Format.time(slot.starts), Modifier.width(44.dp), color = Theme.colors.fg, style = Theme.text(13f, 600), textAlign = TextAlign.End)
		Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).then(
			if (faint) Modifier.drawBehind {
				drawLine(muted, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), size.width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
			} else Modifier.background(barColor),
		))
		Column(Modifier.weight(1f)) {
			Text(slot.name, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1)
			Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				when {
					slot.live -> {
						LiveTag()
						Small(slot.title.ifEmpty { slot.category }, Theme.colors.muted)
					}
					slot.past -> {
						Small(listOf(slot.category.ifEmpty { slot.title }, if (slot.ends > slot.starts) Format.span(slot.ends - slot.starts) else "").filter { it.isNotEmpty() }.joinToString(" · "))
						if (slot.missed) SmallPill("Missed", amber = true)
					}
					slot.sure -> Small(listOf("Announced", slot.title.ifEmpty { slot.category }).filter { it.isNotEmpty() }.joinToString(" · "))
					else -> Small("Usually around now")
				}
			}
		}
		if (channel != null && !slot.past && slot.sure && !slot.live) {
			val on = channel.notify != "silent"
			Box(Modifier.size(32.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { app.repo.notify(channel, if (on) "silent" else "live") }, contentAlignment = Alignment.Center) {
				Glyph(if (on) "bell_ring_outline" else "bell_outline", 16f, if (on) Theme.colors.primary else Theme.colors.muted)
			}
		}
	}
}

// ── 3. Explore ──────────────────────────────────────────────────────────────
@Composable
fun ExploreScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	var withoutPlaylists by rememberSaveable { mutableStateOf(repo.prefs.getBoolean("explore-without-playlists", false)) }
	val decided = remember { mutableStateListOf<String>() }
	Body({ repo.refresh() }) {
		BigHead("Explore") {
			Box(Modifier.size(38.dp).clip(CircleShape).background(if (withoutPlaylists) Theme.colors.primarySoft else Theme.colors.surface2).clickable {
				withoutPlaylists = !withoutPlaylists
				repo.prefs.edit().putBoolean("explore-without-playlists", withoutPlaylists).apply()
			}, contentAlignment = Alignment.Center) { Glyph("filter_variant", 19f, if (withoutPlaylists) Theme.colors.primary else Theme.colors.fg) }
		}
		val shown = snapshot.explore.filter { it.key !in decided && !(withoutPlaylists && it.playlist && it.why.size <= 1) }
		if (shown.isEmpty() && snapshot.together.isEmpty()) Quiet("No suggestions")
		for (item in shown) SuggestionCard(app, item, onFollow = { decided += item.key; repo.follow(item) }, onDismiss = { decided += item.key; repo.dismiss(item) })
		if (snapshot.together.isNotEmpty()) {
			Label("Your channels together")
			Card(tight = true) {
				for (video in snapshot.together.take(8)) {
					VideoRow(video.title, video.picture, video.id, app.images, duration = Format.clock(video.duration), progress = snapshot.progress[video.id]?.fraction ?: 0.0,
						onClick = { nav.push(Page.Play(video = video.id)) }, sub = { Small(listOf(video.with, Format.day(video.published)).filter { it.isNotEmpty() }.joinToString(" · ")) })
				}
			}
		}
	}
}

/** `.sug` */
@Composable
private fun SuggestionCard(app: App, item: Suggestion, onFollow: () -> Unit, onDismiss: () -> Unit) {
	val now = System.currentTimeMillis() / 1000.0
	Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(12.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(104.dp, 64.dp)) {
				// back to front, like `.stack`
				val pictures = item.videos.take(3).reversed()
				val start = 3 - pictures.size
				pictures.forEachIndexed { index, id ->
					val place = start + index
					Thumb(pictureOf(id, ""), id, app.images, Modifier.offset((12 - place * 6).dp, (place * 6).dp).size(92.dp, 52.dp).alpha(0.6f + 0.2f * place), radius = 10.dp)
				}
			}
			Column(Modifier.weight(1f)) {
				Text(item.name, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
				val fresh = if (item.newest > now - 3 * 86400) " · new ${Format.day(item.newest)}" else ""
				Text("${item.sourceName} · ${item.count} videos$fresh", Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
		if (item.why.isNotEmpty()) {
			Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (why in item.why) Text(why, Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 3.dp), color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
			}
		}
		Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn("Not now", onDismiss, Modifier.weight(1f), primary = false, height = 36.dp, size = 13f)
			Btn("Follow", onFollow, Modifier.weight(1f), icon = "plus", height = 36.dp, size = 13f)
		}
	}
}

// ── 7. Channels ─────────────────────────────────────────────────────────────
@Composable
fun ChannelsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	var only by rememberSaveable { mutableStateOf("") }
	var adding by remember { mutableStateOf(false) }
	Body({ repo.refresh() }) {
		BigHead("Channels") { IconBtn("plus") { adding = true } }
		Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Tab("All", only == "") { only = "" }
			for (channel in snapshot.channels.filter { it.group.isEmpty() || snapshot.channels.first { other -> other.group == it.group }.id == it.id }) {
				var menu by remember { mutableStateOf(false) }
				Box {
					Row(
						Modifier.height(28.dp).clip(CircleShape).background(if (only == channel.id) Theme.colors.primarySoft else Theme.colors.surface2)
							.combinedClickable(onClick = { only = if (only == channel.id) "" else channel.id }, onLongClick = { menu = true }).padding(start = 2.dp, end = 11.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
					) {
						Avatar(channel.avatar, channel.name, app.images, 24.dp)
						Text(channel.name, color = if (only == channel.id) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (only == channel.id) 600 else 400), maxLines = 1)
						if (channel.favorite) Glyph("star", 13f, Theme.colors.amber)
					}
					DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
						DropdownMenuItem({ Text(if (channel.favorite) "Not a favourite" else "Favourite", color = Theme.colors.fg) }, { menu = false; repo.favorite(channel, !channel.favorite) })
						for ((how, label) in listOf("all" to "Every video", "live" to "Live only", "silent" to "Silent")) {
							DropdownMenuItem({ Text(label, color = if (channel.notify == how) Theme.colors.primary else Theme.colors.fg) }, { menu = false; repo.notify(channel, how) })
						}
					}
				}
			}
		}
		val group = snapshot.channelById[only]?.group.orEmpty()
		val members = if (only.isEmpty()) null else snapshot.channels.filter { it.id == only || (group.isNotEmpty() && it.group == group) }.map { it.id }.toSet()
		Card(tight = true) {
			for (live in snapshot.live.filter { members == null || it.source in members }) {
				VideoRow(live.title.ifEmpty { live.name }, live.picture, live.source, app.images, duration = "LIVE", durationRed = true, onClick = { nav.push(Page.Play(source = live.source)) },
					sub = { LiveDot(); Small(listOf(live.name, if (live.viewers > 0) Format.viewers(live.viewers) else "").filter { it.isNotEmpty() }.joinToString(" · ")) })
			}
			val feed = snapshot.feed.filter { members == null || it.source in members }
			for (video in feed) {
				val progress = snapshot.progress[video.id]
				VideoRow(video.title, video.picture, video.id, app.images, duration = Format.clock(video.duration), progress = progress?.fraction ?: 0.0, muted = progress?.watched == true,
					onClick = { nav.push(Page.Play(video = video.id)) },
					sub = { Small(listOfNotNull(snapshot.channelById[video.source]?.name, Format.day(video.published), if (video.wasLive) "was live" else null).joinToString(" · ")) })
			}
			if (feed.isEmpty() && snapshot.live.none { members == null || it.source in members }) Quiet("Nothing new")
		}
	}
	if (adding) {
		var input by remember { mutableStateOf("") }
		Ask("Add a channel", "Add", { adding = false; if (input.isNotBlank()) { repo.addChannel(input.trim()); repo.message.value = "The PC adds it" } }, { adding = false }, enabled = input.isNotBlank()) {
			Field(input, { input = it }, "YouTube or Twitch address", onDone = { adding = false; if (input.isNotBlank()) repo.addChannel(input.trim()) })
		}
	}
}

// ── search ──────────────────────────────────────────────────────────────────
@Composable
fun SearchPage(app: App, nav: Nav) {
	val snapshot by app.repo.snapshot.collectAsState()
	var query by rememberSaveable { mutableStateOf("") }
	Body({ app.repo.refresh() }) {
		PageHead("Search", nav::pop)
		Field(query, { query = it }, "Series, episodes, videos", icon = "magnify")
		val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
		if (words.isEmpty()) return@Body
		fun hit(text: String) = words.all { text.lowercase().contains(it) }
		Spacer(Modifier.height(12.dp))
		val series = snapshot.series.filter { hit(it.name) }
		for (show in series) {
			VideoRow(show.name, show.episodes.lastOrNull()?.picture.orEmpty(), show.id, app.images, onClick = { nav.push(Page.Show(show.id)) }, sub = { Small(show.channelName) })
		}
		val episodes = snapshot.series.flatMap { s -> s.episodes.filter { hit(it.title) }.map { s to it } }.take(40)
		for ((show, episode) in episodes) {
			VideoRow(episode.title, episode.picture, episode.id, app.images, duration = Format.clock(episode.duration), progress = snapshot.progress[episode.id]?.fraction ?: 0.0,
				onClick = { nav.push(Page.Play(video = episode.id)) }, sub = { Small("${show.name} · ${Format.episode(episode)}") })
		}
		val ids = episodes.map { it.second.id }.toSet()
		for (video in snapshot.feed.filter { hit(it.title) && it.id !in ids }.take(30)) {
			VideoRow(video.title, video.picture, video.id, app.images, duration = Format.clock(video.duration), onClick = { nav.push(Page.Play(video = video.id)) },
				sub = { Small(listOfNotNull(snapshot.channelById[video.source]?.name, Format.day(video.published)).joinToString(" · ")) })
		}
	}
}
