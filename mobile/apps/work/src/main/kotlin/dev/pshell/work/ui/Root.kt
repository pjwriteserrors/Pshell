package dev.pshell.work.ui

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
import androidx.compose.runtime.key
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
import dev.pshell.work.App

interface Shell {
	fun openCore()
	fun askQuiet()
	fun askUsage()
}

enum class TabId(val label: String, val icon: String) {
	Track("Track", "timer_outline"),
	Days("Days", "calendar_today"),
	Todos("Todos", "format_list_checks"),
	Agents("Agents", "robot_outline"),
}

sealed interface Page {
	data object Start : Page
	data class Day(val day: String) : Page
	data object Focus : Page
	data class Note(val id: String) : Page
	data class Reader(val read: dev.pshell.work.data.ReadText) : Page

	/** an agent's transcript; [agent] as it was when opened */
	data class Agent(val agent: dev.pshell.work.data.Agent) : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Track)
	val pages = mutableStateListOf<Page>()
	/** the "Read fast" sheet, over whatever is shown */
	var offer by mutableStateOf<dev.pshell.work.data.ReadText?>(null)
	/** a chip of the Todos tab to show next (Notes, Reading) */
	var todosView by mutableStateOf("")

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
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette) {
		val status by app.core.status.collectAsState()
		val account by app.core.account.collectAsState()
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			when {
				status == CoreConnection.Status.Missing -> Needs("Install netcore", shell::openCore)
				status == CoreConnection.Status.Denied -> Needs("Open netcore", shell::openCore)
				status == CoreConnection.Status.Connected && account == null -> Needs("Sign in with netcore", shell::openCore)
				else -> Main(app, shell, nav)
			}
		}
	}
}

@Composable
private fun Needs(action: String, onClick: () -> Unit) {
	Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
		Glyph("briefcase_outline", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

/** The PCs' topics while the app is in front: agents of every linked PC, breaks and the guess of the first. */
@Composable
private fun Topics(app: App) {
	val pcs by app.core.pcs.collectAsState()
	val linked = pcs.filter { it.linked }
	for (pc in linked) key(pc.id) {
		LaunchedEffect(pc.id) {
			app.core.topic(pc.id, "agents").collect { if (it == null) app.repo.dropAgents(pc.id) else app.repo.takeAgents(pc.id, pc.name, it) }
		}
	}
	val first = linked.firstOrNull()?.id
	if (first != null) key(first) {
		LaunchedEffect(first) { app.core.topic(first, "breaks").collect { app.repo.takeBreaks(it) } }
		LaunchedEffect(first) { app.core.topic(first, "timer").collect { if (it != null) app.repo.takeGuess(it) } }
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
	Topics(app)
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Track) { nav.go(TabId.Track) }
	val page = nav.pages.lastOrNull()
	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				Page.Start -> StartScreen(app, nav)
				is Page.Day -> DayScreen(app, nav, page.day)
				Page.Focus -> FocusScreen(app, shell, nav)
				is Page.Note -> NoteScreen(app, nav, page.id)
				is Page.Reader -> ReaderScreen(app, nav, page.read)
				is Page.Agent -> TranscriptScreen(app, nav, page.agent)
				null -> when (nav.tab) {
					TabId.Track -> TrackScreen(app, nav)
					TabId.Days -> DaysScreen(app, shell, nav)
					TabId.Todos -> TodosScreen(app, nav)
					TabId.Agents -> AgentsScreen(app, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page == null) NavBar(nav.tab) { nav.go(it) }
		else Box(Modifier.navigationBarsPadding())
	}
	nav.offer?.let { ReadSheet(app, nav, it) }
}

/** `.nav` */
@Composable
private fun NavBar(selected: TabId, onSelect: (TabId) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.surface).navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().height(74.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
			for (tab in TabId.entries) {
				val on = tab == selected
				Column(
					Modifier.width(70.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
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
