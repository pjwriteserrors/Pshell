package dev.pshell.streams.ui

import dev.pshell.lib.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Dock
import dev.pshell.lib.ui.DockItem
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.streams.App

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun pip()
	fun share(text: String)
	val inPip: Boolean
}

enum class TabId(val icon: String) {
	Tonight("television_play"),
	Explore("compass_outline"),
	Library("bookshelf");

	val label: String get() = when (this) {
		Tonight -> tr("Tonight")
		Explore -> tr("Explore")
		Library -> tr("Library")
	}
}

/** A screen over the tabs. */
sealed interface Page {
	data class Show(val series: String) : Page
	data class Workshop(val series: String) : Page
	data object Search : Page
	data object Inbox : Page
	data object Settings : Page
	/** a video (from [at] seconds, else where it was left) or a channel live */
	data class Play(val video: String = "", val source: String = "", val at: Double? = null) : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Tonight)
	/** Tonight's segment: the week's plan instead of tonight */
	var week by mutableStateOf(false)
	/** Library's chip: channels instead of series */
	var channels by mutableStateOf(false)
	val pages = mutableStateListOf<Page>()

	fun push(page: Page) {
		// one player at a time
		if (page is Page.Play) pages.removeAll { it is Page.Play }
		pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	fun go(tab: TabId) {
		this.tab = tab
		pages.clear()
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, AppAccent.Streams) {
		val status by app.core.status.collectAsState()
		val account by app.core.account.collectAsState()
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			when {
				status == CoreConnection.Status.Missing -> Needs(tr("Install netcore"), shell::openCore)
				status == CoreConnection.Status.Denied -> Needs(tr("Open netcore"), shell::openCore)
				status == CoreConnection.Status.Connected && account == null -> Needs(tr("Sign in with netcore"), shell::openCore)
				else -> Main(app, shell, nav)
			}
		}
	}
}

@Composable
private fun Needs(action: String, onClick: () -> Unit) {
	Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
		Glyph("television_play", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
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
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Tonight) { nav.go(TabId.Tonight) }
	val page = nav.pages.lastOrNull()
	if (page is Page.Play) {
		PlayerScreen(app, shell, nav, page)
		return
	}
	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				is Page.Show -> SeriesPage(app, nav, page.series)
				is Page.Workshop -> WorkshopPage(app, nav, page.series)
				Page.Search -> SearchPage(app, nav)
				Page.Inbox -> InboxPage(app, nav)
				Page.Settings -> StreamsSettings(app, nav)
				else -> when (nav.tab) {
					TabId.Tonight -> TonightScreen(app, nav)
					TabId.Explore -> ExploreScreen(app, nav)
					TabId.Library -> LibraryScreen(app, nav)
				}
			}
			Dock(TabId.entries.map { DockItem(it.icon, it.label) }, nav.tab.ordinal, { nav.go(TabId.entries[it]) }, Modifier.align(Alignment.BottomCenter), visible = page == null)
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (page == null) DockSpace else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page != null) Box(Modifier.navigationBarsPadding())
	}
}
