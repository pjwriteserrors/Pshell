package dev.pshell.system.ui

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
import dev.pshell.system.App
import dev.pshell.system.Outgoing
import dev.pshell.system.data.Repo
import dev.pshell.system.data.Task

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()

	/** files (or pictures) of the phone, opened at once */
	fun pickFiles(images: Boolean, done: (List<Outgoing>) -> Unit)

	fun openUrl(url: String)

	/** Android's VPN settings: the phone's own tunnel is the WireGuard app's */
	fun vpnSettings()
}

enum class TabId(val label: String, val icon: String) {
	Monitor("Monitor", "chart_line"),
	Tasks("Tasks", "format_list_bulleted"),
	Updates("Updates", "update"),
	Access("Access", "lan"),
	Studio("Studio", "palette_outline"),
}

/** Studio's lists of one kind. */
enum class StudioKind(val title: String, val icon: String) {
	Wallpapers("Wallpapers", "image_outline"),
	Styles("Styles", "brush"),
	Motion("Motion", "animation_play"),
	Cursor("Cursor", "cursor_default_outline"),
	Icons("Icons", "shape_outline"),
}

sealed interface Page {
	data object Plugins : Page
	data object Alarms : Page
	data object Vpn : Page
	data object Connections : Page
	data object Daily : Page
	data object Sounds : Page
	data object SingleSounds : Page
	data class Studio(val kind: StudioKind) : Page
	data class SshFiles(val pc: String, val id: String, val name: String) : Page

	/** the PC's login shell; [query] adds `run=`/`cmd=` */
	data class Terminal(val pc: String, val title: String, val query: String = "") : Page
}

/** A bottom sheet over the screen; one at a time. */
sealed interface Sheet {
	data class Task(val pc: String, val task: dev.pshell.system.data.Task) : Sheet
	data class Choose(val title: String, val choices: List<Choice>) : Sheet
}

/** A line of a [Sheet.Choose]. */
data class Choice(val icon: String, val label: String, val sub: String = "", val danger: Boolean = false, val run: () -> Unit)

class Nav {
	var tab by mutableStateOf(TabId.Monitor)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)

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
	}

	fun choose(title: String, choices: List<Choice>) {
		sheet = Sheet.Choose(title, choices)
	}

	fun task(pc: String, task: Task) {
		sheet = Sheet.Task(pc, task)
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
		Glyph("chart_line", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

/** The PCs' topics while the app is in front, by what is on the screen. */
@Composable
private fun Topics(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val page = nav.pages.lastOrNull()
	val pc = repo.pc(pcs)?.takeIf { it.linked }?.id
	val wantsSystem = page == null && (nav.tab == TabId.Monitor && selected != Repo.SERVER || nav.tab == TabId.Tasks) || page == Page.Alarms
	if (pc != null && wantsSystem) key(pc) {
		LaunchedEffect(pc) { app.core.topic(pc, "system").collect { if (it != null) repo.takeStats(pc, it) } }
	}
	if (pc != null && (page == Page.Sounds || page == Page.SingleSounds)) key(pc) {
		LaunchedEffect(pc) { app.core.topic(pc, "sounds").collect { repo.sounds.value = dev.pshell.system.data.Sounds.of(it) } }
	}
	if (nav.tab == TabId.Updates && page == null) for (one in pcs.filter { it.linked }) key(one.id) {
		LaunchedEffect(one.id) { app.core.topic(one.id, "updates").collect { if (it != null) repo.takeUpdates(one.id, it) } }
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
	Topics(app, nav)
	BackHandler(nav.sheet != null) { nav.sheet = null }
	BackHandler(nav.sheet == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && nav.tab != TabId.Monitor) { nav.go(TabId.Monitor) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize()) {
			Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
				when (page) {
					null -> when (nav.tab) {
						TabId.Monitor -> MonitorScreen(app, nav)
						TabId.Tasks -> TasksScreen(app, nav)
						TabId.Updates -> UpdatesScreen(app, shell, nav)
						TabId.Access -> AccessScreen(app, shell, nav)
						TabId.Studio -> StudioScreen(app, shell, nav)
					}
					Page.Plugins -> PluginsPage(app, nav)
					Page.Alarms -> AlarmsPage(app, nav)
					Page.Vpn -> VpnPage(app, nav)
					Page.Connections -> ConnectionsPage(app, nav)
					Page.Daily -> DailyPage(app, nav)
					Page.Sounds -> SoundsPage(app, nav)
					Page.SingleSounds -> SingleSoundsPage(app, nav)
					is Page.Studio -> StudioListPage(app, nav, page.kind)
					is Page.SshFiles -> SshFilesPage(app, shell, nav, page)
					is Page.Terminal -> TerminalPage(app, nav, page)
				}
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
			}
			if (page !is Page.Terminal) NavBar(nav.tab) { nav.go(it) }
		}
		Sheets(app, nav)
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
