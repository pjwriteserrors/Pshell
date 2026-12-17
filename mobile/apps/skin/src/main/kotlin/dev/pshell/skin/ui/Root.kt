package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.skin.App
import dev.pshell.skin.data.Slot

/** What the screens ask of the activity. */
interface Shell {
	fun scan(done: (String) -> Unit)
	/** a photo of the ingredient list, read on the phone; null when cancelled */
	fun readIngredients(done: (String?) -> Unit)
	fun openCore()
}

enum class TabId(val label: String, val icon: String) {
	Today("Today", "calendar_today"),
	Products("Products", "lotion_outline"),
	Routine("Routine", "format_list_checks"),
}

sealed interface Page {
	data class Product(val id: String) : Page
	/** a new product ([id] null) or the details of one */
	data class Edit(val id: String? = null, val source: String? = null) : Page
	data object Settings : Page
	data object MySkin : Page
}

sealed interface Sheet {
	data class NotAll(val slot: Slot) : Sheet
	data class Reminder(val id: String? = null) : Sheet
	data class Ing(val name: String, val back: Sheet? = null) : Sheet
	data class Culprit(val ids: List<String>, val names: List<String>) : Sheet
	data class Days(val slot: Slot, val id: String) : Sheet
	data class AddTo(val slot: Slot) : Sheet
	data class ToRoutine(val id: String) : Sheet
	data object Suggest : Sheet
	data class Menu(val id: String) : Sheet
}

class Nav {
	var tab by mutableStateOf(TabId.Today)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)

	fun push(page: Page) {
		sheet = null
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

	/** back from a sheet: to the one it came from, if any */
	fun closeSheet() {
		sheet = (sheet as? Sheet.Ing)?.back
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Skin) {
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			val snackbar = remember { SnackbarHostState() }
			val message by app.repo.message.collectAsState()
			LaunchedEffect(message) {
				val text = message ?: return@LaunchedEffect
				app.repo.message.value = null
				snackbar.showSnackbar(text)
			}
			Main(app, shell, nav)
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	BackHandler(nav.sheet == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && nav.tab != TabId.Today) { nav.go(TabId.Today) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding().imePadding() else Modifier)) {
			when (page) {
				is Page.Product -> ProductScreen(app, nav, page.id)
				is Page.Edit -> EditScreen(app, shell, nav, page)
				Page.Settings -> SettingsScreen(app, shell, nav)
				Page.MySkin -> MySkinScreen(app, nav)
				null -> when (nav.tab) {
					TabId.Today -> TodayScreen(app, nav)
					TabId.Products -> ProductsScreen(app, nav)
					TabId.Routine -> RoutineScreen(app, nav)
				}
			}
		}
		dev.pshell.lib.ui.Dock(
			TabId.entries.map { dev.pshell.lib.ui.DockItem(it.icon, tr(it.label)) }, TabId.entries.indexOf(nav.tab), { nav.go(TabId.entries[it]) },
			Modifier.align(Alignment.BottomCenter), visible = page == null,
		)
		nav.sheet?.let { Sheets(app, nav, it) }
	}
}

/** Another pshell app at one of its tabs (Calendar's Today, …); nothing when it is not installed. */
fun openApp(context: android.content.Context, pkg: String, tab: String = "") {
	val intent = android.content.Intent().setClassName(pkg, "$pkg.MainActivity").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
	if (tab.isNotEmpty()) intent.putExtra("tab", tab)
	runCatching { context.startActivity(intent) }
}
