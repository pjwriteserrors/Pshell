package dev.pshell.words.ui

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
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.Label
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
		Head("Dictionary")
		SearchField(nav.query, { nav.query = it }, "Look up a word", focus) {
			if (nav.query.isNotBlank()) {
				keyboard?.hide()
				nav.lookUp(nav.query, lang)
			}
		}
		Opt(Modifier.padding(bottom = 6.dp)) {
			for ((code, name) in Words.dictionaryLangs) Pill(name, on = lang == code) { repo.setLang(code) }
		}
		if (recent.isNotEmpty()) {
			Label("Recent")
			val now = System.currentTimeMillis()
			Card(tight = true) {
				Column {
					for (item in recent.take(30)) {
						HistoryRow("book_open_variant", item.word, item.gloss, History.ago(item.at, now), onClick = {
							nav.query = item.word
							nav.lookUp(item.word, if (lang == "auto") "auto" else lang)
						}, onLongClick = { repo.forget(item) })
					}
				}
			}
		}
	}
}
