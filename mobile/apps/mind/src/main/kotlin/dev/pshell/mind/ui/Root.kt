package dev.pshell.mind.ui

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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.KeyState
import dev.pshell.mind.data.Slot
import java.time.LocalDate

/** What the screens ask of the activity. */
interface Shell {
	/** the fingerprint or the phone's PIN */
	fun authenticate(title: String, done: (Boolean) -> Unit)
	fun microphone(done: (Boolean) -> Unit)
	fun openCore()
}

enum class TabId(val label: String, val icon: String) {
	Today("Today", "emoticon_outline"),
	Journal("Journal", "book_open_page_variant"),
	Insights("Insights", "chart_timeline_variant"),
}

/** The one editor's types (the chips on top of a new one). */
enum class Kind(val label: String, val icon: String) {
	Journal("Journal", "pencil_outline"),
	Gratitude("Gratitude", "flower_outline"),
	Thought("Thought", "brain"),
	Voice("Voice", "microphone_outline"),
	Note("Note", "note_text_outline"),
}

/** A screen over the tabs. */
sealed interface Page {
	data class CheckIn(val slot: Slot? = null) : Page
	/** a new entry of [kind] ([id] null) or one to change */
	data class Editor(val kind: Kind, val id: String? = null) : Page
	data class Day(val date: LocalDate) : Page
	data class Pattern(val key: String, val days: Int) : Page
	data object Settings : Page
	data object Sources : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Today)
	val pages = mutableStateListOf<Page>()

	/** opened from the reminder or the widget: the check-in comes right after the unlock */
	var checkInAfterUnlock by mutableStateOf(false)

	/** a page a widget asked for, opened right after the unlock */
	var afterUnlock by mutableStateOf<Page?>(null)

	/** the headache sheet: a new one ([HeadacheEdit.entry] null) or one to change */
	var headache by mutableStateOf<HeadacheEdit?>(null)

	/** the Journal's chip (All, Check-ins, Entries, Notes, Headaches); another app's link may set it */
	var journalFilter by mutableStateOf("All")

	/** the headache sheet right after the unlock (Health's headache widget) */
	var headacheAfterUnlock by mutableStateOf(false)

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	/** instead of the page on top (a sheet's choice, Year ↔ Patterns) */
	fun replace(page: Page) {
		pop()
		push(page)
	}

	fun go(tab: TabId) {
		this.tab = tab
		pages.clear()
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Mind) {
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			val state by app.repo.state.collectAsState()
			val snackbar = remember { SnackbarHostState() }
			val message by app.repo.message.collectAsState()
			LaunchedEffect(message) {
				val text = message ?: return@LaunchedEffect
				app.repo.message.value = null
				snackbar.showSnackbar(text)
			}
			when (state) {
				KeyState.NoKey -> SetupScreen(app, shell)
				KeyState.Locked -> LockScreen(app, shell)
				KeyState.Open -> {
					LaunchedEffect(nav.checkInAfterUnlock, nav.afterUnlock, nav.headacheAfterUnlock) {
						if (nav.headacheAfterUnlock) {
							nav.headacheAfterUnlock = false
							nav.go(TabId.Today)
							nav.headache = HeadacheEdit(null)
						}
						if (nav.checkInAfterUnlock) {
							nav.checkInAfterUnlock = false
							nav.go(TabId.Today)
							nav.push(Page.CheckIn())
						}
						nav.afterUnlock?.let { page ->
							nav.afterUnlock = null
							nav.go(TabId.Today)
							nav.push(page)
						}
					}
					Main(app, shell, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Today) { nav.go(TabId.Today) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding().imePadding() else Modifier)) {
			when (page) {
				is Page.CheckIn -> CheckInScreen(app, nav, page)
				is Page.Editor -> androidx.compose.runtime.key(page) { EditorScreen(app, shell, nav, page) }
				is Page.Day -> DayScreen(app, nav, page)
				is Page.Pattern -> PatternScreen(app, nav, page)
				Page.Settings -> SettingsScreen(app, shell, nav)
				Page.Sources -> SourcesScreen(app, nav)
				null -> when (nav.tab) {
					TabId.Today -> TodayScreen(app, nav)
					TabId.Journal -> JournalScreen(app, nav)
					TabId.Insights -> InsightsScreen(app, nav)
				}
			}
		}
		dev.pshell.lib.ui.Dock(
			TabId.entries.map { dev.pshell.lib.ui.DockItem(it.icon, tr(it.label)) }, TabId.entries.indexOf(nav.tab), { nav.go(TabId.entries[it]) },
			Modifier.align(Alignment.BottomCenter), visible = page == null,
		)
		nav.headache?.let { HeadacheSheet(app, nav, it.entry) }
	}
}
