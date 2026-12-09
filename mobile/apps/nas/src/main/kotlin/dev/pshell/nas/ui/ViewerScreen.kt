package dev.pshell.nas.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.viewer.ImageViewer
import dev.pshell.lib.viewer.Mark
import dev.pshell.lib.viewer.PdfActions
import dev.pshell.lib.viewer.PdfAi
import dev.pshell.lib.viewer.PdfViewer
import dev.pshell.lib.viewer.Picture
import dev.pshell.lib.viewer.SubtitleTrack
import dev.pshell.lib.viewer.Subtitles
import dev.pshell.lib.viewer.Video
import dev.pshell.lib.viewer.VideoActions
import dev.pshell.lib.viewer.VideoViewer
import dev.pshell.nas.App
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Nas
import dev.pshell.nas.data.NasTask
import dev.pshell.nas.data.Paths
import dev.pshell.nas.data.Seen
import dev.pshell.nas.data.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Work that outlives a screen (progress sent when the viewer closes). */
private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** A file in its viewer (`:lib:viewer`): pictures, video and audio, PDF; anything else opens in another app. */
@Composable
fun ViewerScreen(app: App, shell: Shell, nav: Nav, page: Page.View) {
	var entry by remember(page) { mutableStateOf(page.entry) }
	LaunchedEffect(page) {
		if (entry.size == 0L) runCatching { app.nas.stat(entry.path) }.getOrNull()?.let { entry = it.copy(kind = it.kind.ifEmpty { entry.kind }) }
	}
	when (entry.type) {
		"image" -> ImageView(app, shell, nav, entry, page.among)
		"video", "audio" -> if (entry.size > 0) VideoView(app, shell, nav, entry) else Box(Modifier.fillMaxSize().background(Color.Black))
		"pdf" -> PdfView(app, nav, entry)
		else -> OtherView(app, shell, nav, entry)
	}
}

@Composable
private fun ImageView(app: App, shell: Shell, nav: Nav, entry: Entry, among: List<Entry>) {
	val scope = rememberCoroutineScope()
	val list = among.filter { it.type == "image" }.ifEmpty { listOf(entry) }
	val pictures = list.map { item ->
		val local = app.offline.file(item.path)
		Picture(local?.let { Uri.fromFile(it).toString() } ?: app.nas.fileUrl(item.path), app.nas.thumbUrl(item.path, 1024), item.name)
	}
	ImageViewer(pictures, list.indexOfFirst { it.path == entry.path }.coerceAtLeast(0), app.images, onBack = nav::pop) { index ->
		val current = list[index]
		WhiteIcon("share_variant_outline") { scope.launch { runCatching { shell.openWith(app.nas.local(current.path, app.offline)) } } }
		WhiteIcon("monitor") { onPc(app, current.path) }
	}
}

@Composable
private fun WhiteIcon(icon: String, onClick: () -> Unit) = EndIcon(icon, Color.White, 22f, onClick)

private fun onPc(app: App, path: String) {
	background.launch {
		try {
			app.core.call("", "nas", "open", json("path" to path), timeoutSeconds = 20)
		} catch (error: LinkError) {
			app.repo.say(error.message ?: "PC not reachable")
		}
	}
}

/** Pushes how far a video is to pcore (the PC's player goes on there). */
private fun keepVideo(app: App, entry: Entry, positionMs: Long, durationMs: Long) {
	if (durationMs <= 0) return
	val pos = positionMs / 1000.0
	val dur = durationMs / 1000.0
	val seen = Seen("video", entry.name, entry.size, Paths.syncWhere(entry.path), Math.round(pos * 10) / 10.0, Math.round(dur * 10) / 10.0, Seen.watched(pos, dur), 0, 0, System.currentTimeMillis())
	background.launch { runCatching { app.progress.put(seen) } }
}

@Composable
private fun VideoView(app: App, shell: Shell, nav: Nav, entry: Entry) {
	val pinned by app.offline.pinned.collectAsState()
	var video by remember(entry.path) { mutableStateOf<Video?>(null) }
	LaunchedEffect(entry.path) {
		val names = withTimeoutOrNull(3_000) { runCatching { app.nas.ls(entry.parent).map { it.name } }.getOrNull() }.orEmpty()
		val tracks = Subtitles.beside(entry.name, names).map {
			SubtitleTrack(app.nas.fileUrl(Paths.join(entry.parent, it.name)), Subtitles.label(it.language), it.language, it.mime)
		}
		withTimeoutOrNull(2_000) { runCatching { app.progress.pull() } }
		val seen = app.repo.seen(entry)
		val start = seen?.takeIf { !it.watched && it.pos > 15 && it.pos < it.dur - 20 }?.let { (it.pos * 1000).toLong() } ?: 0L
		val local = app.offline.file(entry.path)
		val meta = listOf(entry.parent.substringAfterLast('/'), Format.size(entry.size), tracks.firstOrNull()?.let { if (it.name == "Subtitles") "Subtitles" else "${it.name} subtitles" }.orEmpty())
			.filter { it.isNotEmpty() }.joinToString(" · ")
		video = Video(local?.let { Uri.fromFile(it).toString() } ?: app.nas.fileUrl(entry.path), Format.videoTitle(entry.path), meta, tracks, null, start)
	}
	val current = video
	if (current == null) {
		Box(Modifier.fillMaxSize().background(Color.Black))
		return
	}
	val kept = entry.path in pinned
	VideoViewer(current, app.nas.client, shell.inPip, VideoActions(
		onPip = shell::pip,
		onPc = {
			// the progress goes out as the player pauses; the PC's sync takes it before the player there opens
			background.launch {
				delay(2500)
				onPc(app, entry.path)
			}
		},
		onOffline = {
			if (kept) app.offline.unpin(entry.path)
			else background.launch { runCatching { app.offline.pin(entry.path, entry.size, entry.mtime.toLong()) }.onFailure { app.repo.say(it.message ?: "Failed") } }
		},
		offline = kept,
		onProgress = { position, duration -> keepVideo(app, entry, position, duration) },
	))
}

/** A describe task of the NAS (Ollama on the PC), waited for: the answer for this file. */
private suspend fun describe(app: App, path: String, question: String): String {
	val id = app.nas.runTask("describe", listOf(path), mapOf("question" to question))
	val task = waitFor(app, id)
	if (task.state != "done") throw IllegalStateException(task.error.ifEmpty { "No answer" })
	return task.result["describe"][path].str.ifEmpty { "No answer" }
}

private suspend fun waitFor(app: App, id: String): NasTask {
	val until = System.currentTimeMillis() + 6 * 60_000
	while (true) {
		val task = app.nas.task(id)
		if (!task.open || System.currentTimeMillis() > until) return task
		delay(1500)
	}
}

@Composable
private fun PdfView(app: App, nav: Nav, entry: Entry) {
	val status by app.repo.status.collectAsState()
	var file by remember(entry.path) { mutableStateOf<File?>(null) }
	var failed by remember(entry.path) { mutableStateOf(false) }
	LaunchedEffect(entry.path) {
		app.repo.refreshStatus()
		file = runCatching { app.nas.local(entry.path, app.offline) }.getOrNull()
		failed = file == null
	}
	val local = file
	if (local == null) {
		Loading(nav, entry, failed)
		return
	}
	val marksFile = File(app.filesDir, "marks/${Nas.hash(entry.path)}.json")
	val seen = remember(entry.path) { app.repo.seen(entry) }
	val worker = status?.takeIf { it.worker }?.workerName
	Box(Modifier.statusBarsPadding()) {
		PdfViewer(local, entry.name, PdfActions(
			onBack = nav::pop,
			ai = worker?.let { by ->
				PdfAi(by.ifEmpty { "PC" }, ask = { describe(app, entry.path, it) }, summary = { describe(app, entry.path, "") })
			},
			onSign = { png, page -> sign(app, entry, png, page) },
			marks = remember(entry.path) { Mark.decode(runCatching { marksFile.readText() }.getOrNull()) },
			onMarks = { marks -> runCatching { marksFile.parentFile?.mkdirs(); marksFile.writeText(Mark.encode(marks)) } },
			startPage = seen?.page ?: 0,
			onPage = { page, pages ->
				background.launch { runCatching { app.progress.put(Seen("pdf", entry.name, entry.size, Paths.syncWhere(entry.path), 0.0, 0.0, false, page, pages, System.currentTimeMillis())) } }
			},
		))
	}
}

/** The signature onto the page by the NAS's `pdf` task (pdftools sign); the signed copy lands beside the file. */
private suspend fun sign(app: App, entry: Entry, png: ByteArray, page: Int) {
	try {
		val node = app.getSharedPreferences("nas-app", 0).getString("node", "phone")
		val signature = app.nas.put("/.pshell/signatures/$node.png", png)
		val id = app.nas.runTask("pdf", listOf(entry.path), mapOf("op" to "sign", "image_path" to signature.path, "page" to (page + 1).toString(), "position" to "bottom-right"))
		val task = waitFor(app, id)
		if (task.state == "done") {
			app.nas.changed.value += 1
			app.repo.say("Signed")
		} else app.repo.say(task.error.ifEmpty { "Not signed" })
	} catch (error: Exception) {
		app.repo.say(error.message ?: "Not signed")
	}
}

@Composable
private fun Loading(nav: Nav, entry: Entry, failed: Boolean) {
	Column(Modifier.fillMaxSize().background(Theme.colors.bg).statusBarsPadding().padding(16.dp)) {
		PageHead(entry.name, nav::pop)
		Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
			if (failed) Glyph("nas", 40f, Theme.colors.faint) else Bar(0.3f, Modifier.width(120.dp))
		}
	}
}

/** Anything else: fetched, then handed to an app that opens it. */
@Composable
private fun OtherView(app: App, shell: Shell, nav: Nav, entry: Entry) {
	var progress by remember { mutableFloatStateOf(0f) }
	var file by remember { mutableStateOf<File?>(app.offline.file(entry.path)) }
	var failed by remember { mutableStateOf(false) }
	LaunchedEffect(entry.path) {
		if (file == null) {
			file = runCatching {
				val target = File(app.cacheDir, "nas/${Nas.hash(entry.path)}/${entry.name}")
				if (target.exists() && target.length() == entry.size) target else app.nas.download(entry.path, target) { done, total -> if (total > 0) progress = done.toFloat() / total }
			}.getOrNull()
			failed = file == null
		}
		file?.let { shell.openWith(it) }
	}
	Column(Modifier.fillMaxSize().background(Theme.colors.bg).statusBarsPadding().padding(16.dp)) {
		PageHead(entry.name, nav::pop)
		Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
			EntryIcon(entry, 64.dp)
			Text(Format.fileLine(entry), color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			val ready = file
			when {
				ready != null -> Btn("Open with", { shell.openWith(ready) }, icon = "share_variant_outline")
				failed -> Glyph("nas", 28f, Theme.colors.faint)
				else -> Bar(progress, Modifier.width(160.dp))
			}
		}
	}
}
