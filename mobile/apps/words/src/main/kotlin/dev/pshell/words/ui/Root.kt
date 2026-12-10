package dev.pshell.words.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.words.App

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun open(url: String)

	/** the system's speech input in [lang] ("auto": the phone's); the words come to [onText] */
	fun listen(lang: String, onText: (String) -> Unit)
	fun copy(text: String)
}

enum class TabId(val label: String, val icon: String) {
	Dictionary("Dictionary", "book_open_variant"),
	Translate("Translate", "translate"),
	Convert("Convert", "swap_horizontal"),
}

/** A screen over the tabs. */
sealed interface Page {
	data class Entry(val word: String, val lang: String) : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Dictionary)
	val pages = mutableStateListOf<Page>()

	/** what is typed in the dictionary's field and the translator's */
	var query by mutableStateOf("")
	var text by mutableStateOf("")

	/** what is typed into the converter */
	var convert by mutableStateOf("")

	/** bumped to bring the keyboard to that field (a widget, "open in app") */
	var focusDictionary by mutableIntStateOf(0)
	var focusTranslate by mutableIntStateOf(0)

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	fun go(tab: TabId) {
		this.tab = tab
		pages.clear()
	}

	fun lookUp(word: String, lang: String) {
		tab = TabId.Dictionary
		pages.clear()
		push(Page.Entry(word.trim(), lang))
	}

	fun translate(value: String) {
		pages.clear()
		tab = TabId.Translate
		text = value
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette) {
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) { Main(app, shell, nav) }
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val snackbar = remember { SnackbarHostState() }
	val message by repo.message.collectAsState()
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		repo.message.value = null
		snackbar.showSnackbar(text)
	}
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Dictionary) { nav.go(TabId.Dictionary) }
	val page = nav.pages.lastOrNull()
	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				is Page.Entry -> EntryScreen(app, shell, nav, page)
				null -> when (nav.tab) {
					TabId.Dictionary -> DictionaryScreen(app, nav)
					TabId.Translate -> TranslateScreen(app, shell, nav)
					TabId.Convert -> ConvertScreen(app, shell, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page == null) NavBar(nav.tab) { nav.go(it) }
		else Box(Modifier.navigationBarsPadding().imePadding())
	}
}

/** `.nav` */
@Composable
private fun NavBar(selected: TabId, onSelect: (TabId) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.surface).navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().height(74.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
			for (tab in TabId.entries) {
				val on = tab == selected
				Column(
					Modifier.width(90.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
					horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
				) {
					Box(Modifier.size(56.dp, 30.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface), contentAlignment = Alignment.Center) {
						Glyph(tab.icon, 21f, if (on) Theme.colors.primary else Theme.colors.muted)
					}
					Text(tab.label, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(11.5f, if (on) 600 else 400))
				}
			}
		}
	}
}
