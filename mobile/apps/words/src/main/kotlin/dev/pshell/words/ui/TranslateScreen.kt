package dev.pshell.words.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.words.App
import dev.pshell.words.data.History
import dev.pshell.words.data.Languages
import dev.pshell.words.data.Translation
import kotlinx.coroutines.delay

/** Mockup screens 3 and 4: translate while typing, the languages, what was translated lately. */
@Composable
fun TranslateScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val source by repo.source.collectAsState()
	val target by repo.target.collectAsState()
	val recent by repo.translations.collectAsState()
	var result by remember { mutableStateOf<Translation?>(null) }
	var failed by remember { mutableStateOf(false) }
	var busy by remember { mutableStateOf(false) }
	// "from", "to" or none
	var picking by rememberSaveable { mutableStateOf("") }
	val focus = remember { FocusRequester() }
	val keyboard = LocalSoftwareKeyboardController.current
	LaunchedEffect(nav.focusTranslate) {
		if (nav.focusTranslate > 0) {
			runCatching { focus.requestFocus() }
			keyboard?.show()
		}
	}
	// while typing: the last text within 450 ms; what stays 2.5 s goes into the history
	LaunchedEffect(nav.text, source, target) {
		val text = nav.text
		if (text.isBlank()) {
			result = null
			failed = false
			busy = false
			return@LaunchedEffect
		}
		busy = true
		delay(450)
		val done = repo.translate(text, source, target)
		busy = false
		failed = done == null
		result = done
		if (done != null) {
			delay(2500)
			repo.remember(done)
		}
	}
	val current = result?.takeIf { it.input == nav.text.trim() }
	val detected = result?.source.orEmpty()
	Box {
		Body {
			dev.pshell.lib.ui.LargeTitle("Translate", Modifier.padding(bottom = 10.dp))
			// `.langs`
			Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				LangButton(if (source == "auto") detected.takeIf { it.isNotEmpty() }?.let(Languages::name) ?: "Auto" else Languages.name(source), Modifier.weight(1f)) { picking = "from" }
				Box(Modifier.size(40.dp).clip(CircleShape).background(Theme.colors.surface).clickable {
					val done = result ?: return@clickable
					val from = if (source == "auto") done.source else source
					repo.setSource(done.target)
					repo.setTarget(from.ifEmpty { "auto" })
					nav.text = done.text
				}, contentAlignment = Alignment.Center) { Glyph("swap_horizontal", 19f) }
				LangButton(if (target == "auto") result?.target?.let(Languages::name) ?: "Auto" else Languages.name(target), Modifier.weight(1f)) { picking = "to" }
			}
			// `.pane`: the text
			Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(horizontal = 16.dp, vertical = 14.dp)) {
				Box(Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
					BasicTextField(
						nav.text, { nav.text = it }, Modifier.fillMaxWidth().focusRequester(focus),
						textStyle = Theme.text(18f).copy(color = Theme.colors.fg, lineHeight = 25.sp), cursorBrush = SolidColor(Theme.colors.primary),
					)
				}
				Row(Modifier.padding(top = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(if (source == "auto" && detected.isNotEmpty() && current != null) "Detected: ${Languages.name(detected)}" else "", color = Theme.colors.muted, style = Theme.text(12f))
					Spacer(Modifier.weight(1f))
					FootButton("microphone_outline") { shell.listen(source) { heard -> nav.text = heard } }
					FootButton("close") { nav.text = "" }
				}
			}
			// `.pane.out`: the translation
			if (nav.text.isNotBlank()) {
				val shown = result
				Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.primarySoft).padding(horizontal = 16.dp, vertical = 14.dp)) {
					Text(
						when {
							shown != null -> shown.text
							failed -> "Translation failed"
							else -> ""
						},
						Modifier.fillMaxWidth().heightIn(min = 60.dp),
						color = when {
							failed && shown == null -> Theme.colors.red
							busy || current == null -> Theme.colors.muted
							else -> Theme.colors.fg
						},
						style = Theme.text(18f, 600).copy(lineHeight = 25.sp),
					)
					Row(Modifier.padding(top = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Text(shown?.provider.orEmpty(), color = Theme.colors.muted, style = Theme.text(12f))
						Spacer(Modifier.weight(1f))
						val dark = Color.Black.copy(alpha = 0.18f)
						FootButton("volume_high", dark) { shown?.let { app.speech.say(it.text, it.target) } }
						FootButton("content_copy", dark) { shown?.let { shell.copy(it.text) } }
					}
				}
			}
			if (recent.isNotEmpty()) {
				dev.pshell.lib.ui.Section("Recent")
				val now = System.currentTimeMillis()
				Card(tight = true) {
					Column {
						for (item in recent.take(30)) {
							val way = if (item.source.isEmpty()) Languages.label(item.target) else "${Languages.label(item.source)} → ${Languages.label(item.target)}"
							HistoryRow("translate", item.text, "$way · ${item.result}", History.ago(item.at, now), onClick = { nav.text = item.text }, onLongClick = { repo.forget(item) })
						}
					}
				}
			}
		}
		if (picking.isNotEmpty()) {
			val from = picking == "from"
			Sheet({ picking = "" }) {
				Text(if (from) "Translate from" else "Translate to", Modifier.padding(bottom = 12.dp), color = Theme.colors.fg, style = Theme.text(16f, 700))
				val selected = if (from) source else target
				Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
					for (row in Languages.all.chunked(2)) {
						Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
							for (language in row) GridChoice(language.name, language.code == selected, Modifier.weight(1f)) {
								if (from) repo.setSource(language.code) else repo.setTarget(language.code)
								picking = ""
							}
							if (row.size == 1) Spacer(Modifier.weight(1f))
						}
					}
				}
			}
		}
	}
}

/** `.langs .l`: a language and its chevron */
@Composable
private fun LangButton(text: String, modifier: Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(44.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
	) {
		Text(text, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1)
		Glyph("chevron_down", 16f, Theme.colors.muted)
	}
}
