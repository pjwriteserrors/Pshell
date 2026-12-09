package dev.pshell.expenses.ui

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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.expenses.App
import dev.pshell.expenses.data.Mail
import dev.pshell.expenses.data.MailDraft
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
}

enum class TabId(val label: String, val icon: String) {
	Overview("Overview", "wallet_outline"),
	Due("Due", "calendar_clock"),
}

/** A screen over the tabs. */
sealed interface Page {
	data class Group(val id: String) : Page
	data class Entry(val group: String, val item: String) : Page
	data class Edit(val group: String, val item: String) : Page

	/** a new entry; [group] picked already, or from a mail ([mail], [draft]) */
	data class New(val group: String? = null, val mail: Mail? = null, val draft: MailDraft? = null) : Page
	data class Members(val group: String) : Page

	/** a new group (null) or its name, colour and icon */
	data class Look(val group: String?) : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Overview)
	val pages = mutableStateListOf<Page>()

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	/** the page goes, another one takes its place */
	fun replace(page: Page) {
		pop()
		push(page)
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
				else -> Main(app, nav)
			}
		}
	}
}

@Composable
private fun Needs(action: String, onClick: () -> Unit) {
	Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
		Glyph("wallet_outline", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

@Composable
private fun Main(app: App, nav: Nav) {
	val repo = app.repo
	val snackbar = remember { SnackbarHostState() }
	val message by repo.message.collectAsState()
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		repo.message.value = null
		snackbar.showSnackbar(text)
	}
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Overview) { nav.go(TabId.Overview) }
	val page = nav.pages.lastOrNull()
	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				is Page.Group -> GroupScreen(app, nav, page.id)
				is Page.Entry -> EntryScreen(app, nav, page.group, page.item)
				is Page.Edit -> EditScreen(app, nav, page.group, page.item)
				is Page.New -> NewScreen(app, nav, page)
				is Page.Members -> MembersScreen(app, nav, page.group)
				is Page.Look -> LookScreen(app, nav, page.group)
				null -> when (nav.tab) {
					TabId.Overview -> OverviewScreen(app, nav)
					TabId.Due -> DueScreen(app, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page == null) NavBar(nav.tab) { nav.go(it) }
		else Box(Modifier.navigationBarsPadding())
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
					Modifier.width(80.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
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
