package dev.pshell.printer.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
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
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.printer.App
import dev.pshell.printer.data.Filament
import dev.pshell.printer.data.FilamentState
import dev.pshell.printer.data.PipeDataSource
import dev.pshell.printer.data.Printer
import dev.pshell.printer.data.PrinterJob
import dev.pshell.printer.data.PrinterState
import dev.pshell.printer.data.jsonOf
import dev.pshell.printer.data.printer
import dev.pshell.printer.data.printerAct
import dev.pshell.printer.data.printerCamera
import dev.pshell.printer.data.swapNow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// docs/mockups/redesign/structure-home-pc.html "Printer · Print": the camera,
// the print, the spool in the printer, jobs, speed, the plug (Smart Home's).

private enum class PrinterSheet { Speed, Jobs }

@Composable
fun PrintTab(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val flow = remember { repo.printer().map { it to true } }
	val state by flow.collectAsState(null to false)
	val printer = state.first
	val pc = printer?.pc.orEmpty()
	val filament by repo.filament.collectAsState()
	val plugs by repo.plugFlow.collectAsState()
	val plug = repo.plug(plugs, filament?.settings)
	var sheet by remember { mutableStateOf<PrinterSheet?>(null) }
	var spoolSheet by remember { mutableStateOf<SpoolSheet?>(null) }
	var stopping by remember { mutableStateOf(false) }
	var swapping by remember { mutableStateOf(false) }
	val act = { action: String, args: Map<String, Any?> -> scope.launch { repo.printerAct(printer, action, jsonOf(*args.toList().toTypedArray())) } }
	val f = filament
	// what a notification or a widget asked for
	LaunchedEffect(nav.ask, f != null) {
		val ask = nav.ask ?: return@LaunchedEffect
		val now = f ?: return@LaunchedEffect
		if (ask !in setOf("load", "swap")) return@LaunchedEffect
		nav.ask = null
		if (ask == "swap" && now.plan != null && now.plan.waiting == null) swapping = true
	}
	val p = printer
	Body(onRefresh = { repo.printerAct(printer, "refresh"); repo.refresh() }) {
		PageHeader(tr("Printer"), actions = listOfNotNull(
			HeaderAction("video_outline") { nav.push(Page.Camera) }.takeIf { p?.cameraShown == true },
			HeaderAction("cog_outline", warn = p != null && !p.configured) { nav.push(Page.Settings) },
		))
		when {
			p == null -> EmptyState("printer_3d", if (state.second) tr("Offline") else "")
			!p.configured -> EmptyState("printer_3d", tr("Not set up"))
			!p.online -> EmptyState("printer_3d", tr("Offline"))
			else -> {
				if (p.cameraShown) Box(Modifier.padding(bottom = 12.dp).fillMaxWidth().height(190.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF121114)).clickable { nav.push(Page.Camera) }) {
					CameraView(app, fill = true) { live ->
						if (live) Live(Modifier.align(Alignment.TopStart).padding(12.dp))
					}
					Row(Modifier.align(Alignment.BottomEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						CamTool("lightbulb_on_outline", p.light) { act("light", mapOf("on" to !p.light)) }
						CamTool("fullscreen", false) { nav.push(Page.Camera) }
					}
				}
				Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
					Row(verticalAlignment = Alignment.CenterVertically) {
						Text(if (p.printing) p.title.ifEmpty { tr("Printing") } else p.name.ifEmpty { p.status.ifEmpty { tr("Idle") } }, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						when {
							p.printing && p.paused -> KitPill(tr("Paused"), Tone.Warn)
							p.printing -> Text(tr("%s left", Printer.duration(p.secondsLeft)), color = Theme.colors.muted, style = Theme.text(12.5f, 500))
							else -> KitPill(tr("Ready"), Tone.Ok)
						}
					}
					Text(Printer.detail(p), Modifier.padding(top = 2.dp, bottom = if (p.printing) 7.dp else 0.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					if (p.printing) Bar(p.progress.toFloat(), color = if (p.paused) Theme.colors.amber else Theme.colors.primary)
					if (p.printing) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Btn(if (p.paused) tr("Resume") else tr("Pause"), { act(if (p.paused) "resume" else "pause", emptyMap()) }, Modifier.weight(1f), primary = false, icon = if (p.paused) "play" else "pause", height = 44.dp)
						Btn(tr("Stop"), { stopping = true }, Modifier.weight(1f), primary = false, icon = "stop", height = 44.dp)
					}
				}
				if (p.printing && f?.plan != null) PlanCard(app, f) { swapping = true }
			}
		}
		if (f != null && !(p?.printing == true && f.plan != null)) {
			val spool = f.inPrinter
			Row(
				Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface)
					.clickable { nav.go(TabId.Filament) }.padding(14.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				SpoolPic(spool, 52.dp)
				Column(Modifier.weight(1f)) {
					Label(tr("In the printer"))
					Text(spool?.label ?: tr("None"), Modifier.padding(top = 2.dp), color = Theme.colors.fg, style = Theme.text(15.5f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
					if (spool != null) Text(listOf(spool.material, Filament.grams(spool.left)).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				}
				Glyph("chevron_right", 20f, Theme.colors.faint)
			}
		}
		Mini {
			var first = true
			fun firstRow() = first.also { first = false }
			if (pc.isNotEmpty() && p != null) MiniRow(tr("Jobs · %s", pc), p.jobsLine, icon = "file_document_outline", first = firstRow(), onClick = { sheet = PrinterSheet.Jobs })
			if (p != null && p.online) MiniRow(tr("Speed"), p.speedName, icon = "speedometer", first = firstRow(), onClick = { sheet = PrinterSheet.Speed })
			if (p != null && p.online && !p.cameraShown) MiniRow(tr("Light"), if (p.light) tr("On") else tr("Off"), icon = "lightbulb_on_outline", first = firstRow(), onClick = { act("light", mapOf("on" to !p.light)) })
			MiniRow(tr("Plug"), plug?.let { plugLine(it) } ?: tr("Not set"), icon = "power_socket_eu", first = firstRow(), onClick = { shell.openSmartHome(plug?.id) }) {
				Text(tr("Smart Home ›"), color = Theme.colors.primary, style = Theme.text(12.5f, 650))
			}
		}
	}
	if (f != null) SpoolSheets(app, f, spoolSheet) { spoolSheet = it }
	if (swapping) ConfirmSheet(tr("Swap now"), tr("Swap"), onConfirm = { swapping = false; scope.launch { repo.swapNow() } }, onDismiss = { swapping = false })

	if (p != null) when (sheet) {
		PrinterSheet.Speed -> KitSheet({ sheet = null }, tr("Speed")) {
			Segmented(Printer.SPEEDS.map { tr(it.second) }, Printer.SPEEDS.indexOfFirst { it.first == p.speed }, Modifier.padding(bottom = 8.dp)) {
				act("speed", mapOf("mode" to Printer.SPEEDS[it].first))
				sheet = null
			}
		}
		PrinterSheet.Jobs -> JobsSheet(p, f, { sheet = null }, onPrint = { job -> scope.launch { repo.printerAct(p, "print", Printer.printArgs(job, emptyMap())) } }) { job ->
			act("forget", mapOf("id" to job.id))
		}
		null -> {}
	}
	if (stopping) ConfirmSheet(tr("Stop the print?"), tr("Stop"), onConfirm = { stopping = false; act("stop", emptyMap()) }, onDismiss = { stopping = false })
}

/** `On · 4 W`, `Off`, `Offline` */
fun plugLine(plug: dev.pshell.printer.data.PrinterPlug): String = when {
	!plug.online -> tr("Offline")
	plug.on == false -> tr("Off")
	plug.watts != null -> tr("On") + " · ${plug.watts.roundToInt()} W"
	else -> tr("On")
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

@Composable
private fun JobsSheet(p: PrinterState, f: FilamentState?, onDismiss: () -> Unit, onPrint: (PrinterJob) -> Unit, onForget: (PrinterJob) -> Unit) {
	var forgetting by remember { mutableStateOf<PrinterJob?>(null) }
	KitSheet(onDismiss, tr("Jobs · %s", p.pc)) {
		if (p.jobs.isEmpty()) EmptyState("file_document_outline", tr("No jobs"))
		for (job in p.jobs) JobCard(p, f, job, onPrint) { forgetting = job }
	}
	forgetting?.let { job ->
		ConfirmSheet(tr("Forget %s", job.title), tr("Forget"), onConfirm = { forgetting = null; onForget(job) }, onDismiss = { forgetting = null })
	}
}

/** a job of the PC: what it takes against the one spool in the printer (no ACE) */
@Composable
private fun JobCard(p: PrinterState, f: FilamentState?, job: PrinterJob, onPrint: (PrinterJob) -> Unit, onForget: () -> Unit) {
	val onPrinter = p.printingJob == job.id && p.printing
	Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).padding(12.dp)) {
		Text(job.title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 2, overflow = TextOverflow.Ellipsis)
		val facts = listOfNotNull(
			if (job.layers > 0) trn(job.layers, "%d layer", "%d layers") else null,
			if (job.grams > 0) Printer.grams(job.grams) else null, if (job.seconds > 0) Printer.duration(job.seconds) else null,
			when {
				onPrinter -> tr("printing")
				job.sending -> tr("sending")
				job.rendering -> tr("reading")
				job.status == "failed" -> tr("failed")
				!job.fresh -> tr("printed")
				else -> tr("new")
			},
		)
		Text(facts.joinToString(" · "), Modifier.padding(top = 2.dp), color = if (job.status == "failed") Theme.colors.red else Theme.colors.muted, style = Theme.text(12f))
		if (!onPrinter) {
			val spool = f?.inPrinter
			val need = job.grams.takeIf { it > 0 } ?: job.filaments.sumOf { it.grams }
			Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				SpoolPic(spool, 26.dp)
				val type = job.filaments.firstOrNull()?.type?.ifEmpty { null } ?: tr("Filament")
				val short = spool != null && need > spool.left
				Text(
					"$type · ${Printer.grams(need)} ← " + (spool?.let { "${it.label} · ${Filament.grams(it.left)}" } ?: tr("None in the printer")),
					Modifier.weight(1f), color = if (short || spool == null) Theme.colors.amber else Theme.colors.fg, style = Theme.text(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis,
				)
			}
			Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Btn(tr("Forget"), onForget, Modifier.weight(1f), primary = false, icon = "delete_outline", height = 40.dp, size = 13.5f)
				Btn(
					tr("Print"), { onPrint(job) }, Modifier.weight(1f), icon = "printer_3d", height = 40.dp, size = 13.5f,
					enabled = spool != null && !p.printing && !job.sending && !job.rendering,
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
				Text(tr("%s left", Printer.duration(p.secondsLeft)), color = Color.White.copy(alpha = 0.75f), style = Theme.text(12.5f))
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
