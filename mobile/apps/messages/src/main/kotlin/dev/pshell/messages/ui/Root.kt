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
import dev.pshell.lib.ui.Theme
import dev.pshell.messages.App

interface Shell {
	fun openCore()
	fun openFile(file: java.io.File, type: String)
	fun copy(text: String)
	fun pickDay(done: (java.time.LocalDate) -> Unit)
}

enum class TabId(val label: String, val icon: String) {
	Chats("Chats", "email_outline"),
	Customers("Customers", "account_group_outline"),
	Letters("Letters", "newspaper_variant_outline"),
	Identities("Identities", "incognito"),
}

sealed interface Page {
	data class Chat(val id: String) : Page
	data class Assist(val chat: String, val summary: Boolean) : Page
	data object Mailboxes : Page
	data class Compose(val to: String = "", val subject: String = "") : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Chats)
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
		if (nav.tab == TabId.Letters && nav.pages.isEmpty()) LaunchedEffect(pc) { app.core.topic(pc, "newsletters").collect { app.repo.takeLetters(it) } }
		if (nav.tab == TabId.Identities && nav.pages.isEmpty()) LaunchedEffect(pc) { app.core.topic(pc, "identities").collect { app.repo.takeCodes(it) } }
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
	BackHandler(nav.snoozing.isEmpty() && nav.pages.isEmpty() && (nav.tab != TabId.Chats || nav.folder.isNotEmpty())) {
		if (nav.folder.isNotEmpty()) nav.folder = "" else nav.go(TabId.Chats)
	}
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize()) {
			Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
				when (page) {
					is Page.Chat -> ChatScreen(app, shell, nav, page.id)
					is Page.Assist -> AssistScreen(app, nav, page.chat, page.summary)
					Page.Mailboxes -> MailboxesScreen(app, nav)
					is Page.Compose -> ComposeScreen(app, nav, page)
					null -> when (nav.tab) {
						TabId.Chats -> ChatsScreen(app, nav)
						TabId.Customers -> CustomersScreen(app, nav)
						TabId.Letters -> LettersScreen(app)
						TabId.Identities -> IdentitiesScreen(app, shell)
					}
				}
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
			}
			if (page == null) NavBar(nav.tab) { nav.go(it) } else Box(Modifier.navigationBarsPadding())
		}
		SnoozeSheet(app, shell, nav)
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

/** `.dim` + `.sheet2`: mockup screen 4 */
@Composable
private fun SnoozeSheet(app: App, shell: Shell, nav: Nav) {
	val open = nav.snoozing.isNotEmpty()
	AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
		Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null) { nav.snoozing = "" })
	}
	AnimatedVisibility(open, Modifier.fillMaxSize(), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
		Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
			val chat = nav.snoozing
			val now = java.time.ZonedDateTime.now()
			fun done(until: Long) {
				if (chat.isNotEmpty()) app.repo.snooze(chat, until)
				nav.snoozing = ""
				if ((nav.pages.lastOrNull() as? Page.Chat)?.id == chat) nav.pop()
			}
			Column(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Theme.colors.surface)
					.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
			) {
				Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3))
				Text("Snooze until", Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp), color = Theme.colors.fg, style = Theme.text(16f, 700))
				for (later in dev.pshell.messages.data.Snooze.choices(now)) SheetLine("alarm_snooze", later.name, later.said) { done(later.until) }
				SheetLine("calendar_plus", "Pick a day") { shell.pickDay { day -> done(dev.pshell.messages.data.Snooze.onDay(day, java.time.ZonedDateTime.now())) } }
			}
		}
	}
}
