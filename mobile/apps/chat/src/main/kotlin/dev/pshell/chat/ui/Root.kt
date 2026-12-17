package dev.pshell.chat.ui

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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.chat.App
import dev.pshell.chat.data.Repo
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun copy(text: String)
}

/** What a model is picked for. */
enum class PickFor { Chat, Default, Fallback }

/** A screen over the home screen. */
sealed interface Page {
	data class Chat(val id: String) : Page
	data object Settings : Page
	data object Models : Page
}

/** the model picker sheet: what it picks for, and the chat */
data class Picking(val mode: PickFor, val chat: String = "")

class Nav {
	val pages = mutableStateListOf<Page>()

	/** bumped to bring the keyboard to the chat's field (the widget, + Chat) */
	var focus by mutableIntStateOf(0)

	/** what a share brought, for the next chat opened */
	var shared by mutableStateOf<List<Repo.Pending>>(emptyList())
	var sharedText by mutableStateOf("")

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	/** the open model picker sheet */
	var picking by mutableStateOf<Picking?>(null)

	fun go(page: Page?) {
		pages.clear()
		picking = null
		if (page != null) pages += page
	}

	fun open(chat: String, focus: Boolean = false) {
		pages.clear()
		picking = null
		pages += Page.Chat(chat)
		if (focus) this.focus += 1
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, AppAccent.Chat) {
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) { Main(app, shell, nav) }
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
	val page = nav.pages.lastOrNull()
	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				is Page.Chat -> ChatScreen(app, shell, nav, page.id)
				Page.Settings -> SettingsScreen(app, nav)
				Page.Models -> ModelsScreen(app, nav)
				null -> ChatsScreen(app, nav)
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 88.dp else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page != null) Box(Modifier.navigationBarsPadding().imePadding())
	}
	nav.picking?.let { PickerSheet(app, nav, it) }
}
