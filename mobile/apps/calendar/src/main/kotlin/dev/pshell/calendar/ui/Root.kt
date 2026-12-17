package dev.pshell.calendar.ui

import dev.pshell.lib.ui.tr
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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Event
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the screens ask of the activity. */
interface Shell {
	fun scan(done: (String) -> Unit)
	fun clipboardText(): String
	fun open(url: String)
	fun route(place: String)
	fun locate(done: (Boolean) -> Unit)
	fun openCore()

	/** the phone's calendar storage may be read and written (asks once) */
	fun calendarAccess(done: (Boolean) -> Unit)

	/** the phone's contacts may be read and written (asks once) */
	fun contactsAccess(done: (Boolean) -> Unit)

	/** another pshell app (`dev.pshell.<app>`), on its [tab] if it has one */
	fun openApp(app: String, tab: String = "")
}

enum class Tab(val icon: String) {
	Today("calendar_today"),
	Calendar("calendar_month"),
	People("account_multiple_outline"),
	Tracking("package_variant_closed");

	val label: String get() = when (this) {
		Today -> tr("Today")
		Calendar -> tr("Calendar")
		People -> tr("People")
		Tracking -> tr("Tracking")
	}
}

enum class View {
	Day, Week, Month, Agenda;

	val label: String get() = when (this) {
		Day -> tr("Day")
		Week -> tr("Week")
		Month -> tr("Month")
		Agenda -> tr("Agenda")
	}
}

/** A screen over the tabs. */
sealed interface Page {
	data class Details(val event: Event) : Page
	data class Edit(val event: Event?, val day: LocalDate) : Page
	data class Parcel(val id: String) : Page
	data class Contact(val uid: String) : Page
	data class ContactEdit(val uid: String?) : Page
	data object Settings : Page
}

/** Where the app is: the tab, the pages over it and what an intent asked for. */
class Nav {
	var tab by mutableStateOf(Tab.Today)
	val pages = mutableStateListOf<Page>()

	/** the Calendar tab's picked day */
	var day by mutableStateOf(LocalDate.now())

	/** the Calendar tab's view and its search */
	var view by mutableStateOf(View.Month)
	var searching by mutableStateOf(false)

	/** the weather sheet over Today */
	var weather by mutableStateOf(false)

	/** opens an entry in the Expenses app (`group/item`) */
	var openExpense: (String) -> Unit = {}

	/** text shared to the app (a tracking number, a link) */
	var shared by mutableStateOf<String?>(null)

	fun push(page: Page) {
		pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	fun go(tab: Tab) {
		this.tab = tab
		pages.clear()
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Calendar) {
		val status by app.core.status.collectAsState()
		val account by app.core.account.collectAsState()
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			when {
				status == CoreConnection.Status.Missing -> Needs("netcore", tr("Install netcore"), shell::openCore)
				status == CoreConnection.Status.Denied -> Needs("netcore", tr("Open netcore"), shell::openCore)
				status == CoreConnection.Status.Connected && account == null -> Needs("netcore", tr("Sign in with netcore"), shell::openCore)
				else -> Main(app, shell, nav)
			}
		}
	}
}

/** The base app is missing or not signed in: one button that opens it. */
@Composable
private fun Needs(title: String, action: String, onClick: () -> Unit) {
	Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
		Glyph("calendar_month", 48f, Theme.colors.primary)
		Text(title, Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val snackbar = remember { SnackbarHostState() }
	val message by repo.message.collectAsState()
	LaunchedEffect(Unit) { repo.refreshIfStale() }
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		repo.message.value = null
		snackbar.showSnackbar(text)
	}
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != Tab.Today) { nav.go(Tab.Today) }
	val page = nav.pages.lastOrNull()

	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				is Page.Details -> EventScreen(app, shell, nav, page.event)
				is Page.Edit -> EditScreen(app, nav, page.event, page.day)
				is Page.Parcel -> ParcelScreen(app, shell, nav, page.id)
				is Page.Contact -> ContactScreen(app, shell, nav, page.uid)
				is Page.ContactEdit -> ContactEditScreen(app, nav, page.uid)
				Page.Settings -> SettingsScreen(app, shell, nav)
				null -> when (nav.tab) {
					Tab.Today -> TodayScreen(app, shell, nav)
					Tab.Calendar -> CalendarScreen(app, shell, nav)
					Tab.People -> PeopleScreen(app, nav)
					Tab.Tracking -> TrackingScreen(app, shell, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (page == null && (nav.tab == Tab.Calendar || nav.tab == Tab.People || nav.tab == Tab.Tracking)) 80.dp else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		dev.pshell.lib.ui.Dock(Tab.entries.map { dev.pshell.lib.ui.DockItem(it.icon, it.label) }, nav.tab.ordinal, { nav.go(Tab.entries[it]) }, visible = page == null)
		if (page != null) Box(Modifier.navigationBarsPadding().imePadding())
	}
}

/** `.body`: a scrolling column with the mockup's padding, pulled down to refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Body(onRefresh: () -> Unit, bottom: Int = 16, content: @Composable ColumnScope.() -> Unit) {
	var refreshing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		onRefresh()
		scope.launch {
			kotlinx.coroutines.delay(700)
			refreshing = false
		}
	}, Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom.dp)), content = content)
	}
}

/** Ticks once a minute, so "in 18 min" and "now" move on. */
@Composable
fun rememberMinute(): Int {
	var minute by remember { mutableIntStateOf(0) }
	LaunchedEffect(Unit) {
		while (true) {
			kotlinx.coroutines.delay(60_000)
			minute += 1
		}
	}
	return minute
}
