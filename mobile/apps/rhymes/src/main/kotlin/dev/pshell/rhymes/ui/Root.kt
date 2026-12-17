package dev.pshell.rhymes.ui

import dev.pshell.lib.ui.tr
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.rhymes.App

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun askMicrophone(then: () -> Unit)
	fun share(text: String)
}

enum class TabId(val label: String, val icon: String) {
	Songs("Songs", "feather"),
	Daily("Daily", "calendar_today"),
}

/** The tabs of a song's screen. */
enum class SongTab(val label: String) { Sheet("Sheet"), Takes("Takes"), Rap("Rap"), Versions("Versions") }

/** A screen over the tabs; all of a song's tabs share the cursor's line ([Session]). */
sealed interface Page {
	data class Song(val song: String) : Page
	data class Timing(val song: String) : Page
	data object Settings : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Songs)
	val pages = mutableStateListOf<Page>()
	/** the tab of the open song */
	var songTab by mutableStateOf(SongTab.Sheet)
	/** Songs' chip: 0 all, 1 songs, 2 ideas */
	var chip by mutableStateOf(0)

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	/** A song's sheet with nothing else over the tabs. */
	fun open(song: String, tab: SongTab = SongTab.Sheet) {
		pages.clear()
		songTab = tab
		pages += Page.Song(song)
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
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Rhymes) {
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
		Glyph("format_quote_open", 48f, Theme.colors.primary)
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
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Songs) { nav.go(TabId.Songs) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		when (page) {
			is Page.Song -> SongScreen(app, shell, nav, page.song)
			else -> Box(Modifier.fillMaxSize()) {
				Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding() else Modifier)) {
					when (page) {
						is Page.Timing -> TimingScreen(app, nav, page.song)
						Page.Settings -> RhymesSettings(app, nav)
						else -> when (nav.tab) {
							TabId.Songs -> SongsScreen(app, nav)
							TabId.Daily -> DailyScreen(app, nav)
						}
					}
				}
				dev.pshell.lib.ui.Dock(TabId.entries.map { dev.pshell.lib.ui.DockItem(it.icon, tr(it.label)) }, nav.tab.ordinal, { nav.go(TabId.entries[it]) }, Modifier.align(Alignment.BottomCenter), visible = page == null)
			}
		}
		SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 96.dp else 12.dp)) {
			Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
		}
	}
}
