package dev.pshell.kitchen.ui

import android.net.Uri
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
import dev.pshell.kitchen.App
import dev.pshell.kitchen.data.Draft
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Dock
import dev.pshell.lib.ui.DockItem
import dev.pshell.lib.ui.Fab
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.delay

/** What the screens ask of the activity. */
interface Shell {
	fun scan(done: (String) -> Unit)
	/** a photo with the camera; null when cancelled */
	fun photo(done: (Uri?) -> Unit)
	/** photos from the gallery */
	fun pick(done: (List<Uri>) -> Unit)
	/** the text in a photo, read on the phone */
	fun read(uri: Uri, done: (String?) -> Unit)
	/** photos as base64 JPEGs for Claude (blocking; call it off the main thread) */
	fun photos(uris: List<Uri>): List<String>
	fun keepAwake(on: Boolean)
	fun openCore()
	fun open(url: String)
	/** another pshell app (`dev.pshell.<app>`), on its [tab] if it has one */
	fun openApp(app: String, tab: String = "")
}

enum class TabId(val label: String, val icon: String) {
	Cook("Cook", "chef_hat"),
	Shop("Shop", "cart_outline"),
	Pantry("Pantry", "fridge_outline"),
}

sealed interface Page {
	data class Recipe(val id: String) : Page
	data class Cooking(val id: String, val servings: Int) : Page
	/** a new recipe ([id] null) or an existing one */
	data class Edit(val id: String? = null) : Page
	/** an import to check: from a request ([request]) or the page's data ([draft]) */
	data class Review(val request: String? = null, val draft: Draft? = null, val index: Int? = null) : Page
	data object Settings : Page
}

sealed interface Sheet {
	/** mode: null (the choice), link, video, photo */
	data class New(val mode: String? = null, val url: String = "", val photos: List<String> = emptyList(), val auto: Boolean = false) : Sheet
	data class Failed(val request: String) : Sheet
	data class Plan(val recipe: String? = null, val day: java.time.LocalDate? = null) : Sheet
	data class Cooked(val recipe: String, val cooked: Double) : Sheet
	data object Done : Sheet
	data class Stock(val key: String? = null) : Sheet
	data class Item(val id: String) : Sheet
	data class Pick(val back: Sheet? = null, val onPick: (dev.pshell.kitchen.data.Ing) -> Unit) : Sheet

	/** a scanned product without values: the label's photo or an estimate; [back] once they are there */
	data class Facts(val ing: String, val back: Sheet? = null) : Sheet
}

class Nav {
	var tab by mutableStateOf(TabId.Cook)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)
	var focusAdd by mutableStateOf(false)
	/** Pantry's chip: a [dev.pshell.kitchen.data.Place] key or "use" (use up) */
	var pantry by mutableStateOf("fridge")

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

	fun closeSheet() {
		sheet = (sheet as? Sheet.Pick)?.back ?: (sheet as? Sheet.Facts)?.back
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, AppAccent.Kitchen) {
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			val snackbar = remember { SnackbarHostState() }
			val message by app.repo.message.collectAsState()
			LaunchedEffect(message) {
				val text = message ?: return@LaunchedEffect
				app.repo.message.value = null
				snackbar.showSnackbar(text)
			}
			// the household's list changes on other phones too: looked at while the app is open
			LaunchedEffect(Unit) {
				while (true) {
					delay(20_000)
					app.repo.refresh()
				}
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
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && nav.tab != TabId.Cook) { nav.go(TabId.Cook) }
	val page = nav.pages.lastOrNull()
	val status by app.core.status.collectAsState()
	val items by app.repo.items.collectAsState()
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding().imePadding() else Modifier)) {
			when (page) {
				is Page.Recipe -> RecipeScreen(app, nav, page.id)
				is Page.Cooking -> CookingScreen(app, shell, nav, page)
				is Page.Edit -> EditScreen(app, nav, page.id)
				is Page.Review -> ReviewScreen(app, nav, page)
				Page.Settings -> SettingsScreen(app, shell, nav)
				null -> Column(Modifier.fillMaxSize()) {
					if (status == CoreConnection.Status.Missing) Text(tr("netcore is missing"), Modifier.padding(16.dp), color = Theme.colors.amber, style = Theme.text(13f, 600))
					when (nav.tab) {
						TabId.Cook -> CookScreen(app, shell, nav)
						TabId.Shop -> ShopScreen(app, shell, nav)
						TabId.Pantry -> PantryScreen(app, nav)
					}
				}
			}
		}
		if (page == null) {
			val fabMod = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 96.dp)
			when (nav.tab) {
				TabId.Cook -> Fab("plus", tr("Recipe"), { nav.sheet = Sheet.New() }, fabMod)
				TabId.Shop -> if (items.any { it.got }) DoneBar(items.count { it.got }) { nav.sheet = Sheet.Done }
				else -> {}
			}
		}
		Dock(
			TabId.entries.map { DockItem(it.icon, tr(it.label)) }, TabId.entries.indexOf(nav.tab), { nav.go(TabId.entries[it]) },
			Modifier.align(Alignment.BottomCenter), visible = page == null,
		)
		nav.sheet?.let { Sheets(app, shell, nav, it) }
	}
}
