package dev.pshell.lib.viewer

import dev.pshell.lib.ui.trn

import dev.pshell.lib.ui.tr
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File

/** Questions about the document to a PC's AI; [by] names where it runs ("iseeu"). */
class PdfAi(val by: String, val ask: suspend (String) -> String, val summary: suspend () -> String)

/** What the PDF viewer may do beyond reading; a null one is not offered. */
class PdfActions(
	val onBack: () -> Unit,
	val ai: PdfAi? = null,
	/** the drawn signature as a PNG with a transparent background, and the page (0-based) it is for */
	val onSign: (suspend (png: ByteArray, page: Int) -> Unit)? = null,
	val marks: List<Mark> = emptyList(),
	val onMarks: (List<Mark>) -> Unit = {},
	val startPage: Int = 0,
	val onPage: (page: Int, pages: Int) -> Unit = { _, _ -> },
)

/** A PDF through Android's PdfRenderer; the text (search, read aloud) where the system's PDF module has it. */
class PdfDoc(file: File) : Closeable {
	private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
	private val renderer = PdfRenderer(descriptor)
	val pages: Int = renderer.pageCount
	private val sizes = HashMap<Int, Pair<Int, Int>>()

	fun size(index: Int): Pair<Int, Int> = synchronized(this) {
		sizes.getOrPut(index) { renderer.openPage(index).use { it.width to it.height } }
	}

	fun render(index: Int, width: Int): Bitmap = synchronized(this) {
		renderer.openPage(index).use { page ->
			val height = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
			val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
			bitmap.eraseColor(android.graphics.Color.WHITE)
			page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
			bitmap
		}
	}

	@SuppressLint("NewApi")
	fun text(index: Int): String = if (!hasText) "" else synchronized(this) {
		renderer.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text } }
	}

	/** The places of [query] on a page, in parts of the page. */
	@SuppressLint("NewApi")
	fun search(index: Int, query: String): List<RectF> = if (!hasText || query.isBlank()) emptyList() else synchronized(this) {
		renderer.openPage(index).use { page ->
			val w = page.width.toFloat()
			val h = page.height.toFloat()
			page.searchText(query).flatMap { it.bounds }.map { RectF(it.left / w, it.top / h, it.right / w, it.bottom / h) }
		}
	}

	override fun close() {
		synchronized(this) {
			runCatching { renderer.close() }
			runCatching { descriptor.close() }
		}
	}

	companion object {
		/** text and search came with the PDF module of extension level 13 (Android 15, or 11+ updated) */
		val hasText: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13
	}
}

/** The phone's voice, one piece after the other. */
private class Speaker(context: Context) {
	private var ready = false
	private val tts = TextToSpeech(context.applicationContext) { ready = it == TextToSpeech.SUCCESS }
	var onDone: () -> Unit = {}

	init {
		tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
			override fun onStart(utteranceId: String?) {}
			override fun onDone(utteranceId: String?) {
				if (utteranceId == LAST) onDone()
			}

			@Deprecated("Deprecated in Java")
			override fun onError(utteranceId: String?) = onDone()
		})
	}

	suspend fun speak(pieces: List<String>): Boolean {
		repeat(30) { if (!ready) delay(100) }
		if (!ready || pieces.isEmpty()) return false
		tts.stop()
		pieces.forEachIndexed { index, text -> tts.speak(text, TextToSpeech.QUEUE_ADD, null, if (index == pieces.lastIndex) LAST else "p$index") }
		return true
	}

	fun stop() = tts.stop()
	fun shutdown() = tts.shutdown()

	companion object {
		const val LAST = "last"
	}
}

/**
 * The PDF viewer of docs/mockups/nas-app.html (screen 5): the pages, search,
 * "Page 3 / 9", marks (a marker pen over the page), the AI's answer and
 * Ask · Summary · Sign · Read.
 */
@Composable
fun PdfViewer(file: File, name: String, actions: PdfActions) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val doc = remember(file) { runCatching { PdfDoc(file) }.getOrNull() }
	DisposableEffect(doc) { onDispose { doc?.close() } }
	val list = rememberLazyListState(actions.startPage.coerceIn(0, ((doc?.pages ?: 1) - 1).coerceAtLeast(0)))
	val page by remember { derivedStateOf { list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > 400) 1 else 0 } }
	val count = doc?.pages ?: 0
	LaunchedEffect(page, count) {
		delay(600)
		if (count > 0) actions.onPage(page.coerceAtMost(count - 1), count)
	}

	val marks = remember(file) { mutableStateListOf<Mark>().apply { addAll(actions.marks) } }
	var marking by remember { mutableStateOf(false) }
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	var hits by remember { mutableStateOf<Map<Int, List<RectF>>>(emptyMap()) }
	var answer by remember { mutableStateOf<Pair<String, String?>?>(null) }
	var asking by remember { mutableStateOf(false) }
	var signing by remember { mutableStateOf(false) }
	var reading by remember { mutableStateOf(false) }
	val speaker = remember { Speaker(context) }
	DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
	speaker.onDone = { reading = false }

	fun saveMarks() = actions.onMarks(marks.toList())

	fun search() {
		val doc = doc ?: return
		val text = query.trim()
		scope.launch {
			val found = withContext(Dispatchers.IO) { (0 until doc.pages).associateWith { doc.search(it, text) }.filterValues { it.isNotEmpty() } }
			hits = found
			val next = found.keys.sorted().firstOrNull { it > page } ?: found.keys.minOrNull()
			if (next != null) list.animateScrollToItem(next)
		}
	}

	Column(Modifier.fillMaxSize().background(Theme.colors.bg)) {
		// .head
		Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left", actions.onBack)
			if (searching) {
				Field(query, { query = it }, tr("Search"), Modifier.weight(1f).height(38.dp), onDone = ::search)
				IconBtn("close") { searching = false; query = ""; hits = emptyMap() }
			} else {
				Text(name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (PdfDoc.hasText && doc != null) IconBtn("magnify") { searching = true }
			}
		}
		if (doc == null) {
			Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Glyph("file_pdf_box", 48f, Theme.colors.faint) }
			return@Column
		}
		LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
			items(count) { index ->
				Page(doc, index, marks.filter { it.page == index }, hits[index].orEmpty(), marking,
					onMark = { marks += it; saveMarks() },
					onUnmark = { x, y -> val rest = Mark.without(marks, index, x, y); if (rest.size != marks.size) { marks.clear(); marks.addAll(rest); saveMarks() } })
			}
		}
		Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
			// .pbar
			Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
				Text(tr("Page %d / %d", (page + 1).coerceAtMost(count), count), color = Theme.colors.muted, style = Theme.text(12.5f))
				Row(
					Modifier.clip(CircleShape).clickable { marking = !marking }.padding(horizontal = 6.dp, vertical = 2.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
				) {
					val color = if (marking) Theme.colors.primary else Theme.colors.muted
					Glyph("draw_pen", 14f, color)
					Text(if (marks.isEmpty()) tr("Mark") else trn(marks.size, "%d mark", "%d marks"), color = color, style = Theme.text(12.5f))
				}
			}
			answer?.let { (question, text) ->
				// .answer
				Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).clickable { answer = null }.padding(14.dp).verticalScroll(rememberScrollState())) {
					Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Glyph("robot_outline", 15f, Theme.colors.blue)
						Text(listOf(question, actions.ai?.by.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					}
					Text(text ?: "…", color = Theme.colors.fg, style = Theme.text(13f))
				}
			}
			// .ptools
			Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				val ai = actions.ai
				if (ai != null) {
					Tool("creation", tr("Ask")) { asking = true }
					Tool("text_box_search_outline", tr("Summary")) {
						answer = tr("Summary") to null
						scope.launch { answer = tr("Summary") to runCatching { ai.summary() }.getOrElse { it.message ?: tr("No answer") } }
					}
				}
				if (actions.onSign != null) Tool("signature_freehand", tr("Sign")) { signing = true }
				if (PdfDoc.hasText) Tool(if (reading) "stop" else "volume_high", if (reading) tr("Stop") else tr("Read")) {
					if (reading) {
						speaker.stop()
						reading = false
					} else {
						reading = true
						scope.launch {
							val from = page
							val text = withContext(Dispatchers.IO) { (from until minOf(count, from + 20)).joinToString("\n") { doc.text(it) } }
							if (!speaker.speak(Speech.chunks(text))) reading = false
						}
					}
				}
			}
		}
	}

	if (asking) {
		var question by remember { mutableStateOf("") }
		val ai = actions.ai
		Ask(tr("Ask"), tr("Ask"), enabled = question.isNotBlank(), onConfirm = {
			asking = false
			val q = question.trim()
			answer = q to null
			if (ai != null) scope.launch { answer = q to runCatching { ai.ask(q) }.getOrElse { it.message ?: tr("No answer") } }
		}, onDismiss = { asking = false }) {
			Field(question, { question = it }, tr("Question"))
		}
	}
	if (signing) {
		val onSign = actions.onSign
		SignaturePad(onDone = { png ->
			signing = false
			if (png != null && onSign != null) scope.launch { onSign(png, page.coerceAtMost(count - 1)) }
		})
	}
}

/** `.ptools .chip` */
@Composable
private fun Tool(icon: String, label: String, onClick: () -> Unit) {
	Row(
		Modifier.height(34.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Glyph(icon, 15f)
		Text(label, color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1)
	}
}

private val MarkColor = Color(0xFFFFC671).copy(alpha = 0.55f)

/** `.page`: one page, its marks and search hits; in marking mode a drag marks, a tap on a mark takes it away. */
@Composable
private fun Page(doc: PdfDoc, index: Int, marks: List<Mark>, hits: List<RectF>, marking: Boolean, onMark: (Mark) -> Unit, onUnmark: (Float, Float) -> Unit) {
	val (w, h) = remember(index) { doc.size(index) }
	BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(w.toFloat() / h.coerceAtLeast(1)).clip(RoundedCornerShape(10.dp)).background(Color(0xFFF4EFE9))) {
		val width = constraints.maxWidth.coerceIn(200, 2400)
		var bitmap by remember(index) { mutableStateOf<Bitmap?>(null) }
		LaunchedEffect(index, width) { bitmap = withContext(Dispatchers.IO) { runCatching { doc.render(index, width) }.getOrNull() } }
		bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
		var from by remember { mutableStateOf<Offset?>(null) }
		var to by remember { mutableStateOf<Offset?>(null) }
		val gestures = if (!marking) Modifier else Modifier
			.pointerInput(index) { detectTapGestures { onUnmark(it.x / size.width, it.y / size.height) } }
			.pointerInput(index) {
				detectDragGestures(
					onDragStart = { from = it; to = it },
					onDrag = { change, _ -> to = change.position },
					onDragEnd = {
						val a = from
						val b = to
						if (a != null && b != null) Mark.of(index, a.x / size.width, a.y / size.height, b.x / size.width, b.y / size.height)?.let(onMark)
						from = null
						to = null
					},
					onDragCancel = { from = null; to = null },
				)
			}
		Canvas(Modifier.fillMaxSize().then(gestures)) {
			for (mark in marks) drawRect(MarkColor, Offset(mark.left * size.width, mark.top * size.height), Size((mark.right - mark.left) * size.width, (mark.bottom - mark.top) * size.height))
			for (hit in hits) drawRect(Color(0xFF6F9FD8).copy(alpha = 0.35f), Offset(hit.left * size.width, hit.top * size.height), Size(hit.width() * size.width, hit.height() * size.height))
			val a = from
			val b = to
			if (a != null && b != null) drawRect(MarkColor, Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)))
		}
	}
}

/** A signature drawn with a finger: [onDone] gets it as a PNG, or null when left. */
@Composable
private fun SignaturePad(onDone: (ByteArray?) -> Unit) {
	val strokes = remember { mutableStateListOf<List<Offset>>() }
	var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
	var area by remember { mutableStateOf(Size.Zero) }
	val ink = Color(0xFF1F3F8F)
	val density = LocalDensity.current.density
	Ask(tr("Sign"), tr("Sign"), enabled = strokes.isNotEmpty(), dismiss = tr("Clear"), onDismissButton = { strokes.clear() }, onConfirm = {
		onDone(png(strokes, area, ink, 3f * density))
	}, onDismiss = { onDone(null) }) {
		Box(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF4EFE9))) {
			Spacer(Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = 34.dp).fillMaxWidth().height(1.dp).background(Color(0xFF9A8F86)))
			Canvas(
				Modifier.fillMaxSize().pointerInput(Unit) {
					detectDragGestures(
						onDragStart = { current = listOf(it) },
						onDrag = { change, _ -> current = current + change.position },
						onDragEnd = { if (current.size > 1) strokes += current; current = emptyList() },
					)
				},
			) {
				area = size
				for (stroke in strokes + listOf(current)) for (i in 1 until stroke.size) drawLine(ink, stroke[i - 1], stroke[i], 3f * density, StrokeCap.Round)
			}
		}
	}
}

private fun png(strokes: List<List<Offset>>, area: Size, ink: Color, width: Float): ByteArray? {
	val points = strokes.flatten()
	if (points.isEmpty() || area.width <= 0f) return null
	val pad = width * 2
	val left = (points.minOf { it.x } - pad).coerceAtLeast(0f)
	val top = (points.minOf { it.y } - pad).coerceAtLeast(0f)
	val right = (points.maxOf { it.x } + pad).coerceAtMost(area.width)
	val bottom = (points.maxOf { it.y } + pad).coerceAtMost(area.height)
	val bitmap = Bitmap.createBitmap((right - left).toInt().coerceAtLeast(1), (bottom - top).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = android.graphics.Color.argb((ink.alpha * 255).toInt(), (ink.red * 255).toInt(), (ink.green * 255).toInt(), (ink.blue * 255).toInt())
		style = Paint.Style.STROKE
		strokeWidth = width
		strokeCap = Paint.Cap.ROUND
		strokeJoin = Paint.Join.ROUND
	}
	val canvas = AndroidCanvas(bitmap)
	for (stroke in strokes) {
		if (stroke.size < 2) continue
		val path = Path()
		path.moveTo(stroke[0].x - left, stroke[0].y - top)
		for (point in stroke.drop(1)) path.lineTo(point.x - left, point.y - top)
		canvas.drawPath(path, paint)
	}
	return ByteArrayOutputStream().use { out ->
		bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
		out.toByteArray()
	}
}
