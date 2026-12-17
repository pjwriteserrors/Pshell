package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.Lang
import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.pshell.health.App
import dev.pshell.health.data.Photo
import dev.pshell.health.train.Body
import dev.pshell.health.train.BodySettings
import dev.pshell.health.train.Measure
import dev.pshell.health.train.Measures
import dev.pshell.health.train.Poses
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

// ── values ─────────────────────────────────────────────────────────────────

private fun plain(value: Double, unit: String): String =
	if (unit == "%" && value == Math.floor(value)) value.toLong().toString() else "%.1f".format(Locale.ROOT, value)

/** a value as the list shows it: the body's with their unit, the rest in cm without */
private fun shown(m: Measure, value: Double): String = if (m.group == Measures.BODY) "${plain(value, m.unit)} ${m.unit}" else plain(value, m.unit)

private fun signed(value: Double, unit: String): String =
	(if (value < 0) "−" else "+") + plain(kotlin.math.abs(value), unit)

private fun day(date: String): String = runCatching {
	val d = LocalDate.parse(date)
	if (Lang.de) d.dayOfMonth.toString() + ". " + d.month.getDisplayName(TextStyle.SHORT, Lang.locale).removeSuffix(".") else d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.dayOfMonth
}.getOrDefault(date)

// ── the figure: where the tape goes (60 × 130) ─────────────────────────────

private val FIGURE = listOf(
	"M23 10 A7 8 0 1 0 37 10 A7 8 0 1 0 23 10 Z",
	"M26.5 17 L33.5 17 L33.5 23 L26.5 23 Z",
	"M16 24 Q30 20 44 24 L42 62 Q30 68 18 62 Z",
	"M18 62 Q30 68 42 62 L43 75 L17 75 Z",
	"M44 25 L51 29 L56 67 L51 68 L46 37 Z",
	"M16 25 L9 29 L4 67 L9 68 L14 37 Z",
	"M30 74 L43 74 L41 124 L33 124 Z",
	"M30 74 L17 74 L19 124 L27 124 Z",
).map { PathParser().parsePathString(it).toPath() }

@Composable
private fun Figure(m: Measure, modifier: Modifier) {
	val body = Theme.colors.surface3
	val tape = Theme.colors.primary
	Canvas(modifier.aspectRatio(60f / 130f)) {
		val s = size.width / 60f
		scale(s, s, pivot = Offset.Zero) {
			for (p in FIGURE) drawPath(p, body)
			if (m.half > 0f) drawLine(tape, Offset(m.x - m.half, m.y), Offset(m.x + m.half, m.y), strokeWidth = 2.2f, cap = StrokeCap.Round)
			else if (m.key == "height") drawLine(tape, Offset(54f, 2f), Offset(54f, 124f), strokeWidth = 1.6f, cap = StrokeCap.Round)
		}
	}
}

@Composable
private fun Spark(values: List<Double>, modifier: Modifier) {
	val color = Theme.colors.primary
	Canvas(modifier) {
		if (values.size < 2) return@Canvas
		val lo = values.min()
		val hi = values.max().let { if (it - lo < 0.5) lo + 0.5 else it }
		val path = Path()
		values.forEachIndexed { i, v ->
			val x = i / (values.size - 1f) * size.width
			val y = size.height - 3.dp.toPx() - ((v - lo) / (hi - lo)).toFloat() * (size.height - 6.dp.toPx())
			if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
		}
		drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
	}
}

// ── Measurements ───────────────────────────────────────────────────────────

/** Measurements: every measure with its latest value and the change since the first. */
@Composable
fun MeasurementsPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val body = remember(version) { Body(app.repo.training.all()) }
	Screen {
		SubHead(tr("Measurements"), nav)
		Row(Modifier.padding(bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Button(tr("Measure now"), "tape_measure", Modifier.weight(1f), height = 44) { nav.push(Page.Measure()) }
			Button(tr("History"), "chart_line", Modifier.weight(1f), kind = "tonal", height = 44) { nav.push(Page.MeasureHistory) }
		}
		for (group in Measures.GROUPS) {
			Text(tr(group), Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12.5f, 600))
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(horizontal = 4.dp, vertical = 2.dp)) {
				for (m in Measures.ALL.filter { it.group == group }) {
					val value = body.current(m.key)
					val change = body.change(m.key)
					Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { nav.push(Page.Measure(m.key)) }.padding(horizontal = 10.dp, vertical = 10.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
					) {
						Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
							Text(tr(m.name), color = Theme.colors.fg, style = Theme.text(14f))
							if (m.side.isNotEmpty()) Text(tr(m.side), Modifier.padding(start = 4.dp, bottom = 1.dp), color = Theme.colors.muted, style = Theme.text(11f))
						}
						Text(value?.let { shown(m, it) } ?: "–", color = if (value == null) Theme.colors.faint else Theme.colors.fg, style = Theme.text(14f, 600))
						Text(
							change?.takeIf { it != 0.0 }?.let { signed(it, m.unit) }.orEmpty(), Modifier.width(52.dp),
							color = if ((change ?: 0.0) > 0) Theme.colors.green else Theme.colors.blue, style = Theme.text(12f), textAlign = TextAlign.End,
						)
					}
				}
			}
		}
	}
}

/** Measure: one measure after another, where and how, the value with − and +. */
@Composable
fun MeasurePage(app: App, nav: Nav, page: Page.Measure) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val body = remember(version) { Body(repo.training.all()) }
	val steps = Measures.STEPS
	var index by remember { mutableIntStateOf(steps.indexOfFirst { s -> s.any { it.key == page.start } }.coerceAtLeast(0)) }
	var side by remember { mutableIntStateOf(if (Measures[page.start.orEmpty()]?.side == "right" && steps[index].size == 2) 1 else 0) }
	val step = steps[index]
	val m = step[side.coerceAtMost(step.lastIndex)]
	var value by remember(m.key) { mutableStateOf(Measures.round(m, body.current(m.key) ?: m.start)) }
	var text by remember(m.key) { mutableStateOf(plain(value, m.unit)) }
	val today = LocalDate.now().toString()

	fun next(save: Boolean) {
		if (save) {
			repo.train.apply(Body.save(repo.training.all(), today, mapOf(m.key to Measures.round(m, value))))
			repo.scope.launch { runCatching { repo.progress.schedule() } }
		}
		if (step.size == 2 && side == 0) {
			side = 1
			return
		}
		if (index == steps.lastIndex) {
			nav.pop()
			return
		}
		index += 1
		side = 0
	}

	fun set(v: Double) {
		value = Measures.round(m, v.coerceIn(0.0, 400.0))
		text = plain(value, m.unit)
	}

	Screen {
		SubHead(tr("Measure"), nav)
		if (step.size == 2) Segments(listOf(tr("Left"), tr("Right")), side, bottom = 10) { side = it }
		Row(
			Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Figure(m, Modifier.height(170.dp))
			Column(Modifier.weight(1f)) {
				Text(tr(m.name), Modifier.padding(bottom = 4.dp), color = Theme.colors.fg, style = Theme.text(16f, 700))
				Text(tr(m.how), color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
		Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) {
			Stepper("minus") { set(value - m.step) }
			Row(verticalAlignment = Alignment.Bottom) {
				BasicTextField(
					text, { t ->
						text = t.filter { it.isDigit() || it == '.' || it == ',' }.take(6)
						text.replace(',', '.').toDoubleOrNull()?.let { value = it }
					},
					Modifier.width(132.dp), singleLine = true,
					textStyle = Theme.text(44f, 300, (-1).sp).copy(color = Theme.colors.fg, textAlign = TextAlign.End),
					keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cursorBrush = SolidColor(Theme.colors.primary),
				)
				Text(m.unit, Modifier.padding(start = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(15f))
			}
			Stepper("plus") { set(value + m.step) }
		}
		val history = body.history[m.key].orEmpty()
		Spark(history.map { it.value }, Modifier.padding(horizontal = 4.dp, vertical = 6.dp).fillMaxWidth().height(46.dp))
		history.firstOrNull()?.let { first ->
			val month = runCatching { LocalDate.parse(first.date).month.getDisplayName(TextStyle.FULL, Lang.locale) }.getOrDefault(first.date)
			val change = body.change(m.key)
			Text(
				tr("%s in %s", plain(first.value, m.unit), month) + (change?.let { " · ${signed(it, m.unit)} ${m.unit}" } ?: ""),
				Modifier.fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(12f), textAlign = TextAlign.Center,
			)
		}
		val nextLabel = when {
			step.size == 2 && side == 0 -> tr("Next: right")
			index == steps.lastIndex -> tr("Done")
			else -> tr("Next: %s", tr(steps[index + 1][0].name).let { if (Lang.de) it else it.lowercase() })
		}
		Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Button(tr("Skip"), modifier = Modifier.weight(1f), kind = "tonal", height = 48) { next(false) }
			Button(nextLabel, modifier = Modifier.weight(2f), height = 48) { next(true) }
		}
		Text(tr("%d of %d", index + 1, steps.size), Modifier.padding(top = 10.dp).fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(12f), textAlign = TextAlign.Center)
	}
}

@Composable
private fun Stepper(icon: String, onClick: () -> Unit) {
	Box(Modifier.size(48.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, 22f) }
}

/** History: each measured value over time. */
@Composable
fun MeasureHistoryPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val body = remember(version) { Body(app.repo.training.all()) }
	Screen {
		SubHead(tr("History"), nav)
		val shown = Measures.ALL.filter { body.history[it.key].orEmpty().isNotEmpty() }
		if (shown.isEmpty()) Empty("tape_measure", tr("Nothing measured yet"))
		for (m in shown) {
			val list = body.history.getValue(m.key)
			Panel {
				Row(verticalAlignment = Alignment.Bottom) {
					Text(tr(m.name) + (if (m.side.isEmpty()) "" else " " + tr(m.side)), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600))
					Text(shown(m, list.last().value), color = Theme.colors.fg, style = Theme.text(14f, 600))
					body.change(m.key)?.let { Text("  " + signed(it, m.unit), color = if (it > 0) Theme.colors.green else Theme.colors.blue, style = Theme.text(12f)) }
				}
				if (list.size >= 2) {
					Spark(list.map { it.value }, Modifier.padding(top = 8.dp).fillMaxWidth().height(54.dp))
					Row(Modifier.padding(top = 4.dp).fillMaxWidth()) {
						Text(day(list.first().date), Modifier.weight(1f), color = Theme.colors.faint, style = Theme.text(11f))
						Text(day(list.last().date), color = Theme.colors.faint, style = Theme.text(11f))
					}
				} else Text(day(list.first().date), Modifier.padding(top = 4.dp), color = Theme.colors.faint, style = Theme.text(11f))
			}
		}
	}
}

// ── photos ─────────────────────────────────────────────────────────────────

private val PHOTO_BG = Brush.linearGradient(listOf(Color(0xFF3A302A), Color(0xFF1C1714)))

/** A photo (or its place while it loads), filling [modifier]. */
@Composable
fun PhotoImage(app: App, photo: Photo?, size: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop, alpha: Float = 1f, label: String? = null) {
	val version by app.repo.progress.version.collectAsState()
	val bitmap by produceState<Bitmap?>(null, photo?.name, photo?.file, version) {
		value = photo?.let { runCatching { app.repo.progress.bitmap(it, size) }.getOrNull() }
	}
	Box(modifier) {
		bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale, alpha = alpha) }
		if (label != null) Text(
			label, Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 1.dp),
			color = Color(0xFFEEE5DC), style = Theme.text(10.5f),
		)
	}
}

@Composable
private fun Thumb(app: App, photo: Photo?, label: String?, modifier: Modifier) {
	Box(modifier.aspectRatio(3f / 4f).clip(RoundedCornerShape(14.dp)).background(PHOTO_BG), contentAlignment = Alignment.Center) {
		if (photo == null) Glyph("camera_outline", 20f, Theme.colors.faint)
		else PhotoImage(app, photo, 256, Modifier.fillMaxSize(), label = label)
	}
}

/** A thumb with its date right under it. */
@Composable
private fun Captioned(app: App, photo: Photo?, caption: String) {
	Column(Modifier.width(74.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
		Thumb(app, photo, null, Modifier.fillMaxWidth())
		Text(caption, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 2, textAlign = TextAlign.Center)
	}
}

/** The poses of the photos of one pose, oldest first. */
private fun ofPose(photos: List<Photo>, pose: String) = photos.filter { it.pose == pose }.sortedBy { it.date }

private fun nextText(at: java.time.LocalDateTime?): String? {
	val d = at?.toLocalDate() ?: return null
	val today = LocalDate.now()
	return when {
		d == today -> tr("Today")
		ChronoUnit.DAYS.between(today, d) < 7 -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale)
		else -> day(d.toString())
	}
}

/** Progress › Body: the first and the latest photo, what changed most, the next photo day; Measurements and Photos. */
@Composable
fun BodyCard(app: App, nav: Nav) {
	val progress = app.repo.progress
	val version by app.repo.version.collectAsState()
	val photosVersion by progress.version.collectAsState()
	val photos = remember(version, photosVersion) { progress.photos() }
	val body = remember(version) { Body(app.repo.training.all()) }
	val settings = remember(version) { progress.settings() }
	LaunchedEffect(Unit) { progress.refreshRemote() }
	val pose = Poses.ALL.firstOrNull { p -> photos.any { it.pose == p } } ?: Poses.ALL[0]
	val list = ofPose(photos, pose)
	val first = list.firstOrNull()
	val last = list.lastOrNull()?.takeIf { it != first }
	Label(tr("Body"))
	Panel(onClick = { nav.push(Page.Photos) }) {
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
			if (first == null) Captioned(app, null, tr("No photos yet"))
			else {
				Captioned(app, first, if (last == null) day(first.date) else tr("First · %s", day(first.date)))
				if (last != null) Captioned(app, last, tr("Latest · %s", day(last.date)))
			}
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
				val top = remember(body) { body.top(3) }
				for ((m, change) in top) Row {
					Text(tr(m.name), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Text("${signed(change, m.unit)} ${m.unit}", color = Theme.colors.fg, style = Theme.text(13f, 700))
				}
				if (top.isEmpty()) Text(tr("No changes measured yet"), color = Theme.colors.muted, style = Theme.text(13f))
				nextText(remember(version, photosVersion) { if (settings.photos == "off") null else progress.nextPhoto() })?.let { next ->
					Row {
						Text(tr("Next photo"), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f))
						Text(next, color = Theme.colors.muted, style = Theme.text(13f))
					}
				}
			}
		}
	}
	Panel(tight = true) {
		val last = body.last
		Line("tape_measure", tr("Measurements"), if (last == null) "" else tr("%d · last on %s", body.count, day(last)), onClick = { nav.push(Page.Measurements) }) { Glyph("chevron_right", 19f, Theme.colors.muted) }
		val dates = photos.map { it.date }.distinct().sorted()
		val weeks = dates.firstOrNull()?.let { ChronoUnit.WEEKS.between(LocalDate.parse(it), LocalDate.now()) + 1 }
		val poses = settings.poses.joinToString(", ").ifEmpty { Poses.ALL.joinToString(", ") }
		Line("image_multiple_outline", tr("Photos"), listOfNotNull(weeks?.let { trn(it.toInt(), "%d week", "%d weeks") }, poses.split(", ").joinToString(", ") { tr(Poses.label(it)) }).joinToString(" · "), onClick = { nav.push(Page.Photos) }) {
			Glyph("chevron_right", 19f, Theme.colors.muted)
		}
	}
}

/** Photos: one pose at a time, by month. */
@Composable
fun PhotosPage(app: App, nav: Nav) {
	val progress = app.repo.progress
	val version by progress.version.collectAsState()
	val photos = remember(version) { progress.photos() }
	LaunchedEffect(Unit) { progress.refreshRemote() }
	var pose by remember { mutableIntStateOf(0) }
	Screen {
		SubHead(tr("Photos"), nav) { SmallIcon("camera_outline") { nav.push(Page.Camera) } }
		Segments(Poses.ALL.map(Poses::label), pose, bottom = 10) { pose = it }
		val list = ofPose(photos, Poses.ALL[pose]).reversed()
		if (list.isEmpty()) {
			Empty("camera_outline", tr("No photos yet")) { Button(tr("Take photos"), "camera_outline") { nav.push(Page.Camera) } }
			return@Screen
		}
		Button(tr("Compare"), "compare_horizontal", Modifier.fillMaxWidth(), kind = "tonal", height = 44) { nav.push(Page.Compare(Poses.ALL[pose])) }
		val months = list.groupBy { YearMonth.from(LocalDate.parse(it.date)) }
		for ((month, items) in months) {
			Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 6.dp).fillMaxWidth()) {
				val name = month.month.getDisplayName(TextStyle.FULL, Lang.locale) + if (month.year != LocalDate.now().year) " ${month.year}" else ""
				Text(name, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f))
				Text(trn(items.size, "%d photo", "%d photos"), color = Theme.colors.muted, style = Theme.text(12.5f))
			}
			for (row in items.chunked(3)) Row(Modifier.padding(bottom = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (p in row) Box(Modifier.weight(1f).clickable { nav.push(Page.Compare(p.pose, p.date)) }) { Thumb(app, p, day(p.date), Modifier.fillMaxWidth()) }
				repeat(3 - row.size) { Box(Modifier.weight(1f)) }
			}
		}
	}
}

/** Compare: two days of a pose, a line to drag between them, what changed. */
@Composable
fun ComparePage(app: App, nav: Nav, page: Page.Compare) {
	val progress = app.repo.progress
	val version by progress.version.collectAsState()
	val records by app.repo.version.collectAsState()
	val photos = remember(version) { progress.photos() }
	val body = remember(records) { Body(app.repo.training.all()) }
	var pose by remember { mutableIntStateOf(Poses.ALL.indexOf(page.pose).coerceAtLeast(0)) }
	val list = ofPose(photos, Poses.ALL[pose])
	var a by remember(pose) { mutableStateOf(list.firstOrNull()?.date) }
	var b by remember(pose) { mutableStateOf(page.b?.takeIf { d -> list.any { it.date == d } && Poses.ALL[pose] == page.pose } ?: list.lastOrNull()?.date) }
	var split by remember { mutableFloatStateOf(0.5f) }
	var picking by remember { mutableStateOf<Char?>(null) }
	Screen {
		SubHead(tr("Compare"), nav)
		Segments(Poses.ALL.map(Poses::label), pose, bottom = 10) { pose = it; picking = null }
		if (list.isEmpty()) {
			Empty("compare_horizontal", tr("No photos yet"))
			return@Screen
		}
		val left = list.firstOrNull { it.date == a }
		val right = list.firstOrNull { it.date == b }
		BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1C1714))) {
			val width = constraints.maxWidth.toFloat()
			Box(
				Modifier.fillMaxSize()
					.pointerInput(Unit) { detectHorizontalDragGestures { change, dx -> change.consume(); split = (split + dx / width).coerceIn(0f, 1f) } }
					.pointerInput(Unit) { detectTapGestures { split = (it.x / width).coerceIn(0f, 1f) } },
			) {
				PhotoImage(app, left, 1024, Modifier.fillMaxSize())
				PhotoImage(app, right, 1024, Modifier.fillMaxSize().drawWithContent { clipRect(left = size.width * split) { this@drawWithContent.drawContent() } })
				Box(Modifier.offset(x = with(androidx.compose.ui.platform.LocalDensity.current) { (width * split).toDp() } - 1.5.dp).width(3.dp).fillMaxHeight().background(Color(0xFFEEE5DC)))
				Box(
					Modifier.align(Alignment.CenterStart).offset(x = with(androidx.compose.ui.platform.LocalDensity.current) { (width * split).toDp() } - 17.dp)
						.size(34.dp).clip(CircleShape).background(Color(0xFFEEE5DC)),
					contentAlignment = Alignment.Center,
				) { Glyph("swap_horizontal", 18f, Color(0xFF1D1A18)) }
			}
			for ((which, date, align) in listOf(Triple('a', a, Alignment.TopStart), Triple('b', b, Alignment.TopEnd))) Text(
				date?.let(::day) ?: "–",
				Modifier.align(align).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(if (picking == which) Theme.colors.primary else Color.Black.copy(alpha = 0.5f))
					.clickable { picking = if (picking == which) null else which }.padding(horizontal = 8.dp, vertical = 2.dp),
				color = if (picking == which) Theme.colors.onPrimary else Color(0xFFEEE5DC), style = Theme.text(11.5f),
			)
		}
		val which = picking
		if (which != null) {
			Gap(10)
			Chips {
				for (p in list.reversed()) Pill(day(p.date), (if (which == 'a') a else b) == p.date) {
					if (which == 'a') a = p.date else b = p.date
					picking = null
				}
			}
		}
		val from = listOfNotNull(a, b).minOrNull()
		val to = listOfNotNull(a, b).maxOrNull()
		if (from != null && to != null && from != to) {
			val changes = listOfNotNull(
				Measures["weight"]?.let { m -> body.change(m.key, from, to)?.let { m to it } },
				Measures["waist"]?.let { m -> body.change(m.key, from, to)?.let { m to it } },
				Measures["biceps_l"]?.let { m -> body.change(m.key, from, to)?.let { m to it } },
			)
			if (changes.isNotEmpty()) Row(Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for ((m, change) in changes) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface).padding(horizontal = 10.dp, vertical = 8.dp)) {
					Text(if (m.key == "biceps_l") tr("Arms") else tr(m.name), color = Theme.colors.muted, style = Theme.text(11f))
					Text("${signed(change, m.unit)} ${m.unit}", color = Theme.colors.fg, style = Theme.text(15f, 700))
				}
				repeat(3 - changes.size) { Box(Modifier.weight(1f)) }
			}
		}
	}
}

// ── the camera ─────────────────────────────────────────────────────────────

private val LIGHT = Color(0xFFEEE5DC)

/** The picture as the preview showed it: upright, mirrored for the front camera, at most 1600 px. */
private fun upright(source: Bitmap, rotation: Int, mirror: Boolean): Bitmap {
	val scale = minOf(1f, 1600f / maxOf(source.width, source.height))
	val matrix = Matrix().apply {
		postScale(scale, scale)
		postRotate(rotation.toFloat())
		if (mirror) postScale(-1f, 1f)
	}
	return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

/** The camera: last time's photo of the pose over the preview, the poses, a 10 s timer, front or back. */
@Composable
fun CameraPage(app: App, shell: Shell, nav: Nav) {
	val context = LocalContext.current
	val lifecycle = LocalLifecycleOwner.current
	val progress = app.repo.progress
	val scope = rememberCoroutineScope()
	val settings = remember { progress.settings() }
	val version by progress.version.collectAsState()
	val photos = remember(version) { progress.photos() }
	fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
	var granted by remember { mutableStateOf(allowed()) }
	LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = allowed() }
	val poses = settings.poses.ifEmpty { Poses.ALL }
	var pose by remember { mutableStateOf(poses.first()) }
	var timer by remember { mutableStateOf(settings.timer) }
	var front by remember { mutableStateOf(false) }
	var count by remember { mutableIntStateOf(0) }
	var busy by remember { mutableStateOf(false) }
	var countdown by remember { mutableStateOf<Job?>(null) }
	val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
	val preview = remember {
		PreviewView(context).apply {
			scaleType = PreviewView.ScaleType.FIT_CENTER
			implementationMode = PreviewView.ImplementationMode.COMPATIBLE
		}
	}
	DisposableEffect(Unit) {
		shell.keepOn(true)
		onDispose { shell.keepOn(false) }
	}
	DisposableEffect(front, granted) {
		if (!granted) return@DisposableEffect onDispose {}
		val future = ProcessCameraProvider.getInstance(context)
		var provider: ProcessCameraProvider? = null
		future.addListener({
			val p = runCatching { future.get() }.getOrNull() ?: return@addListener
			provider = p
			val use = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
			val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
			runCatching {
				p.unbindAll()
				p.bindToLifecycle(lifecycle, selector, use, capture)
			}.onFailure { app.repo.say(tr("Camera not available")) }
		}, ContextCompat.getMainExecutor(context))
		onDispose { provider?.unbindAll() }
	}

	fun shoot() {
		if (busy) return
		busy = true
		val mirror = front
		val shotPose = pose
		capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
			override fun onCaptureSuccess(image: ImageProxy) {
				val rotation = image.imageInfo.rotationDegrees
				val raw = runCatching { image.toBitmap() }.getOrNull()
				image.close()
				if (raw == null) {
					busy = false
					return
				}
				scope.launch {
					runCatching {
						val picture = withContext(Dispatchers.Default) { upright(raw, rotation, mirror) }
						progress.save(picture, LocalDate.now().toString(), shotPose)
					}.onFailure { app.repo.say(tr("Could not save the photo")) }
					busy = false
					val next = poses.getOrNull(poses.indexOf(shotPose) + 1)
					if (next != null) pose = next else app.repo.say(tr("Saved"))
				}
			}

			override fun onError(exception: ImageCaptureException) {
				busy = false
				app.repo.say(tr("Could not take the photo"))
			}
		})
	}

	fun press() {
		val running = countdown
		if (running != null) {
			running.cancel()
			countdown = null
			count = 0
			return
		}
		if (!timer) return shoot()
		countdown = scope.launch {
			for (i in 10 downTo 1) {
				count = i
				delay(1000)
			}
			count = 0
			countdown = null
			shoot()
		}
	}

	val ghost = photos.filter { it.pose == pose }.maxByOrNull { it.date }
	val firstDate = photos.minOfOrNull { it.date }
	val week = firstDate?.let { ChronoUnit.WEEKS.between(LocalDate.parse(it), LocalDate.now()) + 1 } ?: 1
	Box(Modifier.fillMaxSize().background(Color(0xFF120F0D))) {
		if (granted) {
			AndroidView({ preview }, Modifier.fillMaxSize())
			if (ghost != null) PhotoImage(app, ghost, 1024, Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(3f / 4f), alpha = 0.35f)
		} else Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Glyph("camera_outline", 44f, LIGHT)
			Gap(16)
			Button(tr("Allow camera"), "camera_outline") { shell.ask(Manifest.permission.CAMERA) }
		}
		Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Box(Modifier.size(40.dp).clip(CircleShape).clickable { nav.pop() }, contentAlignment = Alignment.Center) { Glyph("arrow_left", 20f, LIGHT) }
				Text(tr("Week %d · %s", week, tr(Poses.label(pose))), Modifier.weight(1f), color = LIGHT, style = Theme.text(14f, 600), textAlign = TextAlign.Center)
				Row(
					Modifier.clip(CircleShape).clickable { timer = !timer }.padding(horizontal = 10.dp, vertical = 8.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
				) {
					Glyph(if (timer) "timer_outline" else "timer_off_outline", 18f, LIGHT)
					Text(if (timer) "10 s" else tr("Off"), color = LIGHT, style = Theme.text(13f))
				}
			}
			Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
				for (p in poses) {
					val on = p == pose
					Text(
						tr(Poses.label(p)),
						Modifier.clip(CircleShape).background(if (on) LIGHT else Color.Black.copy(alpha = 0.45f)).clickable { pose = p }.padding(horizontal = 12.dp, vertical = 5.dp),
						color = if (on) Color(0xFF1D1A18) else Color(0xFFD8D0C8), style = Theme.text(12.5f, if (on) 600 else 400),
					)
				}
			}
		}
		if (count > 0) Text("$count", Modifier.align(Alignment.Center), color = LIGHT, style = Theme.text(96f, 300))
		Row(
			Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 30.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceAround,
		) {
			Box(Modifier.size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable { nav.pop(); nav.push(Page.Photos) }, contentAlignment = Alignment.Center) {
				Glyph("image_multiple_outline", 22f, LIGHT)
			}
			Box(
				Modifier.size(70.dp).clip(CircleShape).border(4.dp, LIGHT, CircleShape).clickable(enabled = granted && !busy) { press() },
				contentAlignment = Alignment.Center,
			) {
				Box(Modifier.size(54.dp).clip(CircleShape).background(if (countdown != null) Theme.colors.red else LIGHT.copy(alpha = if (busy) 0.5f else 1f)))
			}
			Box(Modifier.size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable { front = !front }, contentAlignment = Alignment.Center) {
				Glyph("camera_flip_outline", 22f, LIGHT)
			}
		}
	}
}

// ── settings ───────────────────────────────────────────────────────────────

private val WEEK = DayOfWeek.entries

/** Train settings › Progress photos, the NAS, Measurements (`profile.body`). */
@Composable
fun BodySettingsSection(app: App) {
	val repo = app.repo
	val context = LocalContext.current
	val version by repo.version.collectAsState()
	val s = remember(version) { repo.progress.settings() }
	var editDay by remember { mutableStateOf(false) }
	var editPoses by remember { mutableStateOf(false) }
	fun save(next: BodySettings) {
		repo.training.put("profile", mapOf("body" to next.fields()))
		repo.train.flushSoon()
		repo.scope.launch {
			runCatching { repo.progress.schedule() }
			if (next.nas && !s.nas) repo.progress.upload()
		}
	}
	Panel(tight = true) {
		Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
			Chips(bottom = 0) { for ((key, label) in listOf("off" to "Off", "weekly" to "Weekly", "monthly" to "Monthly")) Pill(tr(label), s.photos == key) { save(s.copy(photos = key)) } }
		}
		if (s.photos != "off") {
			val dayName = s.day.getDisplayName(TextStyle.FULL, Lang.locale)
			Line(null, tr("Day"), onClick = { editDay = !editDay }) {
				Text("$dayName · ${s.time.hour}:${"%02d".format(s.time.minute)}", color = Theme.colors.muted, style = Theme.text(13.5f))
			}
			if (editDay) Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
				Chips(bottom = 8) {
					for (d in WEEK) Pill(d.getDisplayName(TextStyle.SHORT, Lang.locale), d == s.day) { save(s.copy(day = d)) }
					Pill("${s.time.hour}:${"%02d".format(s.time.minute)}", icon = "clock_outline") {
						TimePickerDialog(context, { _, h, min -> save(s.copy(time = LocalTime.of(h, min))) }, s.time.hour, s.time.minute, true).show()
					}
				}
			}
			Line(null, tr("Poses"), onClick = { editPoses = !editPoses }) {
				Text(s.poses.joinToString(", ") { tr(Poses.label(it)) }, color = Theme.colors.muted, style = Theme.text(13.5f))
			}
			if (editPoses) Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (p in Poses.ALL) {
					val on = p in s.poses
					Pill(tr(Poses.label(p)), on) {
						val next = if (on) s.poses - p else s.poses + p
						if (next.isNotEmpty()) save(s.copy(poses = Poses.ALL.filter { it in next }))
					}
				}
			}
			Line("timer_outline", tr("Timer")) { Switch(s.timer) { save(s.copy(timer = it)) } }
		}
	}
	Label(tr("Saved to the NAS"))
	Panel(tight = true) {
		Line("nas", tr("Upload to the NAS")) { Switch(s.nas) { save(s.copy(nas = it)) } }
		Row(Modifier.padding(horizontal = 6.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Glyph("folder_lock_outline", 19f, Theme.colors.muted)
			Text(
				repo.progress.folder().removePrefix("/"),
				Modifier.clip(RoundedCornerShape(6.dp)).background(Theme.colors.surface2).padding(horizontal = 6.dp, vertical = 2.dp),
				color = Theme.colors.fg, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis,
			)
		}
		Line("eye_off_outline", tr("Keep off the phone's gallery")) { Switch(true, enabled = false) {} }
	}
	Label(tr("Measurements"))
	Panel(tight = true) {
		Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
			Chips(bottom = 0) { for ((weeks, label) in listOf(1 to "Weekly", 2 to "Every 2 weeks", 4 to "Every 4 weeks")) Pill(tr(label), s.measureWeeks == weeks) { save(s.copy(measureWeeks = weeks)) } }
		}
	}
}
