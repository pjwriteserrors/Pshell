package dev.pshell.games.ui

import dev.pshell.lib.ui.tr
import android.content.Intent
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
import dev.pshell.games.App
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Dock
import dev.pshell.lib.ui.DockItem
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun open(url: String)
	fun start(intent: Intent): Boolean
}

enum class TabId(val label: String, val icon: String) {
	Library("Library", "gamepad_variant_outline"),
	Stats("Stats", "chart_bar"),
	Deals("Deals", "tag_outline"),
}

/** A screen over the tabs. */
sealed interface Page {
	data class Game(val key: String) : Page
	data class Party(val key: String) : Page
	data class Guides(val key: String) : Page
	data object Settings : Page
}

/**
 * The play sheet over a game: on [stream] to the phone, else on its PC.
 * A game on more than one PC waits there for its PC to be picked ([chosen]).
 */
data class Play(val key: String, val stream: Boolean, val chosen: Boolean = false)

class Nav {
	var tab by mutableStateOf(TabId.Library)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Play?>(null)

	/** Deals: 0 Free, 1 Wishlist */
	var deal by mutableStateOf(0)

	/** the game whose stop sheet is open */
	var stop by mutableStateOf<String?>(null)

	/** a game to play here as soon as its page is up (the widget's play) */
	var play by mutableStateOf<String?>(null)

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	fun go(tab: TabId) {
		this.tab = tab
		pages.clear()
		sheet = null
		stop = null
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, AppAccent.Games) {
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
		Glyph("gamepad_variant_outline", 48f, Theme.colors.primary)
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
	BackHandler(nav.sheet == null && nav.stop == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.stop == null && nav.pages.isEmpty() && nav.tab != TabId.Library) { nav.go(TabId.Library) }
	val page = nav.pages.lastOrNull()
	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				is Page.Game -> GameScreen(app, shell, nav, page.key)
				is Page.Party -> PartyScreen(app, nav, page.key)
				is Page.Guides -> GuidesScreen(app, shell, nav, page.key)
				Page.Settings -> SettingsScreen(app, nav)
				null -> when (nav.tab) {
					TabId.Library -> LibraryScreen(app, nav)
					TabId.Stats -> StatsScreen(app, nav)
					TabId.Deals -> DealsScreen(app, shell, nav)
				}
			}
			Dock(TabId.entries.map { DockItem(it.icon, tr(it.label)) }, nav.tab.ordinal, { nav.go(TabId.entries[it]) }, Modifier.align(Alignment.BottomCenter), visible = page == null)
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (page == null) DockSpace else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page != null) Box(Modifier.navigationBarsPadding())
	}
	nav.sheet?.let { play -> PlaySheet(app, shell, play, { nav.sheet = it }) { nav.sheet = null } }
	nav.stop?.let { key -> StopSheet(app, key) { nav.stop = null } }
}
