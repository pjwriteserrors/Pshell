package dev.pshell.streams.ui

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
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
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.Tone
import androidx.compose.foundation.layout.ColumnScope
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
		PageHeader(tr("Tonight"), actions = listOf(HeaderAction("cog_outline") { nav.push(Page.Settings) }))
		Segmented(listOf(tr("Tonight"), tr("Week")), if (nav.week) 1 else 0, { nav.week = it == 1 }, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp))
		if (nav.week) {
			WeekContent(app, nav)
			return@Body
		}
		val inbox = snapshot.maybe.size
		if (inbox > 0) {
			SettingsGroup(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
				SettingRow("inbox", tr("Inbox"), nav = true, onClick = { nav.push(Page.Inbox) }) { KitPill("$inbox", Tone.Accent) }
			}
		}
		if (snapshot.live.isNotEmpty()) {
			Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				LiveDot()
				Text(tr("Live now"), color = Theme.colors.muted, style = Theme.text(12f, 600))
			}
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				for (live in snapshot.live) {
					LiveFace(live.name, live.avatar.ifEmpty { snapshot.channelById[live.source]?.avatar.orEmpty() }, live.platform == "twitch" || snapshot.channelById[live.source]?.twitch == true,
						if (live.viewers > 0) Format.viewers(live.viewers) else "", images) { nav.push(Page.Play(source = live.source)) }
				}
			}
		}
		val list = Tonight.of(snapshot, Format.today())
		// no item twice: what is on tonight's list shows its progress there
		val onList = list.map { it.id }.toSet()
		val begun = Continue.of(snapshot).filter { it.video !in onList }
		// `.hero`: what to go on with, big, in its own picture
		begun.firstOrNull()?.let { first ->
			Column(
				Modifier.padding(top = 6.dp, bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Play(video = first.video)) },
			) {
				Thumb(first.picture, first.video, images, Modifier.fillMaxWidth().aspectRatio(16f / 9f), 0.dp, Format.clock(first.progress.dur), progress = first.progress.fraction)
				Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					Column(Modifier.weight(1f)) {
						dev.pshell.lib.ui.Kicker(tr("Continue"))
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
			Label(tr("Also begun"))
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
		if (list.isNotEmpty()) {
			Label(tr("Tonight's list"))
			Card(tight = true) {
				list.forEachIndexed { index, item ->
					var menu by remember { mutableStateOf(false) }
					val episode = snapshot.episodeById[item.id]?.second
					Box {
						VideoRow(
							"${item.seriesName} · ${episode?.let(Format::episode) ?: tr("Ep. %d", item.n)}", episode?.picture ?: pictureOf(item.id, ""), item.id, images,
							duration = Format.clock(episode?.duration?.takeIf { it > 0 } ?: item.seconds), number = "${index + 1}",
							progress = snapshot.progress[item.id]?.fraction ?: 0.0,
							onClick = { nav.push(Page.Play(video = item.id)) }, onLongClick = { menu = true },
							sub = { Small(listOfNotNull(snapshot.seriesById[item.series]?.channelName?.takeIf { it.isNotEmpty() }, if (item.recap > 0) tr("recap %s", Format.clock(item.recap)) else null).joinToString(" · ")) },
						)
						DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
							val ids = list.map { it.id }
							if (index > 0) DropdownMenuItem({ Text(tr("Move up"), color = Theme.colors.fg) }, { menu = false; repo.tonightOrder(Tonight.move(ids, index, index - 1)) })
							if (index < ids.lastIndex) DropdownMenuItem({ Text(tr("Move down"), color = Theme.colors.fg) }, { menu = false; repo.tonightOrder(Tonight.move(ids, index, index + 1)) })
							DropdownMenuItem({ Text(tr("Watched"), color = Theme.colors.fg) }, { menu = false; repo.mark(item.id, true) })
						}
					}
				}
			}
		}
		if (snapshot.series.isEmpty() && snapshot.live.isEmpty()) EmptyState("television_play", tr("Nothing yet"))
	}
}

// ── 2. Tonight › Week ───────────────────────────────────────────────────────
@Composable
private fun ColumnScope.WeekContent(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val zone = ZoneId.systemDefault()
	val now = Instant.now()
	val days = Week.of(snapshot.plan, now, zone)
	var selected by rememberSaveable { mutableStateOf(Week.initial(days)) }
	run {
		Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
		if (day == null || day.slots.isEmpty()) EmptyState("calendar_blank_outline", tr("Nothing planned"))
		else Card(tight = true) {
			for (slot in day.slots) SlotRow(app, slot)
		}
		val fresh = Week.newEpisodes(snapshot.series, now, zone)
		if (fresh.isNotEmpty()) {
			Label(tr("New episodes"))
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
						if (slot.missed) SmallPill(tr("Missed"), amber = true)
					}
					slot.sure -> Small(listOf(tr("Announced"), slot.title.ifEmpty { slot.category }).filter { it.isNotEmpty() }.joinToString(" · "))
					else -> Small(tr("Usually around now"))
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
	// All · Channels (your channels together) · Series (suggestions) · No playlists
	var filter by rememberSaveable { mutableStateOf(if (repo.prefs.getBoolean("explore-without-playlists", false)) "noPlaylists" else "all") }
	val decided = remember { mutableStateListOf<String>() }
	Body({ repo.refresh() }) {
		PageHeader(tr("Explore"), actions = listOf(HeaderAction("magnify") { nav.push(Page.Search) }))
		ChipRow(Modifier.padding(bottom = 8.dp)) {
			for ((key, label) in listOf("all" to tr("All"), "channels" to tr("Channels"), "series" to tr("Series"), "noPlaylists" to tr("No playlists"))) {
				KitChip(label, on = filter == key) {
					filter = key
					repo.prefs.edit().putBoolean("explore-without-playlists", key == "noPlaylists").apply()
				}
			}
		}
		val shown = if (filter == "channels") emptyList() else snapshot.explore.filter { it.key !in decided && !(filter == "noPlaylists" && it.playlist && it.why.size <= 1) }
		val together = if (filter == "series") emptyList() else snapshot.together
		if (shown.isEmpty() && together.isEmpty()) EmptyState("compass_outline", tr("No suggestions"))
		for (item in shown) SuggestionCard(app, item, onFollow = { decided += item.key; repo.follow(item) }, onDismiss = { decided += item.key; repo.dismiss(item) })
		if (together.isNotEmpty()) {
			Label(tr("Your channels together"))
			Card(tight = true) {
				for (video in together.take(8)) {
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
				val fresh = if (item.newest > now - 3 * 86400) tr("new %s", Format.day(item.newest)) else null
				Text(listOfNotNull(item.sourceName, trn(item.count, "%d video", "%d videos"), fresh).joinToString(" · "), Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
		if (item.why.isNotEmpty()) {
			Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (why in item.why) Text(why, Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 3.dp), color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
			}
		}
		Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Not now"), onDismiss, Modifier.weight(1f), primary = false, height = 36.dp, size = 13f)
			Btn(tr("Follow"), onFollow, Modifier.weight(1f), icon = "plus", height = 36.dp, size = 13f)
		}
	}
}

// ── 3. Library: Series | Channels ──────────────────────────────────────────
@Composable
fun LibraryScreen(app: App, nav: Nav) {
	val repo = app.repo
	var adding by remember { mutableStateOf(false) }
	Body({ repo.refresh() }) {
		val actions = listOf(HeaderAction("magnify") { nav.push(Page.Search) }) + if (nav.channels) listOf(HeaderAction("plus") { adding = true }) else emptyList()
		PageHeader(tr("Library"), actions = actions)
		ChipRow(Modifier.padding(bottom = 8.dp)) {
			KitChip(tr("Series"), on = !nav.channels) { nav.channels = false }
			KitChip(tr("Channels"), on = nav.channels) { nav.channels = true }
		}
		if (nav.channels) ChannelsContent(app, nav) else SeriesContent(app, nav)
	}
	if (adding) {
		var input by remember { mutableStateOf("") }
		fun add() {
			adding = false
			if (input.isNotBlank()) {
				repo.addChannel(input.trim())
				repo.message.value = tr("The PC adds it")
			}
		}
		ConfirmSheet(tr("Add a channel"), tr("Add"), onConfirm = ::add, onDismiss = { adding = false }) {
			Field(input, { input = it }, tr("YouTube or Twitch address"), onDone = ::add)
		}
	}
}

@Composable
private fun ColumnScope.ChannelsContent(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	var only by rememberSaveable { mutableStateOf("") }
	run {
		Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Tab(tr("All"), only == "") { only = "" }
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
						DropdownMenuItem({ Text(if (channel.favorite) tr("Not a favourite") else tr("Favourite"), color = Theme.colors.fg) }, { menu = false; repo.favorite(channel, !channel.favorite) })
						for ((how, label) in listOf("all" to tr("Every video"), "live" to tr("Live only"), "silent" to tr("Silent"))) {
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
					sub = { Small(listOfNotNull(snapshot.channelById[video.source]?.name, Format.day(video.published), if (video.wasLive) tr("was live") else null).joinToString(" · ")) })
			}
			if (feed.isEmpty() && snapshot.live.none { members == null || it.source in members }) EmptyState("rss", tr("Nothing new"))
		}
	}
}

// ── search ──────────────────────────────────────────────────────────────────
@Composable
fun SearchPage(app: App, nav: Nav) {
	val snapshot by app.repo.snapshot.collectAsState()
	var query by rememberSaveable { mutableStateOf("") }
	Body({ app.repo.refresh() }) {
		BackHeader(tr("Search"), nav::pop)
		Field(query, { query = it }, tr("Series, episodes, videos"), icon = "magnify")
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

// ── the inbox: episodes waiting for "does it belong?" ──────────────────────
@Composable
fun InboxPage(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val decided = remember { mutableStateListOf<String>() }
	val waiting = snapshot.maybe.filter { it.video !in decided }
	Body({ repo.refresh() }, bottom = 24) {
		BackHeader(tr("Inbox"), nav::pop)
		if (waiting.isEmpty()) EmptyState("inbox", tr("All done"))
		for (maybe in waiting.take(8)) MaybeCard(app, maybe, withSeries = true, onAnswer = { belongs -> decided += maybe.video; repo.teach(maybe, belongs) })
	}
}

// ── settings ────────────────────────────────────────────────────────────────
@Composable
fun StreamsSettings(app: App, nav: Nav) {
	val snapshot by app.repo.snapshot.collectAsState()
	val settings = snapshot.settings
	SettingsPage(nav::pop) {
		SettingsGroup {
			SettingToggle("debug_step_over", tr("Skip sponsors"), settings.sponsorBlock, { app.repo.setting("sponsorBlock", it) })
			SettingToggle("skip_next", tr("Next episode automatically"), settings.autoNext, { app.repo.setting("autoNext", it) })
			SettingToggle("volume_off", tr("Trim silence"), settings.trimSilence, { app.repo.setting("trimSilence", it) })
		}
	}
}
