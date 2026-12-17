package dev.pshell.messages.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Dock
import dev.pshell.lib.ui.DockItem
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.messages.App

interface Shell {
	fun openCore()

	/** the Assistant app (its settings: the model) */
	fun openAssistant()
	fun openFile(file: java.io.File, type: String)
	fun copy(text: String)
	fun pickDay(done: (java.time.LocalDate) -> Unit)
}

enum class TabId(val label: String, val icon: String) {
	Inbox("Inbox", "email_outline"),
	Contacts("Contacts", "account_group_outline"),
}

/** the Inbox's filter chips */
enum class Filter(val label: String) { All("All"), Unread("Unread"), Customers("Customers"), Letters("Letters"), Snoozed("Snoozed") }

sealed interface Page {
	data class Chat(val id: String) : Page
	data class Assist(val chat: String, val summary: Boolean) : Page
	data object Settings : Page
	data class Compose(val to: String = "", val subject: String = "") : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Inbox)
	var filter by mutableStateOf(Filter.All)

	/** Contacts: false customers, true identities */
	var identities by mutableStateOf(false)
	val pages = mutableStateListOf<Page>()

	/** the chat the snooze sheet is open for ("" none) */
	var snoozing by mutableStateOf("")

	/** mailbox ("" all) and folder ("" the inbox view) of the chat list */
	var account by mutableStateOf("")
	var folder by mutableStateOf("")

	/** what the assistant wrote and was taken, for the chat's field */
	var taken by mutableStateOf<Pair<String, String>?>(null)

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
	PshellTheme(palette, AppAccent.Messages) {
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
		Glyph("email_outline", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

/** The PC's topics while the app is in front: mail always, newsletters and identities on their tabs. */
@Composable
private fun Topics(app: App, nav: Nav) {
	val pcs by app.core.pcs.collectAsState()
	val pc = app.repo.pc(pcs)?.id
	LaunchedEffect(pc) { if (pc == null) app.repo.take(null) }
	if (pc != null) key(pc) {
		LaunchedEffect(pc) { app.core.topic(pc, "messages").collect { app.repo.take(it) } }
		if (nav.tab == TabId.Inbox && nav.filter == Filter.Letters && nav.pages.isEmpty()) LaunchedEffect(pc) { app.core.topic(pc, "newsletters").collect { app.repo.takeLetters(it) } }
		if (nav.tab == TabId.Contacts && nav.identities && nav.pages.isEmpty()) LaunchedEffect(pc) { app.core.topic(pc, "identities").collect { app.repo.takeCodes(it) } }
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
	BackHandler(nav.snoozing.isNotEmpty()) { nav.snoozing = "" }
	BackHandler(nav.snoozing.isEmpty() && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.snoozing.isEmpty() && nav.pages.isEmpty() && (nav.tab != TabId.Inbox || nav.folder.isNotEmpty() || nav.filter != Filter.All)) {
		when {
			nav.tab != TabId.Inbox -> nav.go(TabId.Inbox)
			nav.folder.isNotEmpty() -> nav.folder = ""
			else -> nav.filter = Filter.All
		}
	}
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize()) {
			Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
				when (page) {
					is Page.Chat -> ChatScreen(app, shell, nav, page.id)
					is Page.Assist -> AssistScreen(app, nav, page.chat, page.summary)
					Page.Settings -> SettingsScreen(app, shell, nav)
					is Page.Compose -> ComposeScreen(app, nav, page)
					null -> when (nav.tab) {
						TabId.Inbox -> ChatsScreen(app, nav)
						TabId.Contacts -> ContactsScreen(app, shell, nav)
					}
				}
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
			}
			Dock(TabId.entries.map { DockItem(it.icon, tr(it.label)) }, nav.tab.ordinal, { nav.go(TabId.entries[it]) }, visible = page == null)
			if (page != null) Box(Modifier.navigationBarsPadding())
		}
		SnoozeSheet(app, shell, nav)
	}
}

/** mockup screen 4: snooze a chat until … */
@Composable
private fun SnoozeSheet(app: App, shell: Shell, nav: Nav) {
	val chat = nav.snoozing
	if (chat.isEmpty()) return
	fun done(until: Long) {
		app.repo.snooze(chat, until)
		nav.snoozing = ""
		if ((nav.pages.lastOrNull() as? Page.Chat)?.id == chat) nav.pop()
	}
	KitSheet({ nav.snoozing = "" }, tr("Snooze until")) {
		for (later in dev.pshell.messages.data.Snooze.choices(java.time.ZonedDateTime.now())) SheetLine("alarm_snooze", tr(later.name), later.said) { done(later.until) }
		SheetLine("calendar_plus", tr("Pick a day")) { shell.pickDay { day -> done(dev.pshell.messages.data.Snooze.onDay(day, java.time.ZonedDateTime.now())) } }
	}
}
