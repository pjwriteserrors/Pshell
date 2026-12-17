package dev.pshell.core.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.pshell.core.App
import dev.pshell.core.ideas.Category
import dev.pshell.core.ideas.Idea
import dev.pshell.core.ideas.IdeaNav
import dev.pshell.core.ideas.Ideas
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Fab
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitToggle
import dev.pshell.lib.ui.LargeTitle
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr

// ── small parts ──────────────────────────────────────────────────────────────
fun catColor(hex: String?, fallback: Color): Color =
	runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

@Composable
private fun colorOf(app: App, cat: String): Color = catColor(app.ideas.cat(cat)?.color, Theme.colors.muted)

@Composable
private fun Spinner(size: Int = 14) = CircularProgressIndicator(Modifier.size(size.dp), color = Theme.colors.primary, strokeWidth = (size / 7f).coerceAtLeast(2f).dp, trackColor = Theme.colors.surface3)

@Composable
private fun CatTag(name: String, color: Color, onClick: (() -> Unit)? = null) {
	Row(
		Modifier.height(22.dp).clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.18f))
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Text(name, color = color, style = Theme.text(11.5f, 700), maxLines = 1)
		if (onClick != null) Glyph("menu_down", 14f, color)
	}
}

/** a mockup's state in a row: being written, failed, or its newest version */
@Composable
private fun MockBadge(idea: Idea) {
	val c = Theme.colors
	when {
		idea.building -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			Spinner()
			Text(if (idea.state == "working" && idea.pc.isNotEmpty()) idea.pc else tr("Waiting"), color = c.muted, style = Theme.text(11.5f, 700))
		}
		idea.state == "failed" && idea.mockups.isEmpty() -> Text(tr("Failed"), color = c.red, style = Theme.text(11.5f, 700))
		idea.mockups.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			Glyph("cellphone_screenshot", 14f, c.primary)
			Text("v${idea.mockups.last().v}", color = c.primary, style = Theme.text(11.5f, 700))
		}
	}
}

private fun ago(ms: Long) = Format.ago(ms / 1000.0)

/** A multi-line text field in the kit's look. */
@Composable
private fun Area(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, big: Boolean = false, lines: Int = 3) {
	val style = if (big) Theme.text(20f, 700, (-0.3).sp) else Theme.text(15f)
	Box(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (big) Color.Transparent else Theme.colors.surface2)
			.padding(horizontal = if (big) 2.dp else 16.dp, vertical = if (big) 4.dp else 12.dp),
	) {
		if (value.isEmpty()) Text(placeholder, color = Theme.colors.muted, style = style)
		BasicTextField(
			value, onChange, Modifier.fillMaxWidth().heightIn(min = (if (big) 28 else lines * 20).dp),
			textStyle = style.copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
		)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.surface) {
		Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp).navigationBarsPadding().imePadding(), content = content)
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatChips(cats: List<Category>, selected: String, onPick: (String) -> Unit) {
	FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		for (cat in cats) DotChip(cat.name, catColor(cat.color, Theme.colors.muted), selected == cat.id) { onPick(if (selected == cat.id) "" else cat.id) }
	}
}

/** `.chip` with the category's colour dot */
@Composable
private fun DotChip(text: String, dot: Color?, on: Boolean, count: Int? = null, onClick: () -> Unit) {
	val c = Theme.colors
	val fg = if (on) c.onPrimary else c.fg
	Row(
		Modifier.height(34.dp).clip(RoundedCornerShape(12.dp)).background(if (on) c.primary else c.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (dot != null) Box(Modifier.size(10.dp).clip(CircleShape).background(if (on) c.onPrimary else dot))
		Text(text, color = fg, style = Theme.text(13.5f, 550), maxLines = 1)
		if (count != null) Text("$count", color = fg.copy(alpha = 0.6f), style = Theme.text(13.5f, 550))
	}
}

// ── Home: the card ───────────────────────────────────────────────────────────
@Composable
fun IdeasCard(app: App, onList: () -> Unit, onOpen: (String) -> Unit, onNew: (Boolean) -> Unit) {
	val c = Theme.colors
	val ideas by app.ideas.ideas.collectAsState()
	app.ideas.cats.collectAsState().value
	val open = ideas.filter { !it.done }
	val running = ideas.count { it.building }
	Column(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
			.background(Brush.linearGradient(listOf(c.amber.copy(alpha = 0.18f).compositeOver(c.surface), c.surface), Offset.Zero, Offset(600f, 700f)))
			.padding(14.dp),
	) {
		Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onList), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph("lightbulb_on_outline", 20f, c.amber)
			Text(tr("Ideas"), Modifier.weight(1f), color = c.fg, style = Theme.text(15f, 650))
			if (running > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Spinner()
				Text("$running", color = c.muted, style = Theme.text(11.5f, 700))
			}
			Text("${open.size}", color = c.muted, style = Theme.text(12.5f, 650))
			Chevron()
		}
		Row(
			Modifier.padding(top = 12.dp).fillMaxWidth().height(50.dp).clip(CircleShape).background(c.surface2).clickable { onNew(false) }.padding(start = 16.dp, end = 6.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(tr("New idea…"), Modifier.weight(1f), color = c.muted, style = Theme.text(15f))
			RoundIcon("microphone", size = 38.dp) { onNew(true) }
		}
		for (idea in open.take(2)) Row(
			Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpen(idea.id) }.padding(vertical = 2.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Box(Modifier.size(10.dp).clip(CircleShape).background(colorOf(app, idea.cat)))
			Text(idea.title, Modifier.weight(1f), color = c.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			MockBadge(idea)
		}
	}
}

// ── the list ────────────────────────────────────────────────────────────────
@Composable
fun IdeasScreen(app: App, onBack: () -> Unit, onOpen: (String) -> Unit, onNew: () -> Unit) {
	val c = Theme.colors
	val ideas by app.ideas.ideas.collectAsState()
	val cats by app.ideas.cats.collectAsState()
	var done by rememberSaveable { mutableStateOf(false) }
	var cat by rememberSaveable { mutableStateOf("") }
	var query by rememberSaveable { mutableStateOf<String?>(null) }
	var managing by remember { mutableStateOf(false) }
	rememberMinute()
	LaunchedEffect(Unit) { app.ideas.sync() }

	val q = query.orEmpty().trim().lowercase()
	val shown = ideas.filter { it.done == done && (cat.isEmpty() || it.cat == cat) && (q.isEmpty() || (it.title + " " + it.text).lowercase().contains(q)) }

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { app.ideas.sync() }) {
			Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				RoundIcon("arrow_left", size = 38.dp, onClick = onBack)
				Spacer(Modifier.weight(1f))
				RoundIcon(if (query != null) "close" else "magnify", size = 38.dp) { query = if (query == null) "" else null }
				RoundIcon("tag_outline", size = 38.dp) { managing = true }
			}
			if (query != null) Field(query.orEmpty(), { query = it }, tr("Search ideas"), Modifier.padding(top = 8.dp), icon = "magnify")
			else LargeTitle(tr("Ideas"), Modifier.padding(top = 8.dp))
			Segmented(
				listOf(tr("Open") + " · " + ideas.count { !it.done }, tr("Done") + " · " + ideas.count { it.done }),
				if (done) 1 else 0, { done = it == 1 }, Modifier.padding(top = 12.dp).fillMaxWidth(),
			)
			ChipRow(Modifier.padding(top = 8.dp)) {
				DotChip(tr("All"), null, cat.isEmpty(), if (!done) ideas.count { !it.done } else null) { cat = "" }
				for (one in cats) DotChip(one.name, catColor(one.color, c.muted), cat == one.id, if (!done) ideas.count { !it.done && it.cat == one.id } else null) { cat = if (cat == one.id) "" else one.id }
			}
			if (shown.isEmpty()) Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				Glyph("lightbulb_outline", 40f, c.faint)
				Text(if (q.isNotEmpty()) tr("Nothing found") else tr("No ideas"), Modifier.padding(top = 8.dp), color = c.muted, style = Theme.text(14f))
			} else Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.surface).padding(6.dp)) {
				shown.forEachIndexed { i, idea ->
					if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
					IdeaRow(app, idea) { onOpen(idea.id) }
				}
			}
		}
		Fab("plus", tr("Idea"), onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = dev.pshell.lib.ui.DockSpace))
	}
	if (managing) CategoriesSheet(app) { managing = false }
}

@Composable
private fun IdeaRow(app: App, idea: Idea, onClick: () -> Unit) {
	val c = Theme.colors
	val color = colorOf(app, idea.cat)
	Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
			Glyph(if (idea.done) "check" else "lightbulb_outline", 20f, color)
		}
		Column(Modifier.weight(1f)) {
			Text(idea.title, color = if (idea.done) c.muted else c.fg, style = Theme.text(15f, 640), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (idea.text.isNotEmpty()) Text(idea.text, Modifier.padding(top = 3.dp), color = c.muted, style = Theme.text(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				CatTag(app.ideas.cat(idea.cat)?.name ?: tr("Inbox"), color)
				if (idea.todo) Glyph("checkbox_marked_circle_outline", 14f, c.muted)
				MockBadge(idea)
				Spacer(Modifier.weight(1f))
				Text(ago(idea.at), color = c.faint, style = Theme.text(11f))
			}
		}
	}
}

// ── one idea ────────────────────────────────────────────────────────────────
@Composable
fun IdeaScreen(app: App, shell: Shell, id: String, onBack: () -> Unit, onView: (Int) -> Unit) {
	val c = Theme.colors
	val ideas by app.ideas.ideas.collectAsState()
	app.ideas.cats.collectAsState().value
	val idea = ideas.firstOrNull { it.id == id } ?: return Box(Modifier.fillMaxSize()) { LaunchedEffect(Unit) { onBack() } }
	val context = LocalContext.current
	var sheet by remember { mutableStateOf<String?>(null) }
	var selected by rememberSaveable(id) { mutableIntStateOf(0) }
	rememberMinute()
	DisposableEffect(id) {
		app.ideas.showing = id
		app.ideas.cancelNotification(id)
		onDispose { if (app.ideas.showing == id) app.ideas.showing = null }
	}
	val color = colorOf(app, idea.cat)

	Body(onRefresh = { app.ideas.sync() }) {
		Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			RoundIcon("arrow_left", size = 38.dp, onClick = onBack)
			Spacer(Modifier.weight(1f))
			RoundIcon("pencil_outline", size = 38.dp) { sheet = "edit" }
			RoundIcon("dots_vertical", size = 38.dp) { sheet = "menu" }
		}
		Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			CatTag(app.ideas.cat(idea.cat)?.name ?: tr("Inbox"), color) { sheet = "cat" }
			Text(ago(idea.at), color = c.faint, style = Theme.text(11f))
			if (idea.done) Text(tr("Done"), color = c.green, style = Theme.text(11.5f, 700))
		}
		Text(idea.title, Modifier.padding(start = 2.dp, top = 10.dp, bottom = 8.dp), color = c.fg, style = Theme.text(26f, 750, (-0.7).sp))
		if (idea.text.isNotEmpty()) Text(idea.text, color = c.fg, style = Theme.text(15f).copy(lineHeight = 22.sp))
		else Text(tr("Add details…"), Modifier.clickable { sheet = "edit" }, color = c.muted, style = Theme.text(15f))
		if (idea.link.isNotEmpty()) Row(
			Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface2)
				.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(idea.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
				.padding(8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(c.surface3), contentAlignment = Alignment.Center) { Glyph("link_variant", 18f) }
			Text(idea.link, Modifier.weight(1f), color = c.fg, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}

		Label(tr("Mockup"))
		val last = idea.mockups.lastOrNull()
		when {
			last == null && idea.building -> Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface).padding(18.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				Spinner(34)
				Text(if (idea.state == "working" && idea.pc.isNotEmpty()) tr("Claude on %s", idea.pc) else tr("Waiting for a builder"), color = c.fg, style = Theme.text(15f, 650))
			}
			last == null -> Column {
				if (idea.state == "failed") Text(idea.error, Modifier.padding(bottom = 10.dp), color = c.red, style = Theme.text(13f))
				Btn(if (idea.state == "failed") tr("Try again") else tr("Create mockup"), { app.ideas.requestMockup(id) }, Modifier.fillMaxWidth(), primary = false, icon = "creation")
			}
			else -> {
				val sel = idea.mockups.firstOrNull { it.v == selected } ?: last
				Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface).padding(14.dp)) {
					Box(
						Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(18.dp))
							.background(Brush.linearGradient(listOf(color.copy(alpha = 0.30f).compositeOver(c.surface2), c.surface2), Offset.Zero, Offset(500f, 400f)))
							.clickable { onView(sel.v) },
						contentAlignment = Alignment.Center,
					) { Glyph("cellphone_screenshot", 44f, color) }
					Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
							for (m in idea.mockups.takeLast(6)) Box(
								Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).background(if (m == sel) c.primary else c.surface2).clickable { selected = m.v }.padding(horizontal = 12.dp),
								contentAlignment = Alignment.Center,
							) { Text("v${m.v}", color = if (m == sel) c.onPrimary else c.fg, style = Theme.text(12.5f, 700)) }
							if (idea.building) Row(Modifier.height(30.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
								Spinner()
								Text("v${last.v + 1}", color = c.muted, style = Theme.text(12.5f, 700))
							}
						}
						Text(listOf(sel.by, ago(sel.at)).filter { it.isNotEmpty() }.joinToString(" · "), color = c.faint, style = Theme.text(11f))
					}
					if (sel.note.isNotEmpty()) Text(sel.note, Modifier.padding(top = 8.dp, start = 10.dp), color = c.muted, style = Theme.text(12.5f))
					if (idea.state == "failed") Text(idea.error, Modifier.padding(top = 8.dp), color = c.red, style = Theme.text(12.5f))
					Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Btn(tr("Revise"), { sheet = "revise" }, Modifier.weight(1f), primary = false, icon = "pencil_outline", height = 40.dp, size = 13.5f, enabled = !idea.building)
						Btn(tr("Open"), { onView(sel.v) }, Modifier.weight(1f), icon = "open_in_new", height = 40.dp, size = 13.5f)
					}
				}
			}
		}

		Label(tr("Next"))
		Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.surface).padding(6.dp)) {
			ListRow("checkbox_marked_circle_outline", if (idea.todo) tr("In Todos") else tr("Add to Todos"), iconColor = c.primary,
				onClick = { if (!idea.todo) app.ideas.toTodo(idea) }) { if (idea.todo) Glyph("check", 20f, c.primary) }
			ListRow(if (idea.done) "restore" else "check_all", if (idea.done) tr("Reopen") else tr("Mark done"), iconColor = c.primary, onClick = {
				app.ideas.setDone(id, !idea.done)
				if (!idea.done) onBack()
			})
		}
	}

	when (sheet) {
		"edit" -> EditSheet(app, idea) { sheet = null }
		"revise" -> ReviseSheet(app, shell, idea) { sheet = null }
		"cat" -> PickCategorySheet(app, idea) { sheet = null }
		"menu" -> Sheet({ sheet = null }) {
			ListRow("tag_outline", tr("Category"), onClick = { sheet = "cat" })
			idea.mockups.lastOrNull()?.let { m -> ListRow("monitor", tr("Open on PC"), onClick = { app.ideas.openOnPc(id, m.v); sheet = null }) }
			ListRow("delete_outline", tr("Delete"), iconColor = c.red, onClick = {
				sheet = null
				app.ideas.delete(id)
				onBack()
			})
		}
	}
}

// ── the mockup ──────────────────────────────────────────────────────────────
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MockupScreen(app: App, shell: Shell, id: String, v: Int, onClose: () -> Unit) {
	val c = Theme.colors
	val ideas by app.ideas.ideas.collectAsState()
	val idea = ideas.firstOrNull { it.id == id } ?: return Box(Modifier.fillMaxSize()) { LaunchedEffect(Unit) { onClose() } }
	var shown by rememberSaveable(id) { mutableIntStateOf(if (v > 0) v else idea.mockups.lastOrNull()?.v ?: 0) }
	var revising by remember { mutableStateOf(false) }
	val url = app.ideas.url(id, shown)
	val host = app.ideas.host()
	val bg = c.bg.toArgb()

	Column(Modifier.fillMaxSize().background(c.bg)) {
		Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			RoundIcon("close", size = 36.dp, onClick = onClose)
			Row(
				Modifier.weight(1f).height(34.dp).clip(CircleShape).background(c.surface2).padding(horizontal = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				Glyph("lock_outline", 14f, c.muted)
				Text(url.substringAfter("://"), color = c.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
			RoundIcon("monitor", size = 36.dp) { app.ideas.openOnPc(id, shown) }
		}
		if (idea.mockups.size > 1) ChipRow(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
			for (m in idea.mockups) DotChip("v${m.v}", null, m.v == shown) { shown = m.v }
		}
		AndroidView(
			factory = { context ->
				WebView(context).apply {
					setBackgroundColor(bg)
					settings.javaScriptEnabled = true
					settings.allowFileAccess = false
					settings.allowContentAccess = false
					webViewClient = object : WebViewClient() {
						// the mockup itself only: no link leads anywhere
						override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != host || !request.url.path.orEmpty().startsWith("/api/ideas/")
					}
				}
			},
			update = { view ->
				if (view.tag != url) {
					view.tag = url
					view.loadUrl(url, app.ideas.headers())
				}
			},
			modifier = Modifier.weight(1f).fillMaxWidth(),
		)
		Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Revise"), { revising = true }, Modifier.weight(1f), primary = false, icon = "pencil_outline", enabled = !idea.building)
			Btn(if (idea.todo) tr("Close") else tr("Good"), {
				if (!idea.todo) app.ideas.toTodo(idea)
				onClose()
			}, Modifier.weight(1f), icon = if (idea.todo) "check" else "thumb_up_outline")
		}
	}
	if (revising) ReviseSheet(app, shell, idea) {
		revising = false
	}
}

// ── sheets ──────────────────────────────────────────────────────────────────
@Composable
fun NewIdeaSheet(app: App, shell: Shell, start: IdeaNav.New, defaultCat: String, onClose: () -> Unit, onSaved: (String) -> Unit) {
	val c = Theme.colors
	val cats by app.ideas.cats.collectAsState()
	var title by rememberSaveable { mutableStateOf(start.title) }
	var text by rememberSaveable { mutableStateOf(start.text) }
	var link by rememberSaveable { mutableStateOf(start.link) }
	var cat by rememberSaveable { mutableStateOf(defaultCat) }
	var mockup by rememberSaveable { mutableStateOf(false) }
	fun listen() = shell.speak { said -> if (title.isBlank()) title = said else text = (text.trimEnd() + "\n" + said).trim() }
	LaunchedEffect(Unit) { if (start.voice) listen() }

	Sheet(onClose) {
		Area(title, { title = it }, tr("Idea"), big = true)
		Area(text, { text = it }, tr("Details"), Modifier.padding(top = 8.dp))
		if (link.isNotEmpty()) Row(
			Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface2).padding(8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(c.surface3), contentAlignment = Alignment.Center) { Glyph("link_variant", 18f) }
			Text(link, Modifier.weight(1f), color = c.fg, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Box(Modifier.clip(CircleShape).clickable { link = "" }.padding(4.dp)) { Glyph("close", 18f, c.muted) }
		}
		if (cats.isNotEmpty()) Box(Modifier.padding(top = 14.dp)) { CatChips(cats, cat) { cat = it } }
		Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { mockup = !mockup }.padding(vertical = 6.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) { Glyph("creation", 21f, c.primary) }
			Text(tr("Create mockup"), Modifier.weight(1f), color = c.fg, style = Theme.text(15f, 600))
			KitToggle(mockup, { mockup = it })
		}
		Row(Modifier.padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			RoundIcon("microphone") { listen() }
			Spacer(Modifier.weight(1f))
			Btn(tr("Save"), {
				if (title.isBlank()) return@Btn
				val id = app.ideas.add(title, text, cat, link, mockup)
				onSaved(id)
			}, icon = "check", enabled = title.isNotBlank())
		}
	}
}

@Composable
private fun EditSheet(app: App, idea: Idea, onClose: () -> Unit) {
	var title by rememberSaveable(idea.id) { mutableStateOf(idea.title) }
	var text by rememberSaveable(idea.id) { mutableStateOf(idea.text) }
	Sheet(onClose) {
		Area(title, { title = it }, tr("Idea"), big = true)
		Area(text, { text = it }, tr("Details"), Modifier.padding(top = 8.dp), lines = 6)
		Btn(tr("Save"), {
			if (title.isNotBlank()) app.ideas.edit(idea.id, title, text)
			onClose()
		}, Modifier.padding(top = 16.dp).fillMaxWidth(), enabled = title.isNotBlank())
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviseSheet(app: App, shell: Shell, idea: Idea, onClose: () -> Unit) {
	var note by rememberSaveable(idea.id) { mutableStateOf("") }
	Sheet(onClose) {
		Text(tr("Revise v%d", idea.mockups.lastOrNull()?.v ?: 1), color = Theme.colors.fg, style = Theme.text(18f, 700))
		Area(note, { note = it }, tr("What should change?"), Modifier.padding(top = 12.dp), lines = 4)
		FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			for (hint in listOf("Simpler", "More compact", "Light and dark", "Add a widget")) dev.pshell.lib.ui.KitChip(tr(hint), outline = true) {
				note = (if (note.isBlank()) "" else note.trimEnd().trimEnd('.') + ". ") + tr(hint)
			}
		}
		Row(Modifier.padding(top = 16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			RoundIcon("microphone") { shell.speak { said -> note = (note.trimEnd() + " " + said).trim() } }
			Btn(tr("New version"), {
				app.ideas.requestMockup(idea.id, note)
				onClose()
			}, Modifier.weight(1f), icon = "send", enabled = note.isNotBlank())
		}
	}
}

@Composable
private fun PickCategorySheet(app: App, idea: Idea, onClose: () -> Unit) {
	val cats by app.ideas.cats.collectAsState()
	Sheet(onClose) {
		for (cat in cats + Category("", tr("Inbox"), "", 0)) Row(
			Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { app.ideas.setCat(idea.id, cat.id); onClose() }.padding(horizontal = 10.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Box(Modifier.size(14.dp).clip(CircleShape).background(catColor(cat.color, Theme.colors.muted)))
			Text(cat.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
			if (idea.cat == cat.id) Glyph("check", 20f, Theme.colors.primary)
		}
	}
}

@Composable
private fun CategoriesSheet(app: App, onClose: () -> Unit) {
	val c = Theme.colors
	val cats by app.ideas.cats.collectAsState()
	val ideas by app.ideas.ideas.collectAsState()
	var name by rememberSaveable { mutableStateOf("") }
	var color by rememberSaveable { mutableStateOf(Ideas.PALETTE[cats.size % Ideas.PALETTE.size]) }
	Sheet(onClose) {
		Text(tr("Categories"), Modifier.padding(bottom = 10.dp), color = c.fg, style = Theme.text(18f, 700))
		for (cat in cats) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(14.dp).clip(CircleShape).background(catColor(cat.color, c.muted)))
			Column(Modifier.weight(1f)) {
				Text(cat.name, color = c.fg, style = Theme.text(15f, 600))
				Sub(tr("%d ideas", ideas.count { it.cat == cat.id }))
			}
			RoundIcon("delete_outline", ghost = true, size = 38.dp) { app.ideas.deleteCat(cat.id) }
		}
		Field(name, { name = it }, tr("New category"), Modifier.padding(top = 12.dp))
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			for (one in Ideas.PALETTE) {
				val swatch = catColor(one, c.muted)
				Box(
					Modifier.size(30.dp).clip(CircleShape).then(if (one == color) Modifier.border(2.dp, c.fg, CircleShape) else Modifier)
						.padding(if (one == color) 4.dp else 0.dp).clip(CircleShape).background(swatch).clickable { color = one },
				)
			}
		}
		Btn(tr("Add"), {
			if (name.isNotBlank()) {
				app.ideas.addCat(name, color)
				name = ""
				color = Ideas.PALETTE[(cats.size + 1) % Ideas.PALETTE.size]
			}
		}, Modifier.padding(top = 16.dp).fillMaxWidth(), icon = "plus", enabled = name.isNotBlank())
	}
}
