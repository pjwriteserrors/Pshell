package dev.pshell.smarthome.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.PipeDataSource
import dev.pshell.smarthome.data.Printer
import dev.pshell.smarthome.data.PrinterJob
import dev.pshell.smarthome.data.PrinterState
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.smarthome.data.printer
import dev.pshell.smarthome.data.printerAct
import dev.pshell.smarthome.data.printerCamera
import dev.pshell.smarthome.data.refreshFilament
import dev.pshell.smarthome.data.swapNow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// docs/mockups/smarthome-app.html "3D printer · camera stream, light".

private enum class PrinterSheet { Speed, Dryer, Jobs }

@Composable
fun PrinterScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val flow = remember { repo.printer().map { it to true } }
	val state by flow.collectAsState(null to false)
	val printer = state.first
	val pc = printer?.pc.orEmpty()
	val filament by repo.filament.collectAsState()
	var sheet by remember { mutableStateOf<PrinterSheet?>(null) }
	var spoolSheet by remember { mutableStateOf<SpoolSheet?>(null) }
	var stopping by remember { mutableStateOf(false) }
	var swapping by remember { mutableStateOf(false) }
	val act = { action: String, args: Map<String, Any?> -> scope.launch { repo.printerAct(printer, action, jsonOf(*args.toList().toTypedArray())) } }
	val f = filament
	val tab = if (f == null) 0 else nav.printerTab
	LaunchedEffect(Unit) { repo.refreshFilament() }
	// what a notification or a widget asked for
	LaunchedEffect(nav.printerAsk, f != null) {
		val ask = nav.printerAsk ?: return@LaunchedEffect
		val now = f ?: return@LaunchedEffect
		nav.printerAsk = null
		when (ask) {
			"weigh" -> spoolSheet = now.inPrinter?.let { SpoolSheet.Weigh(it.id) } ?: SpoolSheet.Pick(weigh = true)
			"add" -> spoolSheet = SpoolSheet.Form(null)
			"swap" -> if (now.plan != null && now.plan.waiting == null) swapping = true
		}
	}

	Box(Modifier.fillMaxSize()) {
	Body(onRefresh = { repo.printerAct(printer, "refresh"); repo.refreshFilament() }) {
		PageHead("Printer", nav::pop) {
			if (tab == 1) IconBtn("qrcode_scan") { scanSpool(app, shell) { spoolSheet = it } }
		}
		if (f != null) Segmented(listOf("Print", "Filament", "Stats"), tab, Modifier.padding(bottom = 12.dp)) { nav.printerTab = it }
		val p = printer
		when {
			tab == 1 && f != null -> FilamentTab(f, nav) { spoolSheet = it }
			tab == 2 && f != null -> StatsTab(f)
			p == null -> Quiet(if (state.second) "Offline" else "")
			!p.configured -> Quiet("Not set up")
			!p.online -> Quiet("Offline")
			else -> {
				if (p.cameraShown) Box(Modifier.padding(bottom = 12.dp).fillMaxWidth().height(190.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF121114)).clickable { nav.push(Page.Camera) }) {
					CameraView(app, fill = true) { live ->
						if (live) Live(Modifier.align(Alignment.TopStart).padding(12.dp))
					}
					Row(Modifier.align(Alignment.TopEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						CamTool("lightbulb_on_outline", p.light) { act("light", mapOf("on" to !p.light)) }
						CamTool("fullscreen", false) { nav.push(Page.Camera) }
					}
				}
				Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
					Row {
						Text(if (p.printing) p.title.ifEmpty { "Printing" } else p.status.ifEmpty { "Idle" }, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						if (p.printing) Text(if (p.paused) "paused" else "${Printer.duration(p.secondsLeft)} left", color = Theme.colors.muted, style = Theme.text(12.5f, 500))
					}
					Text(Printer.detail(p), Modifier.padding(top = 2.dp, bottom = if (p.printing) 7.dp else 0.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					if (p.printing) Bar(p.progress.toFloat(), color = if (p.paused) Theme.colors.amber else Theme.colors.primary)
				}
				if (p.printing && f != null) PlanCard(app, f) { swapping = true }
				if (p.printing) Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn(if (p.paused) "Resume" else "Pause", { act(if (p.paused) "resume" else "pause", emptyMap()) }, Modifier.weight(1f), primary = false, icon = if (p.paused) "play" else "pause", height = 48.dp)
					Btn("Stop", { stopping = true }, Modifier.weight(1f), primary = false, icon = "stop", height = 48.dp)
				} else Box(Modifier.height(4.dp))
				if (p.slots.isNotEmpty()) Grid(p.slots, 4) { slot, modifier ->
					val loaded = slot.index == p.loaded
					Column(
						modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface)
							.then(if (loaded) Modifier.border(2.dp, Theme.colors.primary, RoundedCornerShape(16.dp)) else Modifier)
							.padding(horizontal = 6.dp, vertical = 10.dp),
						horizontalAlignment = Alignment.CenterHorizontally,
					) {
						Box(Modifier.padding(bottom = 6.dp).size(26.dp).clip(CircleShape).background(if (slot.empty) Theme.colors.surface3 else Color(slot.colour)).border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape))
						Text(if (slot.empty) "Empty" else slot.type, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
						if (!slot.empty && !slot.direct) Text("${slot.percent} %", color = Theme.colors.faint, style = Theme.text(10.5f), maxLines = 1)
					}
				}
				Box(Modifier.height(12.dp))
				Mini {
					MiniRow("Speed", p.speedName, first = true, onClick = { sheet = PrinterSheet.Speed })
					if (p.hasAce) MiniRow("Dryer", p.dryLine, onClick = { sheet = PrinterSheet.Dryer })
					if (!p.cameraShown) MiniRow("Light", if (p.light) "On" else "Off", onClick = { act("light", mapOf("on" to !p.light)) })
					if (pc.isNotEmpty()) MiniRow("Jobs", p.jobsLine, onClick = { sheet = PrinterSheet.Jobs })
				}
			}
		}
	}
	if (tab == 1) dev.pshell.lib.ui.Fab("plus", "Spool", { spoolSheet = SpoolSheet.Form(null) }, Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp))
	}
	if (f != null) SpoolSheets(app, f, spoolSheet) { spoolSheet = it }
	if (swapping) Ask("Swap now", "Swap", onConfirm = { swapping = false; scope.launch { repo.swapNow() } }, onDismiss = { swapping = false })

	val p = printer
	if (p != null) when (sheet) {
		PrinterSheet.Speed -> Sheet({ sheet = null }) {
			SheetTitle("Speed")
			Segmented(Printer.SPEEDS.map { it.second }, Printer.SPEEDS.indexOfFirst { it.first == p.speed }, Modifier.padding(bottom = 8.dp)) {
				act("speed", mapOf("mode" to Printer.SPEEDS[it].first))
				sheet = null
			}
		}
		PrinterSheet.Dryer -> DryerSheet(p, { sheet = null }) { args -> act("dry", args); sheet = null }
		PrinterSheet.Jobs -> JobsSheet(p, { sheet = null }, onPrint = { job, picks -> scope.launch { repo.printerAct(p, "print", Printer.printArgs(job, picks)) } }) { job ->
			act("forget", mapOf("id" to job.id))
		}
		null -> {}
	}
	if (stopping) Ask("Stop the print", "Stop", onConfirm = { stopping = false; act("stop", emptyMap()) }, onDismiss = { stopping = false })
}

/** `.live` */
@Composable
private fun Live(modifier: Modifier = Modifier) {
	Text("LIVE", modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFFF7A7A)).padding(horizontal = 7.dp, vertical = 2.dp), color = Color.White, style = Theme.text(10f, 700))
}

/** `.camtools span` */
@Composable
private fun CamTool(icon: String, on: Boolean, onClick: () -> Unit) {
	Box(
		Modifier.size(34.dp).clip(CircleShape).background(if (on) Color(0xFFFFD166) else Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, 18f, if (on) Color(0xFF222222) else Color.White) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DryerSheet(p: PrinterState, onDismiss: () -> Unit, onDry: (Map<String, Any?>) -> Unit) {
	Sheet(onDismiss) {
		SheetTitle("Dryer")
		if (p.drying) {
			Text(p.dryLine, Modifier.padding(bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(13f))
			Bar(if (p.dryDuration > 0) (1 - p.dryLeft / p.dryDuration).toFloat() else 0f, Modifier.fillMaxWidth().padding(bottom = 14.dp))
			Btn("Off", { onDry(mapOf("on" to false)) }, Modifier.fillMaxWidth(), primary = false, icon = "stop")
		} else {
			if (p.humidity > 0) Text("${p.humidity.toInt()} % humidity", Modifier.padding(bottom = 10.dp), color = Theme.colors.muted, style = Theme.text(13f))
			FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				for (preset in p.dryPresets) Pill("${preset.label} · ${preset.temp}° · ${Printer.duration(preset.minutes * 60.0)}", icon = "fan") {
					onDry(mapOf("on" to true, "preset" to preset.label))
				}
			}
		}
	}
}

@Composable
private fun JobsSheet(p: PrinterState, onDismiss: () -> Unit, onPrint: (PrinterJob, Map<Int, Int>) -> Unit, onForget: (PrinterJob) -> Unit) {
	var forgetting by remember { mutableStateOf<PrinterJob?>(null) }
	Sheet(onDismiss) {
		SheetTitle("Jobs")
		if (p.jobs.isEmpty()) Quiet("None")
		for (job in p.jobs) JobCard(p, job, onPrint) { forgetting = job }
	}
	forgetting?.let { job ->
		Ask("Forget ${job.title}", "Forget", onConfirm = { forgetting = null; onForget(job) }, onDismiss = { forgetting = null })
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobCard(p: PrinterState, job: PrinterJob, onPrint: (PrinterJob, Map<Int, Int>) -> Unit, onForget: () -> Unit) {
	val chosen = remember(job.id) { mutableStateMapOf<Int, Int>() }
	val picks = Printer.picks(job, chosen)
	val onPrinter = p.printingJob == job.id && p.printing
	Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).padding(12.dp)) {
		Text(job.title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 2, overflow = TextOverflow.Ellipsis)
		val facts = listOfNotNull(
			if (job.seconds > 0) Printer.duration(job.seconds) else null, if (job.grams > 0) Printer.grams(job.grams) else null,
			if (job.layers > 0) "${job.layers} layers" else null,
			when {
				onPrinter -> "printing"
				job.sending -> "sending"
				job.rendering -> "reading"
				job.status == "failed" -> "failed"
				!job.fresh -> "printed"
				else -> "new"
			},
		)
		Text(facts.joinToString(" · "), Modifier.padding(top = 2.dp), color = if (job.status == "failed") Theme.colors.red else Theme.colors.muted, style = Theme.text(12f))
		if (!onPrinter) {
			for (filament in job.filaments) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Box(Modifier.size(18.dp).clip(CircleShape).background(Color(filament.colour)))
				Text("${filament.type.ifEmpty { "Filament" }} · ${Printer.grams(filament.grams)}", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1)
				Glyph("arrow_left", 14f, Theme.colors.faint)
				for (slot in p.slots) {
					if (slot.empty) continue
					Dot(Color(slot.colour), 22.dp, picks[filament.tool] == slot.slot) { chosen[filament.tool] = slot.slot }
				}
			}
			Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Btn("Forget", onForget, Modifier.weight(1f), primary = false, icon = "delete_outline", height = 40.dp, size = 13.5f)
				Btn(
					"Print", { onPrint(job, picks) }, Modifier.weight(1f), icon = "printer_3d", height = 40.dp, size = 13.5f,
					enabled = Printer.ready(job, picks, p.slots) && !p.printing && !job.sending && !job.rendering,
				)
			}
		}
	}
}

// ── camera ─────────────────────────────────────────────────────────────────
/**
 * The printer's camera, played while shown: the stream comes from core, which
 * switches the camera on while somebody watches. [overlay] learns whether
 * pictures come.
 */
@OptIn(UnstableApi::class)
@Composable
private fun BoxScope.CameraView(app: App, fill: Boolean, overlay: @Composable BoxScope.(Boolean) -> Unit) {
	val context = LocalContext.current
	var playing by remember { mutableStateOf(false) }
	var failed by remember { mutableIntStateOf(0) }
	var ratio by remember { mutableFloatStateOf(16f / 9f) }
	val player = remember {
		// a live picture: small buffers, play as soon as there is anything
		val load = DefaultLoadControl.Builder().setBufferDurationsMs(300, 1_500, 100, 300).setPrioritizeTimeOverSizeThresholds(true).build()
		ExoPlayer.Builder(context).setLoadControl(load).build().apply {
			volume = 0f
			playWhenReady = true
		}
	}
	DisposableEffect(Unit) {
		val listener = object : Player.Listener {
			override fun onIsPlayingChanged(isPlaying: Boolean) {
				playing = isPlaying
			}

			override fun onPlayerError(error: PlaybackException) {
				playing = false
				failed += 1
			}

			override fun onPlaybackStateChanged(playbackState: Int) {
				// the stream ended (the camera went quiet): ask again
				if (playbackState == Player.STATE_ENDED) failed += 1
			}

			override fun onVideoSizeChanged(videoSize: VideoSize) {
				if (videoSize.width > 0 && videoSize.height > 0) ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
			}
		}
		player.addListener(listener)
		onDispose {
			player.removeListener(listener)
			player.release()
		}
	}
	// the printer needs a moment before its stream answers; it is asked again after a failure
	LaunchedEffect(failed) {
		delay(if (failed == 0) 1_200L else 2_500L)
		if (failed > 12) return@LaunchedEffect
		val source = ProgressiveMediaSource.Factory(DataSource.Factory { PipeDataSource { app.repo.printerCamera() } }, DefaultExtractorsFactory())
			.createMediaSource(MediaItem.fromUri("pshell://printer/stream"))
		player.setMediaSource(source)
		player.prepare()
	}
	Box(Modifier.align(Alignment.Center).fillMaxSize(), contentAlignment = Alignment.Center) {
		AndroidView(
			factory = { TextureView(it).also(player::setVideoTextureView) },
			modifier = if (fill) Modifier.fillMaxWidth().aspectRatio(ratio, matchHeightConstraintsFirst = false) else Modifier.aspectRatio(ratio),
			onRelease = { player.clearVideoTextureView(it) },
		)
	}
	if (!playing) Glyph(if (failed > 12) "video_off_outline" else "video_outline", 28f, Color.White.copy(alpha = 0.35f), Modifier.align(Alignment.Center))
	overlay(playing)
}

/** The camera over the whole screen (Root draws it without bars). */
@Composable
fun CameraScreen(app: App, nav: Nav) {
	val scope = rememberCoroutineScope()
	val flow = remember { app.repo.printer() }
	val printer by flow.collectAsState(null)
	val view = LocalView.current
	DisposableEffect(Unit) {
		val window = view.context.activity()?.window
		val controller = window?.let { WindowCompat.getInsetsController(it, view) }
		controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
		controller?.hide(WindowInsetsCompat.Type.systemBars())
		onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
	}
	Box(Modifier.fillMaxSize().background(Color.Black)) {
		CameraView(app, fill = false) { live ->
			Row(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				CamTool("chevron_left", false, nav::pop)
				if (live) Live()
			}
		}
		val p = printer
		Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			if (p != null && p.online) CamTool("lightbulb_on_outline", p.light) { scope.launch { app.repo.printerAct(p, "light", jsonOf("on" to !p.light)) } }
			CamTool("fullscreen_exit", false, nav::pop)
		}
		if (p != null && p.printing) Column(
			Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 18.dp, vertical = 12.dp),
		) {
			Row {
				Text(p.title, Modifier.weight(1f), color = Color.White, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text("${Printer.duration(p.secondsLeft)} left", color = Color.White.copy(alpha = 0.75f), style = Theme.text(12.5f))
			}
			Bar(p.progress.toFloat(), Modifier.fillMaxWidth().padding(top = 6.dp))
		}
	}
}

private fun Context.activity(): Activity? = when (this) {
	is Activity -> this
	is ContextWrapper -> baseContext.activity()
	else -> null
}
