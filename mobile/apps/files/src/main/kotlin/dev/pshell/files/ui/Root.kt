package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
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
	fun shareText(text: String)

	/** a file the phone has (a content URI) */
	fun openUri(uri: String, name: String)

	fun openUrl(url: String)
	fun copy(text: String)

	/** another pshell app (the NAS app) */
	fun openApp(pkg: String)
}

enum class TabId(val label: String, val icon: String) {
	Files("Files", "folder_outline"),
	Transfers("Transfers", "swap_horizontal"),
	Shelves("Shelves", "tray_full"),
}

sealed interface Page {
	val pc: String

	data class Folder(override val pc: String, val path: String) : Page
	data class Tagged(override val pc: String, val tag: Tag) : Page
	data class Collected(override val pc: String, val collection: Collection) : Page
	data class Found(override val pc: String, val path: String, val query: String) : Page
	data class View(override val pc: String, val entry: Entry, val among: List<Entry>) : Page
	data object Settings : Page { override val pc = "" }
	data object Offline : Page { override val pc = "" }
}

/** A bottom sheet over the screen; one at a time. */
sealed interface Sheet {
	data class File(val pc: String, val entry: Entry) : Sheet
	data class Choose(val title: String, val choices: List<Choice>) : Sheet
}

/** A transfer's label ("3 files", "12 photos" are stored in English) as shown. */
fun labelName(label: String): String {
	val m = Regex("(\\d+) (files|photos)").matchEntire(label) ?: return label
	val n = m.groupValues[1].toInt()
	return if (m.groupValues[2] == "files") trn(n, "%d file", "%d files") else trn(n, "%d photo", "%d photos")
}

/** A phone-side name ("Phone" is the stored one) as shown. */
fun placeName(name: String): String = when (name) {
	"Phone" -> tr("Phone")
	"Shelf" -> tr("Shelf")
	else -> name
}

/** A line of a [Sheet.Choose]. */
data class Choice(val icon: String, val label: String, val sub: String = "", val color: String = "", val run: () -> Unit)

/** The Transfers tab's filter chips. */
enum class TransferFilter(val label: String) { All("All"), Downloads("Downloads"), Torrents("Torrents"), Devices("Devices") }

/** A question before something that cannot be undone. */
data class Confirm(val title: String, val confirm: String, val run: () -> Unit)

class Nav {
	var tab by mutableStateOf(TabId.Files)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)
	var transfers by mutableStateOf(TransferFilter.All)
	var confirm by mutableStateOf<Confirm?>(null)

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
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Files) {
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
	val transferPc by repo.transferPc.collectAsState()
	val pc = Repo.choose(if (selected == Repo.PHONE || selected == Repo.NAS) "" else selected, pcs)?.takeIf { it.linked }?.id
	if (pc != null) key(pc) {
		if (nav.tab == TabId.Files && selected != Repo.PHONE && selected != Repo.NAS) LaunchedEffect(pc) { app.core.topic(pc, "library").collect { repo.library.value = Library.of(it) } }
		if (nav.tab == TabId.Shelves || nav.tab == TabId.Files) LaunchedEffect(pc) { app.core.topic(pc, "shelves").collect { if (it != null) repo.takeShelves(it) } }
	}
	val tpc = Repo.choose(transferPc, pcs)?.takeIf { it.linked }?.id
	if (tpc != null && nav.tab == TabId.Transfers) key(tpc) {
		LaunchedEffect(tpc) { app.core.topic(tpc, "downloads").collect { json -> repo.takeDownloads(json); repo.widgetDownloads(repo.downloads.value) } }
		LaunchedEffect(tpc) { app.core.topic(tpc, "torrents").collect { repo.torrents.value = Torrents.of(it) } }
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
	BackHandler(nav.sheet == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && magnet != null) { repo.magnet.value = null }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && magnet == null && nav.tab != TabId.Files) { nav.go(TabId.Files) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize()) {
			Box(Modifier.fillMaxSize().then(if (page is Page.View) Modifier else Modifier.statusBarsPadding()).then(if (page != null && page !is Page.View) Modifier.navigationBarsPadding() else Modifier)) {
				when (page) {
					is Page.View -> ViewerScreen(app, shell, nav, page)
					Page.Settings -> SettingsScreen(app, nav)
					Page.Offline -> OfflineScreen(app, nav)
					null -> when (nav.tab) {
						TabId.Files -> FilesScreen(app, shell, nav)
						TabId.Transfers -> TransfersScreen(app, shell, nav)
						TabId.Shelves -> ShelvesScreen(app, shell, nav)
					}
					else -> FolderScreen(app, shell, nav, page)
				}
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 96.dp else 8.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
			}
			dev.pshell.lib.ui.Dock(TabId.entries.map { dev.pshell.lib.ui.DockItem(it.icon, tr(it.label)) }, nav.tab.ordinal, { nav.go(TabId.entries[it]) }, Modifier.align(Alignment.BottomCenter), visible = page == null)
		}
		Sheets(app, shell, nav)
		nav.ask?.let { asking -> AskText(asking) { nav.ask = null } }
		nav.confirm?.let { c -> dev.pshell.lib.ui.ConfirmSheet(c.title, c.confirm, onConfirm = { nav.confirm = null; c.run() }, onDismiss = { nav.confirm = null }) }
	}
}
