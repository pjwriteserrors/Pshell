package dev.pshell.words

import dev.pshell.lib.ui.tr
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.words.data.Entry
import dev.pshell.words.data.Languages
import dev.pshell.words.data.Lookup
import dev.pshell.words.data.Translation
import dev.pshell.words.data.direction

/**
 * Text selection in any app (mockup screen 5): "Look up" and "Translate"
 * (activity aliases of this one) show the answer in a popup at the bottom,
 * over the app the text was selected in.
 */
class PopupActivity : ComponentActivity() {
	private val app get() = application as App

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
		if (text.isEmpty()) {
			finish()
			return
		}
		val word = isWord(text)
		val startWithMeaning = intent.component?.className?.endsWith(".LookUp") == true && word
		setContent {
			val palette by app.palette.collectAsState()
			// one selection, both answers: a word can switch between its meaning and the translation
			var meaning by remember { mutableStateOf(startWithMeaning) }
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Words) {
				Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { finish() }) {
					Column(
						Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 16.dp).fillMaxWidth()
							.shadow(18.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface)
							.clickable(remember { MutableInteractionSource() }, null) {}.padding(horizontal = 16.dp, vertical = 14.dp),
					) {
						if (word) dev.pshell.lib.ui.Segmented(listOf(tr("Meaning"), tr("Translation")), if (meaning) 0 else 1, { meaning = it == 0 }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
						if (meaning) LookUpCard(text) else TranslateCard(text)
					}
				}
			}
		}
	}

	override fun onStop() {
		super.onStop()
		app.speech.stop()
		if (!isChangingConfigurations) finish()
	}

	private fun openApp(configure: Intent.() -> Unit) {
		startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure))
		finish()
	}

	@Composable
	private fun LookUpCard(word: String) {
		val lookup by produceState<Lookup?>(null) { value = app.repo.lookup(word, "auto") }
		val entry = (lookup as? Lookup.Found)?.entry
		if (lookup == Lookup.None) {
			TranslateCard(word)
			return
		}
		Head("book_open_variant", if (entry != null) tr("Dictionary · %s", Languages.name(entry.lang)) else tr("Dictionary"),
			onSay = entry?.let { { app.speech.say(it.word, it.lang, it.audio) } },
			onOpen = { openApp { putExtra(MainActivity.EXTRA_WORD, entry?.word ?: word).putExtra(MainActivity.EXTRA_LANG, entry?.lang ?: "auto") } })
		Big(entry?.word ?: word)
		when (val state = lookup) {
			null -> Waiting()
			is Lookup.Failed -> Line(state.message)
			is Lookup.Found -> Found(state.entry)
			Lookup.None -> {}
		}
	}

	@Composable
	private fun Found(entry: Entry) {
		if (entry.short.isNotEmpty()) Line(entry.short)
		if (entry.gloss.isNotEmpty()) Line(entry.gloss, lines = 3)
		val other by produceState<Pair<String, List<String>>?>(null, entry) { value = app.repo.alternatives(entry) }
		other?.let { (target, words) -> Line("${Languages.label(target)}: ${words.joinToString(", ")}", strong = true) }
	}

	@Composable
	private fun TranslateCard(text: String) {
		val done by produceState<Result<Translation?>?>(null, text) {
			value = runCatching { app.repo.translate(text, "auto", app.repo.target.value) }
			value?.getOrNull()?.let(app.repo::remember)
		}
		val translation = done?.getOrNull()
		Head("translate", if (translation != null) tr("Translate · %s", direction(translation.source, translation.target)) else tr("Translate"),
			onSay = translation?.let { { app.speech.say(it.text, it.target) } },
			onOpen = { openApp { putExtra(MainActivity.EXTRA_TEXT, text) } })
		when {
			done == null -> {
				Big(text, lines = 3)
				Waiting()
			}
			translation == null -> {
				Big(text, lines = 3)
				Line(tr("Translation failed"))
			}
			else -> {
				Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth()) {
					Big(translation.text, lines = 12)
					Line(text, lines = 3)
				}
			}
		}
	}

	/** `.pop .h`: what it is, say it, open it in the app */
	@Composable
	private fun Head(icon: String, title: String, onSay: (() -> Unit)?, onOpen: () -> Unit) {
		Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph(icon, 14f, Theme.colors.muted)
			Text(title, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			Spacer(Modifier.weight(1f))
			if (onSay != null) Box(Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).clickable(onClick = onSay), contentAlignment = Alignment.Center) {
				Glyph("volume_high", 18f)
			}
			Box(Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).clickable(onClick = onOpen), contentAlignment = Alignment.Center) {
				Glyph("open_in_new", 18f)
			}
		}
	}

	@Composable
	private fun Big(text: String, lines: Int = 2) {
		Text(text, color = Theme.colors.fg, style = Theme.text(20f, 700), maxLines = lines, overflow = TextOverflow.Ellipsis)
	}

	@Composable
	private fun Line(text: String, lines: Int = 2, strong: Boolean = false) {
		Text(text, Modifier.padding(top = 4.dp), color = if (strong) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13.5f), maxLines = lines, overflow = TextOverflow.Ellipsis)
	}

	@Composable
	private fun Waiting() {
		CircularProgressIndicator(Modifier.padding(top = 8.dp).size(18.dp), color = Theme.colors.primary, strokeWidth = 2.dp)
	}

	companion object {
		/** a word or two: looked up; more: translated */
		fun isWord(text: String) = text.length <= 48 && text.split(Regex("\\s+")).size <= 3
	}
}
