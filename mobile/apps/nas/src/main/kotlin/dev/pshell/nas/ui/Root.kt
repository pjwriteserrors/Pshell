package dev.pshell.nas.ui

import dev.pshell.lib.ui.tr
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import dev.pshell.nas.App
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Photo
import kotlinx.coroutines.launch
import java.io.File

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun pickFiles(done: (List<Uri>) -> Unit)
	fun openWith(file: File)
	fun shareText(text: String)
	fun pip()
	fun ask(permissions: Array<String>, done: (Boolean) -> Unit)
	val inPip: Boolean
}

enum class Tab(val label: String, val icon: String) {
	Photos("Photos", "image_multiple_outline"),
	Activity("Activity", "progress_upload"),
	Storage("Storage", "harddisk"),
}

/** A screen over the tabs. */
sealed interface Page {
	/** a file in its viewer; [among] the files to swipe through (pictures of the folder) */
	data class View(val entry: Entry, val among: List<Entry> = emptyList()) : Page
	data class Photos(val title: String, val photos: List<Photo>) : Page
	data object Dupes : Page
	data object Shares : Page
	data object Trash : Page
	data object Settings : Page
}

/** Where the app is: the tab and the pages over it. */
class Nav {
	var tab by mutableStateOf(Tab.Photos)
	val pages = mutableStateListOf<Page>()

	/** the Photos tab as it was, also while a page covers it */
	internal val photos = PhotosState()

	/** a grid page's scroll position while a photo opened from it is shown */
	private val grids = java.util.IdentityHashMap<Page, LazyGridState>()

	fun gridOf(page: Page): LazyGridState = grids.getOrPut(page) { LazyGridState() }

	fun push(page: Page) {
		pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) grids.remove(pages.removeAt(pages.lastIndex))
	}

	fun go(tab: Tab) {
		this.tab = tab
		pages.clear()
		grids.clear()
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Nas) {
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

/** The base app is missing or not signed in: one button that opens it. */
@Composable
private fun Needs(action: String, onClick: () -> Unit) {
	Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
		Glyph("nas", 48f, Theme.colors.primary)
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
	BackHandler(nav.pages.isEmpty() && nav.tab != Tab.Photos) { nav.go(Tab.Photos) }
	val page = nav.pages.lastOrNull()

	if (page is Page.View) {
		ViewerScreen(app, shell, nav, page)
		return
	}
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding() else Modifier)) {
			when (page) {
				is Page.Photos -> PhotoGridPage(app, nav, page)
				Page.Dupes -> DupesPage(app, nav)
				Page.Shares -> SharesPage(app, shell, nav)
				Page.Trash -> TrashPage(app, nav)
				Page.Settings -> SettingsScreen(app, shell, nav)
				else -> when (nav.tab) {
					Tab.Photos -> PhotosScreen(app, nav)
					Tab.Activity -> ActivityScreen(app, shell, nav)
					Tab.Storage -> StorageScreen(app, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 96.dp else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		dev.pshell.lib.ui.Dock(Tab.entries.map { dev.pshell.lib.ui.DockItem(it.icon, tr(it.label)) }, nav.tab.ordinal, { nav.go(Tab.entries[it]) }, Modifier.align(Alignment.BottomCenter), visible = page == null)
	}
}

/** `.body`: a scrolling column with the mockup's padding, pulled down to refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Body(onRefresh: suspend () -> Unit, bottom: Int = 120, content: @Composable ColumnScope.() -> Unit) {
	var refreshing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		scope.launch {
			runCatching { onRefresh() }
			refreshing = false
		}
	}, Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom.dp)), content = content)
	}
}

/** a tab's head: the kit's page header */
@Composable
fun TabHead(title: String, actions: List<dev.pshell.lib.ui.HeaderAction> = emptyList()) = dev.pshell.lib.ui.PageHeader(title, actions = actions)

/** A page's head: the kit's back header. */
@Composable
fun PageHead(title: String, onBack: () -> Unit, action: dev.pshell.lib.ui.HeaderAction? = null) = dev.pshell.lib.ui.BackHeader(title, onBack, action = action)

/** Open the Files app at a NAS folder (Files is the one browser). */
fun openInFiles(context: android.content.Context, path: String = "/") {
	val intent = context.packageManager.getLaunchIntentForPackage(FILES_APP)?.apply {
		putExtra("location", "nas")
		putExtra("path", path)
		addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
	}
	if (intent != null) context.startActivity(intent)
}

const val FILES_APP = "dev.pshell.files"
