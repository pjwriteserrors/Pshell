package dev.pshell.words.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Theme
import dev.pshell.words.App
import dev.pshell.words.data.History
import dev.pshell.words.data.Words

/** Mockup screen 1: search, the language and what was looked up lately (here and at the PC). */
@Composable
fun DictionaryScreen(app: App, nav: Nav) {
	val repo = app.repo
	val lang by repo.lang.collectAsState()
	val recent by repo.words.collectAsState()
	val focus = remember { FocusRequester() }
	val keyboard = LocalSoftwareKeyboardController.current
	LaunchedEffect(nav.focusDictionary) {
		if (nav.focusDictionary > 0) {
			runCatching { focus.requestFocus() }
			keyboard?.show()
		}
	}
	Body {
		PageHeader(tr("Dictionary"), actions = listOf(HeaderAction("cog_outline") { nav.push(Page.Settings) }))
		ChipRow(Modifier.padding(bottom = 10.dp)) {
			for ((code, name) in Words.dictionaryLangs) KitChip(tr(name), on = lang == code) { repo.setLang(code) }
		}
		SearchField(nav.query, { nav.query = it }, tr("Look up a word"), focus) {
			if (nav.query.isNotBlank()) {
				keyboard?.hide()
				nav.lookUp(nav.query, lang)
			}
		}
		if (recent.isNotEmpty()) {
			Section(tr("Recent"))
			val now = System.currentTimeMillis()
			// recent words as cards with their first meaning; long press forgets one
			Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
				for (pair in recent.take(30).chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					for (item in pair) WordCard(item.word, item.gloss, History.ago(item.at, now), Modifier.weight(1f),
						onClick = {
							nav.query = item.word
							nav.lookUp(item.word, if (lang == "auto") "auto" else lang)
						}, onLongClick = { repo.forget(item) })
					if (pair.size == 1) Spacer(Modifier.weight(1f))
				}
			}
		}
	}
}

/** a looked-up word: the headword in a serif, its first meaning below */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WordCard(word: String, gloss: String, ago: String, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
	Column(
		modifier.height(112.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(14.dp),
	) {
		Text(word, color = Theme.colors.fg, style = Theme.text(19f, 600).copy(fontFamily = FontFamily.Serif), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (gloss.isNotEmpty()) Text(gloss, Modifier.padding(top = 4.dp).weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f).copy(lineHeight = 17.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
		else Spacer(Modifier.weight(1f))
		if (ago.isNotEmpty()) Text(ago, color = Theme.colors.faint, style = Theme.text(11f), maxLines = 1)
	}
}
