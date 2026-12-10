package dev.pshell.files.ui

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
import dev.pshell.files.App
import dev.pshell.files.data.Collection
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Library
import dev.pshell.files.data.Outgoing
import dev.pshell.files.data.Repo
import dev.pshell.files.data.Tag
import dev.pshell.files.data.Torrents
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import java.io.File

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()

	/** files of the phone, opened at once (their grant lasts only so long) */
	fun pickFiles(done: (List<Outgoing>) -> Unit)

	/** a copy of a PC's file in another app */
	fun openFile(file: File, name: String)

	fun share(file: File, name: String)

	/** a file the phone has (a content URI) */
	fun openUri(uri: String, name: String)

	fun openUrl(url: String)
	fun copy(text: String)

	/** another pshell app (the NAS app) */
	fun openApp(pkg: String)
}

enum class TabId(val label: String, val icon: String) {
	Files("Files", "folder_outline"),
	Downloads("Downloads", "download_outline"),
	Shelves("Shelves", "tray_full"),
	Transfers("Transfers", "swap_horizontal"),
}

sealed interface Page {
	val pc: String

	data class Folder(override val pc: String, val path: String) : Page
	data class Tagged(override val pc: String, val tag: Tag) : Page
	data class Collected(override val pc: String, val collection: Collection) : Page
	data class Found(override val pc: String, val path: String, val query: String) : Page
	data class View(override val pc: String, val entry: Entry, val among: List<Entry>) : Page
}

/** A bottom sheet over the screen; one at a time. */
sealed interface Sheet {
	data class File(val pc: String, val entry: Entry) : Sheet
	data class Choose(val title: String, val choices: List<Choice>) : Sheet
}

/** A line of a [Sheet.Choose]. */
data class Choice(val icon: String, val label: String, val sub: String = "", val color: String = "", val run: () -> Unit)

/** The Downloads tab's three lists. */
enum class DownloadsView { Browser, Torrents, Phone }

class Nav {
	var tab by mutableStateOf(TabId.Files)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)
	var downloads by mutableStateOf(DownloadsView.Browser)

	/** a dialog that asks for a text: (title, start, confirm, done) */
	var ask by mutableStateOf<Asking?>(null)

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
}

data class Asking(val title: String, val start: String, val confirm: String, val placeholder: String = "", val done: (String) -> Unit)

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
		Glyph("folder_outline", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

/** The PC's topics while the app is in front, by what is on the screen. */
@Composable
private fun Topics(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val pc = Repo.choose(if (selected == Repo.PHONE) "" else selected, pcs)?.takeIf { it.linked }?.id
	if (pc != null) key(pc) {
		if (nav.tab == TabId.Files && selected != Repo.PHONE) LaunchedEffect(pc) { app.core.topic(pc, "library").collect { repo.library.value = Library.of(it) } }
		if (nav.tab == TabId.Downloads) {
			LaunchedEffect(pc) { app.core.topic(pc, "downloads").collect { json -> repo.takeDownloads(json); repo.widgetDownloads(repo.downloads.value) } }
			LaunchedEffect(pc) { app.core.topic(pc, "torrents").collect { repo.torrents.value = Torrents.of(it) } }
		}
		if (nav.tab == TabId.Shelves || nav.tab == TabId.Files) LaunchedEffect(pc) { app.core.topic(pc, "shelves").collect { if (it != null) repo.takeShelves(it) } }
	}
	if (nav.tab == TabId.Transfers) for (one in pcs.filter { it.linked }) key(one.id) {
		LaunchedEffect(one.id) { app.core.topic(one.id, "pcs").collect { repo.takePcs(one.id, it) } }
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val snackbar = remember { SnackbarHostState() }
	val message by repo.message.collectAsState()
	val magnet by repo.magnet.collectAsState()
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		repo.message.value = null
		snackbar.showSnackbar(text)
	}
	Topics(app, nav)
	BackHandler(nav.sheet != null) { nav.sheet = null }
	BackHandler(nav.sheet == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && magnet != null) { repo.magnet.value = null }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && magnet == null && nav.tab != TabId.Files) { nav.go(TabId.Files) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize()) {
			Box(Modifier.weight(1f).fillMaxWidth().then(if (page is Page.View) Modifier else Modifier.statusBarsPadding())) {
				when (page) {
					is Page.View -> ViewerScreen(app, shell, nav, page)
					null -> when (nav.tab) {
						TabId.Files -> FilesScreen(app, shell, nav)
						TabId.Downloads -> DownloadsScreen(app, shell, nav)
						TabId.Shelves -> ShelvesScreen(app, shell, nav)
						TabId.Transfers -> TransfersScreen(app, shell, nav)
					}
					else -> FolderScreen(app, shell, nav, page)
				}
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
			}
			if (page !is Page.View) NavBar(nav.tab) { nav.go(it) }
		}
		Sheets(app, shell, nav)
		nav.ask?.let { asking -> AskText(asking) { nav.ask = null } }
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
					Modifier.width(78.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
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
