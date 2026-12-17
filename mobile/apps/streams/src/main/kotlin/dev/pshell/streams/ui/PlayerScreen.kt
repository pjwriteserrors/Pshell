package dev.pshell.streams.ui

import dev.pshell.lib.ui.tr
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.streams.App
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Playable
import dev.pshell.streams.data.Playback
import dev.pshell.streams.data.Segment
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private data class Moment(val at: Double, val end: Double)

private data class Answer(val question: String, val text: String, val quote: String)

/**
 * The player of mockup screen 5: the picture (Who and Skip intro over it),
 * title, seek bar with intro and outro and the highlights, ±10 s, play, and
 * Who · Ask · Highlights · Clip · On PC while a PC is linked. Plays the
 * phone's own way: addresses from the PC or core (Repo.resolve), progress to
 * every device, SponsorBlock and the PC's marks, the recap first.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(app: App, shell: Shell, nav: Nav, page: Page.Play) {
	val repo = app.repo
	val context = LocalContext.current
	val snapshot by repo.snapshot.collectAsState()
	val pc by repo.pc.collectAsState()
	val scope = rememberCoroutineScope()
	val live = page.source.isNotEmpty()
	val found = snapshot.episodeById[page.video]
	val series = found?.first
	val episode = found?.second
	val feedVideo = snapshot.feed.firstOrNull { it.id == page.video } ?: snapshot.together.firstOrNull { it.id == page.video }
	val channel = if (live) snapshot.channelById[page.source] else series?.sources?.firstNotNullOfOrNull { snapshot.channelById[it] } ?: feedVideo?.source?.let { snapshot.channelById[it] }
	val liveItem = snapshot.live.firstOrNull { it.source == page.source }
	val title = when {
		live -> liveItem?.title?.ifEmpty { null } ?: channel?.name.orEmpty()
		series != null && episode != null -> "${series.name} · ${Format.episode(episode)}"
		else -> feedVideo?.title.orEmpty()
	}
	val known = remember(page) { repo.snapshot.value.progress[page.video] }
	val start = remember(page) { if (live) 0.0 else Playback.start(known, page.at) }

	var playable by remember(page) { mutableStateOf<Playable?>(null) }
	var failed by remember(page) { mutableStateOf("") }
	var recap by remember(page) { mutableStateOf<File?>(null) }
	var segments by remember(page) { mutableStateOf<List<Segment>>(emptyList()) }
	LaunchedEffect(page) {
		if (!live && start < 30) recap = runCatching { repo.recap(page.video, context.cacheDir)?.first }.getOrNull()
		try {
			playable = repo.resolve(video = page.video.takeIf { !live }, channel = channel.takeIf { live }, liveUrl = liveItem?.url.orEmpty())
		} catch (error: Exception) {
			failed = error.message ?: tr("This does not play")
		}
		if (!live) segments = repo.sponsor(page.video)
	}

	val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val ready = playable
	if (ready == null) {
		Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
			Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(218.dp).background(Brush.linearGradient(listOf(Color(0xFF2B3D2A), Color(0xFF0C120B), Color(0xFF3A2A18)))), contentAlignment = Alignment.Center) {
				Text(failed.ifEmpty { "…" }, Modifier.padding(24.dp), color = Color(0xFFAAAAAA), style = Theme.text(13f))
			}
			Info(title, channel?.name.orEmpty(), live, synced = false)
		}
		return
	}

	val player = remember(ready, recap) {
		val http = OkHttpDataSource.Factory(repo.http)
		val main: MediaSource = when {
			ready.hls.isNotEmpty() -> HlsMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(ready.hls))
			ready.audio.isNotEmpty() -> MergingMediaSource(
				ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(ready.video)),
				ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(ready.audio)),
			)
			else -> ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(ready.video))
		}
		ExoPlayer.Builder(context).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().apply {
			val file = recap
			if (file != null) {
				val local = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context)).createMediaSource(MediaItem.fromUri(android.net.Uri.fromFile(file)))
				setMediaSources(listOf(local, main), 0, 0)
			} else {
				setMediaSource(main, (start * 1000).toLong())
			}
			prepare()
			playWhenReady = true
		}
	}
	var position by remember { mutableLongStateOf((start * 1000).toLong()) }
	var duration by remember { mutableLongStateOf((episode?.duration ?: 0.0).toLong() * 1000) }
	var playing by remember { mutableStateOf(true) }
	var inRecap by remember(player) { mutableStateOf(recap != null) }
	var upNext by remember(page) { mutableStateOf<String?>(null) }
	var countdown by remember(page) { mutableIntStateOf(10) }
	val skipped = remember(page) { HashSet<Segment>() }
	var who by remember(page) { mutableStateOf<Pair<String, String>?>(null) }
	var asking by remember { mutableStateOf(false) }
	var answer by remember(page) { mutableStateOf<Answer?>(null) }
	var moments by remember(page) { mutableStateOf<List<Moment>>(emptyList()) }
	var tool by remember(page) { mutableStateOf("") }
	// the pause menu: shown while paused, until hidden with its chevron
	var wants by remember(player) { mutableStateOf(true) }
	var hidden by remember(page) { mutableStateOf(false) }
	var ended by remember(page) { mutableStateOf(false) }
	var speed by remember { mutableFloatStateOf(1f) }
	var sleep by remember { mutableIntStateOf(0) }
	var sleepAt by remember { mutableLongStateOf(0L) }

	fun report(send: Boolean) {
		if (live || inRecap || player.duration <= 0) return
		repo.progress(page.video, player.currentPosition / 1000.0, player.duration / 1000.0, send)
	}

	DisposableEffect(player) {
		val listener = object : Player.Listener {
			override fun onIsPlayingChanged(isPlaying: Boolean) {
				playing = isPlaying
				if (!isPlaying) report(true)
			}

			override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
				wants = playWhenReady
				if (playWhenReady) hidden = false
			}

			override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
				inRecap = player.currentMediaItemIndex == 0 && recap != null && player.mediaItemCount > 1
			}

			override fun onPlaybackStateChanged(state: Int) {
				if (state == Player.STATE_ENDED && !live) {
					report(true)
					ended = true
					// the sleep timer said: until the end of this one
					if (sleep == Playback.END) sleep = 0
					else upNext = Playback.next(repo.snapshot.value, page.video, Format.today())
				}
			}

			override fun onPlayerError(error: PlaybackException) {
				failed = error.message ?: tr("This does not play")
				repo.message.value = failed
			}
		}
		player.addListener(listener)
		onDispose {
			report(true)
			player.removeListener(listener)
			player.release()
		}
	}
	val marks = snapshot.marks[page.video]
	val intro = Playback.intro(marks, segments)
	val outro = Playback.outro(marks, segments)
	LaunchedEffect(player) {
		var told = 0L
		var sent = 0L
		while (true) {
			position = player.currentPosition
			duration = player.duration.takeIf { it > 0 } ?: duration
			val now = System.currentTimeMillis()
			if (!inRecap && !live) {
				val seconds = position / 1000.0
				Playback.skip(seconds, segments, skipped)?.let { player.seekTo((it * 1000).toLong()) }
				val rate = (if (repo.snapshot.value.settings.trimSilence && Playback.silent(seconds, marks)) 2f else 1f) * speed
				if (player.playbackParameters.speed != rate) player.setPlaybackSpeed(rate)
				if (player.isPlaying && now - told > 10_000) {
					told = now
					val send = now - sent > 30_000
					if (send) sent = now
					report(send)
				}
			}
			if (sleep > 0 && sleepAt in 1..now) {
				player.pause()
				sleep = 0
				sleepAt = 0
			}
			delay(250)
		}
	}
	LaunchedEffect(upNext) {
		val next = upNext ?: return@LaunchedEffect
		countdown = 10
		while (countdown > 0) {
			delay(1000)
			countdown -= 1
		}
		nav.push(Page.Play(video = next))
	}
	LaunchedEffect(who) {
		if (who != null) {
			delay(12_000)
			who = null
		}
	}

	val seconds = position / 1000.0
	val inIntro = !inRecap && intro != null && seconds >= intro.start && seconds < intro.endInclusive - 1
	val inOutro = !inRecap && outro != null && seconds >= outro.start && seconds < outro.endInclusive - 1
	val skipTo = if (inIntro) intro.endInclusive else if (inOutro) outro.endInclusive else null

	fun playOnPc() {
		player.pause()
		report(true)
		scope.launch {
			runCatching {
				if (live) repo.pcCall("play", mapOf("source" to page.source)) else repo.pcCall("play", mapOf("video" to page.video, "at" to position / 1000.0))
			}.onSuccess { nav.pop() }.onFailure { repo.message.value = it.message }
		}
	}

	fun switchTo(video: String) {
		report(true)
		nav.pop()
		nav.push(Page.Play(video = video))
	}

	val previous = series?.let { Playback.neighbour(it, page.video, -1) }
	val next = series?.let { Playback.neighbour(it, page.video, 1) }
	val menu = !live && !wants && !hidden && !ended && upNext == null && !shell.inPip && failed.isEmpty()
	val paused = Paused(
		title = series?.name ?: title,
		subtitle = episode?.let { listOf(Format.episode(it), it.title).filter { s -> s.isNotEmpty() && s != series?.name }.joinToString(" · ") }.orEmpty(),
		channel = channel?.name.orEmpty(),
		position = position, duration = duration,
		stretches = stretches(intro, outro, segments), highlights = moments.map { it.at },
		speed = speed, sleep = sleep,
		onPlay = { player.play() },
		onSeek = { player.seekTo(it) },
		onStop = {
			report(true)
			player.stop()
			nav.pop()
		},
		onBack = { hidden = true },
		onSpeed = { speed = Playback.nextSpeed(speed) },
		onSleep = {
			sleep = Playback.nextSleep(sleep)
			sleepAt = if (sleep > 0) System.currentTimeMillis() + sleep * 60_000L else 0L
			if (sleep != 0) repo.message.value = if (sleep == Playback.END) tr("Stops at the end of this episode") else tr("Stops in %d min", sleep)
		},
		onPrevious = previous?.let { { switchTo(it.id) } },
		onNext = next?.let { { switchTo(it.id) } },
		onPc = if (pc != null) ({ playOnPc() }) else null,
	)

	if (shell.inPip || landscape) {
		Box(Modifier.fillMaxSize().background(Color.Black)) {
			Picture(player, Modifier.fillMaxSize())
			if (!shell.inPip && skipTo != null) SkipButton(if (inIntro) tr("Skip intro") else tr("Skip outro"), Modifier.align(Alignment.BottomEnd).padding(24.dp)) { player.seekTo((skipTo * 1000).toLong()) }
			if (!shell.inPip) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { if (player.isPlaying) player.pause() else player.play() })
			if (menu) PauseMenu(player, paused, wide = true)
		}
		return
	}

	Box(Modifier.fillMaxSize()) {
	Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
		// .vid
		Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(218.dp).background(Brush.linearGradient(listOf(Color(0xFF2B3D2A), Color(0xFF0C120B), Color(0xFF3A2A18))))) {
			Picture(player, Modifier.fillMaxSize())
			who?.let { (name, line) ->
				Column(Modifier.align(Alignment.TopStart).padding(12.dp).widthIn(max = 220.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 8.dp)) {
					Text(name, color = Color.White, style = Theme.text(12.5f, 700))
					if (line.isNotEmpty()) Text(line, color = Color.White, style = Theme.text(11.5f), maxLines = 3, overflow = TextOverflow.Ellipsis)
				}
			}
			if (skipTo != null) SkipButton(if (inIntro) tr("Skip intro") else tr("Skip outro"), Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 14.dp)) { player.seekTo((skipTo * 1000).toLong()) }
			if (inRecap) SkipButton(tr("Skip recap"), Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 14.dp)) { player.seekToNextMediaItem() }
			upNext?.let { next ->
				val nextTitle = repo.snapshot.value.episodeById[next]?.let { (s, e) -> "${s.name} · ${Format.episode(e)}" } ?: ""
				Column(Modifier.align(Alignment.Center).clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.75f)).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
					Text(nextTitle, color = Color.White, style = Theme.text(13.5f, 600), maxLines = 1)
					Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Btn(tr("Stop"), { upNext = null }, primary = false, height = 36.dp, size = 13f)
						Btn(tr("Play · %d", countdown), { upNext = null; nav.push(Page.Play(video = next)) }, icon = "play", height = 36.dp, size = 13f)
					}
				}
			}
		}
		Info(title, channel?.name.orEmpty(), live, synced = !live)
		if (!live) {
			Seek(position, duration, listOfNotNull(intro, outro), moments) { player.seekTo(it) }
			Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
				Text(Format.clock(position / 1000.0), color = Color(0xFF888888), style = Theme.text(11f))
				Text("−" + Format.clock((duration - position) / 1000.0), color = Color(0xFF888888), style = Theme.text(11f))
			}
		}
		// .ctrl
		Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			if (!live) Box(Modifier.clip(CircleShape).clickable { player.seekBack() }.padding(6.dp)) { Glyph("rewind_10", 28f, Color.White) }
			Box(Modifier.size(62.dp).clip(CircleShape).background(Color.White).clickable { if (player.isPlaying) player.pause() else player.play() }, contentAlignment = Alignment.Center) {
				Glyph(if (playing) "pause" else "play", 32f, Color.Black)
			}
			if (!live) Box(Modifier.clip(CircleShape).clickable { player.seekForward() }.padding(6.dp)) { Glyph("fast_forward_10", 28f, Color.White) }
		}
		// .ptools: what needs the PC
		if (pc != null) {
			Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				if (!live && series != null) {
					ToolTile("account_question_outline", tr("Who"), tool == "who") {
						tool = "who"
						scope.launch {
							runCatching { repo.pcCall("who", mapOf("series" to series.id, "video" to page.video, "at" to position / 1000.0)) }
								.onSuccess { data ->
									val person = data["people"].list.firstOrNull()
									who = if (person == null) (tr("Nobody named just now") to "") else {
										val ago = ((position / 1000.0 - (person["at"].num ?: 0.0)) / 60).toInt()
										val fact = person["facts"].list.firstOrNull()?.let { it["value"].str }.orEmpty()
										person["name"].str to listOf(fact, if (ago >= 1) tr("last named %d min ago", ago) else tr("named just now")).filter { it.isNotEmpty() }.joinToString(" · ")
									}
								}
								.onFailure { repo.message.value = it.message }
							tool = ""
						}
					}
					ToolTile("help_circle_outline", tr("Ask"), tool == "ask" || answer != null) { asking = true }
				}
				if (!live) {
					ToolTile("flash_outline", tr("Highlights"), moments.isNotEmpty()) {
						if (moments.isNotEmpty()) {
							moments = emptyList()
							return@ToolTile
						}
						tool = "highlights"
						scope.launch {
							runCatching { repo.pcCall("highlights", mapOf("video" to page.video)) }
								.onSuccess { data ->
									moments = data["moments"].list.map { Moment(it["at"].num ?: 0.0, it["end"].num ?: 0.0) }
									if (moments.isEmpty()) repo.message.value = tr("Listening to it first")
								}
								.onFailure { repo.message.value = it.message }
							tool = ""
						}
					}
					ToolTile("content_cut", tr("Clip"), false) {
						scope.launch {
							runCatching { repo.pcCall("clip", mapOf("video" to page.video, "at" to position / 1000.0, "seconds" to 30)) }
								.onSuccess { repo.message.value = tr("Clip kept") }.onFailure { repo.message.value = it.message }
						}
					}
				}
				ToolTile("monitor", tr("On PC"), false) { playOnPc() }
			}
		}
		answer?.let { found ->
			Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF161616)).clickable { answer = null }.padding(12.dp)) {
				Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Glyph("help_circle_outline", 14f, Theme.colors.blue)
					Text(found.question, color = Color(0xFF999999), style = Theme.text(11.5f))
				}
				Text(found.text, color = Color(0xFFDDDDDD), style = Theme.text(12.5f))
				if (found.quote.isNotEmpty()) {
					Row(Modifier.padding(top = 6.dp)) {
						Box(Modifier.width(2.dp).height(28.dp).background(Color(0xFF333333)))
						Text("\"…${found.quote}…\"", Modifier.padding(start = 8.dp), color = Color(0xFF8A8A8A), style = Theme.text(11.5f))
					}
				}
			}
		}
	}

	if (menu) PauseMenu(player, paused, wide = false)
	}

	if (asking && series != null) {
		var question by remember { mutableStateOf("") }
		ConfirmSheet(tr("Ask"), tr("Ask"), onDismiss = { asking = false }, onConfirm = confirm@{
			asking = false
			val asked = question.trim()
			if (asked.isEmpty()) return@confirm
			tool = "ask"
			scope.launch {
				runCatching { repo.pcCall("ask", mapOf("series" to series.id, "video" to page.video, "at" to position / 1000.0, "question" to asked), 240) }
					.onSuccess { data ->
						val text = data["answer"].str
						answer = if (text.isNotEmpty()) Answer(asked, text, data["quote"].str)
						else Answer(asked, data["why"].str.ifEmpty { tr("No sure answer") }, data["lines"].list.firstOrNull()?.let { it["text"].str }.orEmpty())
					}
					.onFailure { repo.message.value = it.message }
				tool = ""
			}
		}) {
			Field(question, { question = it }, tr("Where did the key come from?"))
		}
	}
}

/** `.pinfo` */
@Composable
private fun Info(title: String, channel: String, live: Boolean, synced: Boolean) {
	Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (live) LiveTag()
			Text(title, color = Color(0xFFEEEEEE), style = Theme.text(16.5f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
		val meta = listOf(channel, if (synced) tr("progress synced") else "").filter { it.isNotEmpty() }.joinToString(" · ")
		if (meta.isNotEmpty()) Text(meta, Modifier.padding(top = 3.dp), color = Color(0xFF999999), style = Theme.text(12f), maxLines = 1)
	}
}

@OptIn(UnstableApi::class)
@Composable
private fun Picture(player: ExoPlayer, modifier: Modifier) {
	AndroidView(
		factory = { PlayerView(it).apply {
			useController = false
			resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
			setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
			this.player = player
		} },
		modifier = modifier,
		update = { it.player = player },
	)
}

/** `.vid .skip` */
@Composable
private fun SkipButton(text: String, modifier: Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f)).clickable(onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Glyph("skip_next", 16f, Color.Black)
		Text(text, color = Color.Black, style = Theme.text(13f, 600))
	}
}

/** `.ptools div` */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ToolTile(icon: String, label: String, on: Boolean, onClick: () -> Unit) {
	Column(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
		Box(Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primarySoft else Color(0xFF1A1A1A)), contentAlignment = Alignment.Center) {
			Glyph(icon, 19f, if (on) Theme.colors.primary else Color.White)
		}
		Text(label, color = Color(0xFF999999), style = Theme.text(10.5f), maxLines = 1)
	}
}

/** `.seek`: progress in red, intro and outro in green, highlights as amber ticks; tap or drag to seek. */
@Composable
private fun Seek(position: Long, duration: Long, stretches: List<ClosedFloatingPointRange<Double>>, moments: List<Moment>, onSeek: (Long) -> Unit) {
	var dragging by remember { mutableStateOf(false) }
	var dragAt by remember { mutableFloatStateOf(0f) }
	val fraction = if (dragging) dragAt else if (duration > 0) position.toFloat() / duration else 0f
	val seconds = duration / 1000.0
	BoxWithConstraints(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp).fillMaxWidth().height(20.dp)) {
		val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
		val full = maxWidth
		fun at(x: Float) = (x / width).coerceIn(0f, 1f)
		Box(
			Modifier.fillMaxSize().then(if (duration <= 0) Modifier else Modifier
				.pointerInput(width, duration) { detectTapGestures { onSeek((at(it.x) * duration).toLong()) } }
				.pointerInput(width, duration) {
					detectHorizontalDragGestures(
						onDragStart = { dragging = true; dragAt = at(it.x) },
						onDragEnd = { dragging = false; onSeek((dragAt * duration).toLong()) },
						onDragCancel = { dragging = false },
						onHorizontalDrag = { change, _ -> dragAt = at(change.position.x) },
					)
				}),
			contentAlignment = Alignment.CenterStart,
		) {
			Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF333333))) {
				if (seconds > 0) for (range in stretches) {
					val from = (range.start / seconds).toFloat().coerceIn(0f, 1f)
					val length = ((range.endInclusive - range.start) / seconds).toFloat().coerceIn(0f, 1f)
					Box(Modifier.offset(x = full * from).fillMaxHeight().width(full * length).background(Color(0xFF84D487).copy(alpha = 0.7f)))
				}
				Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(RoundedCornerShape(2.dp)).background(Theme.colors.red))
			}
			if (seconds > 0) for (moment in moments) {
				val at = (moment.at / seconds).toFloat().coerceIn(0f, 1f)
				Box(Modifier.offset(x = full * at - 1.5.dp).width(3.dp).height(10.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.amber))
			}
			Box(Modifier.offset(x = full * fraction.coerceIn(0f, 1f) - 6.dp).size(12.dp).clip(CircleShape).background(Theme.colors.red))
		}
	}
}
