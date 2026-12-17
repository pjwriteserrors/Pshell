package dev.pshell.kitchen.ui

import androidx.compose.foundation.background
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.kitchen.App
import dev.pshell.kitchen.data.Draft
import dev.pshell.kitchen.data.DraftPart
import dev.pshell.kitchen.data.Part
import dev.pshell.kitchen.data.Recipe
import dev.pshell.kitchen.data.Units
import dev.pshell.kitchen.data.host
import dev.pshell.kitchen.data.videoSite
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val STEP = mapOf("page" to "Reading page", "download" to "Downloading video", "transcribe" to "Transcribing", "frames" to "Frames", "claude" to "Claude")

/** the imports on their way, on Cook and Use up */
@Composable
fun Imports(app: App, nav: Nav) {
	val reqs = app.repo.requests.collectAsState().value.filter { it.source != "picture" && it.source != "nutrition" }
	if (reqs.isEmpty()) return
	val c = Theme.colors
	Ah("creation", tr("Imports"))
	for (q in reqs) {
		val ready = q.state == "done" && q.result != null
		val failed = q.state == "failed" || q.state == "done" && q.result == null
		Row(
			Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (ready) c.primarySoft else c.surface)
				.clickable { if (ready) nav.push(Page.Review(request = q.id)) else if (failed) nav.sheet = Sheet.Failed(q.id) }.padding(12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			val icon = when (q.source) { "video" -> videoSite(q.url)?.third ?: "play_box_outline"; "photo" -> "image_multiple_outline"; "use" -> "clock_alert_outline"; else -> "web" }
			Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 22f) }
			Column(Modifier.weight(1f)) {
				Strong(if (ready) q.result!!.name + (if (q.open.size > 1) " +${q.open.size - 1}" else "") else q.title, size = 14.5f)
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					when {
						ready -> { Glyph("creation", 14f, c.primary); Small(if (q.open.size > 1) tr("%d dishes to check", q.open.size) else tr("Ready to check"), color = c.primary, lines = 1) }
						failed -> { Glyph("alert_circle_outline", 14f, c.red); Small(q.error.ifEmpty { tr("Nothing found") }, color = c.red, lines = 2) }
						q.state == "working" -> { CircularProgressIndicator(Modifier.size(13.dp), color = c.primary, strokeWidth = 2.dp); Small(listOfNotNull(q.pc.ifEmpty { null }, STEP[q.step]?.let { tr(it) } ?: "Claude").joinToString(" · "), lines = 1) }
						else -> { Glyph("progress_clock", 14f, c.muted); Small(tr("Waiting for a PC"), lines = 1) }
					}
				}
			}
			if (ready || failed) Glyph("chevron_right", 20f, if (ready) c.primary else c.faint)
			else Box(Modifier.size(30.dp).clip(CircleShape).clickable { app.repo.removeRequest(q.id) }, contentAlignment = Alignment.Center) { Glyph("close", 16f, c.faint) }
		}
	}
}

/** New recipe: link, video, photo, write it, a Health dish */
@Composable
fun ColumnScope.NewSheet(app: App, shell: Shell, nav: Nav, sheet: Sheet.New) {
	val repo = app.repo
	val c = Theme.colors
	val scope = rememberCoroutineScope()
	var url by remember(sheet) { mutableStateOf(sheet.url) }
	var note by remember(sheet) { mutableStateOf("") }
	var parsing by remember(sheet) { mutableStateOf(false) }
	var nodata by remember(sheet) { mutableStateOf<String?>(null) }
	val photos = remember(sheet) { mutableStateListOf<String>().also { it.addAll(sheet.photos) } }
	var busy by remember(sheet) { mutableStateOf(false) }
	val mode = sheet.mode
	fun back() { nav.sheet = Sheet.New() }
	fun import() {
		parsing = true
		scope.launch {
			val result = repo.parse(url)
			parsing = false
			val d = result.getOrNull()
			when {
				d != null -> { nav.sheet = null; nav.push(Page.Review(draft = d)) }
				result.isFailure -> nodata = tr("pcore not reachable")
				else -> nodata = tr("No recipe data on this page")
			}
		}
	}
	// shared from another app: a page is read at once (a video waits for a note)
	LaunchedEffect(sheet) { if (sheet.auto && mode == "link" && url.startsWith("http")) import() }
	fun toClaude(source: String) {
		repo.sendRequest(source, url = url, note = note, photos = photos.toList())
		nav.sheet = null
		if (nav.tab != TabId.Cook && !(nav.tab == TabId.Pantry && nav.pantry == "use")) nav.go(TabId.Cook)
	}
	if (mode == null) {
		SheetTitle(tr("New recipe"))
		PickRow("link_variant", tr("Link")) { nav.sheet = Sheet.New("link") }
		PickRow("play_box_outline", tr("Video"), "TikTok · Instagram · YouTube") { nav.sheet = Sheet.New("video") }
		PickRow("camera_outline", tr("Photo")) { nav.sheet = Sheet.New("photo") }
		PickRow("pencil_outline", tr("Write it")) { nav.sheet = null; nav.push(Page.Edit()) }
		val health = repo.dishes.collectAsState().value.values.filter { d -> repo.recipes.value.values.none { it.dish == d.id } }
		PickRow("heart_pulse", tr("From a Health dish"), trailing = { if (health.isNotEmpty()) Pill("${health.size}") }) { nav.sheet = Sheet.New("dish") }
		return
	}
	Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Box(Modifier.size(36.dp).clip(CircleShape).background(c.surface2).clickable { back() }, contentAlignment = Alignment.Center) { Glyph("arrow_left", 18f) }
		Strong(when (mode) { "video" -> tr("Video"); "photo" -> tr("Photo"); "dish" -> tr("Health dishes"); else -> tr("Link") }, size = 20f)
	}
	when (mode) {
		"link", "video" -> {
			Input(url, { url = it.trim(); nodata = null }, if (mode == "video") tr("Video link") else tr("Link"), single = true)
			val site = videoSite(url)
			if (mode == "video" && url.isEmpty()) Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally)) {
				for (i in listOf("play_box_outline", "instagram", "youtube")) Glyph(i, 26f, c.muted)
			}
			if (url.startsWith("http")) {
				Gap(8.dp)
				Tinted(c.surface3) {
					Glyph(site?.third ?: "web", 20f)
					Strong(site?.second ?: host(url), Modifier.weight(1f), size = 14f)
					if (parsing) CircularProgressIndicator(Modifier.size(16.dp), color = c.primary, strokeWidth = 2.dp)
				}
				nodata?.let { why -> Gap(8.dp); Tinted(c.amber) { Glyph("alert_circle_outline", 20f, c.amber); Strong(why, Modifier.weight(1f), size = 14f, lines = 2) } }
				if (site != null || nodata != null) {
					Gap(8.dp)
					Input(note, { note = it }, tr("Note for Claude (optional)"), single = false, minHeight = 70.dp)
					Gap(12.dp)
					Button(tr("Send to Claude"), "creation", Modifier.fillMaxWidth()) { toClaude(if (site != null) "video" else "link") }
				} else if (!parsing) {
					Gap(12.dp)
					Button(tr("Import"), "download_outline", Modifier.fillMaxWidth()) { import() }
				}
			}
		}
		"photo" -> {
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				for (i in photos.indices) Box(Modifier.size(64.dp, 80.dp).clip(RoundedCornerShape(12.dp)).background(c.surface3).clickable { photos.removeAt(i) }, contentAlignment = Alignment.Center) { Glyph("image_outline", 24f, c.muted) }
				if (photos.size < 6) {
					Box(Modifier.size(64.dp, 80.dp).clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable {
						shell.photo { uri -> if (uri != null) { busy = true; scope.launch { photos += withContext(Dispatchers.IO) { shell.photos(listOf(uri)) }; busy = false } } }
					}, contentAlignment = Alignment.Center) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = c.primary, strokeWidth = 2.dp) else Glyph("camera_outline", 24f, c.muted) }
					Box(Modifier.size(64.dp, 80.dp).clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable {
						shell.pick { uris -> if (uris.isNotEmpty()) { busy = true; scope.launch { photos += withContext(Dispatchers.IO) { shell.photos(uris.take(6 - photos.size)) }; busy = false } } }
					}, contentAlignment = Alignment.Center) { Glyph("image_multiple_outline", 24f, c.muted) }
				}
			}
			if (photos.isNotEmpty()) {
				Gap(10.dp)
				Input(note, { note = it }, tr("Note for Claude (optional)"), single = false, minHeight = 70.dp)
				Gap(12.dp)
				Button(tr("Send to Claude"), "creation", Modifier.fillMaxWidth()) { toClaude("photo") }
			}
		}
		"dish" -> {
			val list = repo.dishes.collectAsState().value.values.filter { d -> repo.recipes.value.values.none { it.dish == d.id } }.sortedBy { it.label }
			if (list.isEmpty()) Small("–")
			for (d in list) PickRow("heart_pulse", d.label, d.parts.take(4).joinToString(", ") { d.partLabel(it) }, iconBg = c.primarySoft, iconFg = c.primary) {
				val r = repo.fromHealth(d)
				nav.sheet = null
				nav.push(Page.Recipe(r.id))
			}
		}
	}
}

/** a failed import: again, or screenshots instead */
@Composable
fun ColumnScope.FailedSheet(app: App, nav: Nav, id: String) {
	val q = app.repo.requests.collectAsState().value.firstOrNull { it.id == id } ?: return LaunchedEffect(Unit) { nav.sheet = null }
	val c = Theme.colors
	SheetTitle(q.title)
	Tinted(c.red) { Glyph("alert_circle_outline", 20f, c.red); Strong(q.error.ifEmpty { tr("Nothing found") }, Modifier.weight(1f), size = 14f, lines = 3) }
	Gap(8.dp)
	PickRow("refresh", tr("Try again")) { app.repo.retry(id); nav.sheet = null }
	if (q.source == "video" || q.source == "link") PickRow("cellphone_screenshot", tr("Send screenshots instead")) { app.repo.removeRequest(id); nav.sheet = Sheet.New("photo") }
	PickRow("delete_outline", tr("Remove")) { app.repo.removeRequest(id); nav.sheet = null }
}

// ── check an import ──────────────────────────────────────────────────────
@Composable
fun ReviewScreen(app: App, nav: Nav, page: Page.Review) {
	val repo = app.repo
	val reqs by repo.requests.collectAsState()
	val request = page.request?.let { id -> reqs.firstOrNull { it.id == id } }
	val index = page.index ?: request?.open?.firstOrNull() ?: 0
	val first = remember(page) { (page.draft ?: request?.drafts?.getOrNull(index))?.let(repo::matched) }
	if (first == null) return LaunchedEffect(Unit) { nav.pop() }
	var name by remember(page) { mutableStateOf(first.name) }
	var servings by remember(page) { mutableStateOf(first.servings) }
	val parts = remember(page) { mutableStateListOf<DraftPart>().also { it.addAll(first.parts) } }
	var picture by remember(page) { mutableStateOf(first.image) }
	/** this dish is done (saved or dropped): the next one of the video, or away */
	fun done(saved: Recipe?) {
		val next = request?.open?.filter { it != index }.orEmpty()
		request?.let { repo.markSaved(it.id, index) }
		nav.pop()
		if (next.isNotEmpty()) nav.push(Page.Review(request = request!!.id, index = next.first()))
		else saved?.let { nav.push(Page.Recipe(it.id)) }
	}
	val c = Theme.colors
	val unsure = parts.count { !it.sure || it.ref.isEmpty() && it.grams > 0 }
	Box(Modifier.fillMaxSize()) {
		Body(bottom = 100.dp) {
			SubHead(tr("Check"), onBack = { nav.pop() })
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				val src = when (first.source) { "photo" -> "image_multiple_outline" to tr("%d photos", request?.photos ?: 0); "use" -> "clock_alert_outline" to tr("Use up"); else -> (videoSite(first.url)?.third ?: "web") to (videoSite(first.url)?.second ?: host(first.url)) }
				Pill(src.second, src.first)
				Pill(if (first.by == "claude") "Claude" else tr("Recipe data"), if (first.by == "claude") "creation" else "code_json", if (first.by == "claude") "app" else "plain")
			}
			// a video with several dishes: one at a time
			if (request != null && request.drafts.size > 1) {
				Gap(10.dp)
				Flow(6.dp) {
					for (i in request.drafts.indices) {
						val on = i == index
						val gone = i in request.saved
						Row(
							Modifier.clip(RoundedCornerShape(50)).background(if (on) c.primary else c.surface2)
								.clickable(enabled = !on && !gone) { nav.pop(); nav.push(Page.Review(request = request.id, index = i)) }.padding(horizontal = 12.dp, vertical = 7.dp),
							verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
						) {
							if (gone) Glyph("check", 14f, c.faint)
							Text(request.drafts[i].name, color = if (on) c.onPrimary else if (gone) c.faint else c.fg, style = Theme.text(13f, 650), maxLines = 1)
						}
					}
				}
			}
			rememberPicture(picture)?.let { pic ->
				Gap(12.dp)
				Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(24.dp))) {
					androidx.compose.foundation.Image(pic, null, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
					Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(34.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)).clickable { picture = "" }, contentAlignment = Alignment.Center) {
						Glyph("close", 18f, androidx.compose.ui.graphics.Color.White)
					}
				}
			}
			Gap(12.dp)
			Input(name, { name = it }, tr("Name"))
			Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				if (first.minutes > 0) Pill(tr("%d min", first.minutes), "timer_outline")
				androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
				Stepper("$servings ×", { servings = (servings - 1).coerceAtLeast(1) }, { servings += 1 })
			}
			Ah("format_list_bulleted", tr("Ingredients"), if (unsure > 0) tr("%d to check", unsure) else null, c.amber)
			Panel(flat = true, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
				for ((i, p) in parts.withIndex()) {
					val ok = p.sure && (p.ref.isNotEmpty() || p.grams <= 0)
					val ing = repo.ing(p.ref)
					Row(
						Modifier.padding(vertical = 2.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (ok) androidx.compose.ui.graphics.Color.Transparent else c.amber.copy(alpha = 0.1f))
							.clickable {
								if (p.ref.isEmpty()) nav.sheet = Sheet.Pick { picked -> parts[i] = p.copy(ref = picked.id, sure = true) }
								else parts[i] = p.copy(sure = !p.sure)
							}.padding(horizontal = 6.dp, vertical = 9.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
					) {
						Box(Modifier.size(26.dp).clip(CircleShape).background(if (ok) c.green.copy(alpha = 0.2f) else c.amber.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
							Glyph(if (ok) "check" else if (p.ref.isEmpty()) "magnify" else "help", 15f, if (ok) c.green else c.amber)
						}
						Column(Modifier.weight(1f)) {
							Strong(ing?.label ?: p.name, size = 14f)
							Small(if (ing == null) tr("Not in Health · %s", p.line) else p.line, color = c.faint, lines = 2)
						}
						if (p.grams > 0 || ing != null) Stepper(
							Units.gramsText(p.grams, ing?.piece ?: Units.pieceGrams(p.name)),
							{ parts[i] = p.copy(grams = (p.grams - gramStep(p.grams, ing?.piece)).coerceAtLeast(0.0), sure = true) },
							{ parts[i] = p.copy(grams = p.grams + gramStep(p.grams, ing?.piece), sure = true) }, small = true,
						)
					}
				}
			}
			Ah("chef_hat", tr("Steps"))
			Panel(flat = true) {
				for ((i, st) in first.steps.withIndex()) {
					if (i > 0) Line()
					Row(Modifier.padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
						Text("${i + 1}", color = c.muted, style = Theme.text(13f, 750))
						Text(st.text + if (st.minutes > 0) " · " + tr("%d min", st.minutes) else "", Modifier.weight(1f), color = c.fg, style = Theme.text(14f))
					}
				}
			}
		}
		Row(Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (request != null) Button("", "delete_outline", Modifier.height56(), tone = "quiet") { if (request.open.size > 1) done(null) else { repo.removeRequest(request.id); nav.pop() } }
			Button(if (unsure > 0) tr("Save · %d unchecked", unsure) else tr("Save"), "check", Modifier.weight(1f).height56()) {
				val color = listOf(0xFFF0A23C, 0xFFFF9A7A, 0xFFFFD166, 0xFF9BD36B, 0xFFB79CFF, 0xFF7EC8FF)[kotlin.math.abs(name.hashCode()) % 6]
				val r = repo.saveRecipe(Recipe(
					"", name.trim().ifEmpty { first.name }, "", servings, first.minutes, iconFor(name), color,
					when (first.source) { "video" -> "video"; "photo" -> "photo"; "use" -> "claude"; else -> "web" }, first.url,
					parts.filter { it.name.isNotBlank() }.map { p -> Part(p.ref, repo.ing(p.ref)?.name ?: p.name, p.grams, p.line) }, first.steps,
					i18n = first.i18n,
				))
				// Claude's values are for one of its servings: scaled to the servings saved
				if (first.nutrients.isNotEmpty()) repo.setNutrients(r, first.nutrients.mapValues { it.value * first.servings / servings.coerceAtLeast(1) }, first.stated)
				done(if (picture.isNotEmpty()) repo.keepPicture(r, picture) else r)
				repo.say(tr("Saved"))
			}
		}
	}
}

private fun Modifier.height56() = this.height(56.dp)

fun gramStep(g: Double, piece: Double?): Double = piece ?: if (g >= 100) 50.0 else 10.0

/** a glyph for a recipe by words in its name */
fun iconFor(name: String): String {
	val n = name.lowercase()
	return when {
		Regex("kuchen|cake|muffin|cookie|keks|brownie").containsMatchIn(n) -> "cupcake"
		Regex("suppe|soup|eintopf|stew|curry|dal|chili").containsMatchIn(n) -> "pot_steam_outline"
		Regex("lachs|salmon|fisch|fish|thun|garnele|shrimp").containsMatchIn(n) -> "fish"
		Regex("hähnchen|chicken|huhn").containsMatchIn(n) -> "food_drumstick_outline"
		Regex("pasta|nudel|spaghetti|lasagne|penne").containsMatchIn(n) -> "food_variant"
		Regex("salat|salad|bowl").containsMatchIn(n) -> "bowl_mix_outline"
		Regex("ei\\b|eier|egg|omelett|frittata|shakshuka").containsMatchIn(n) -> "egg_fried"
		Regex("shake|smoothie|oats|porridge|müsli").containsMatchIn(n) -> "cup_outline"
		Regex("pizza").containsMatchIn(n) -> "pizza"
		Regex("burger|sandwich|wrap|toast").containsMatchIn(n) -> "hamburger"
		else -> "silverware_fork_knife"
	}
}
