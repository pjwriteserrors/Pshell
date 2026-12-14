package dev.pshell.core.ui

import androidx.compose.foundation.layout.RowScope

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.compositeOver

import dev.pshell.lib.ui.*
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.lib.core.VaultMember
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** What the screens ask of the activity. */
interface Shell {
	fun authenticate(title: String, done: (Boolean) -> Unit)
	fun scan(done: (String) -> Unit)
	fun launch(pkg: String)
	fun pickFiles(done: (List<android.net.Uri>) -> Unit)
	fun clipboardText(): String
}

enum class Tab(val label: String, val icon: String) {
	Home("Home", "home_outline"),
	Devices("Devices", "devices"),
	Vault("Vault", "shield_lock_outline"),
	Server("Server", "server_network"),
	Apps("Apps", "apps"),
}

enum class Page(val parent: String? = null) { Log, Recovery, Phone, Muted("Phone"), Clipboard("Phone") }

@Composable
fun Root(app: App, shell: Shell, approveRequest: String?, approveHandled: () -> Unit) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Netcore) {
		val core = app.core
		val store = app.store
		val signedIn by core.signedIn.collectAsState()
		val base by core.base.collectAsState()
		val searching by core.searching.collectAsState()
		var looked by remember { mutableStateOf(false) }
		LaunchedEffect(Unit) {
			if (core.base.value == null) core.find()
			looked = true
		}
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
			when {
				base == null && looked -> Offline(app)
				!signedIn -> Login(app)
				else -> Main(app, shell, approveRequest, approveHandled)
			}
		}
	}
}

@Composable
private fun Main(app: App, shell: Shell, approveRequest: String?, approveHandled: () -> Unit) {
	val store = app.store
	var tab by rememberSaveable { mutableStateOf(Tab.Home) }
	var page by rememberSaveable { mutableStateOf<Page?>(null) }
	var approving by remember { mutableStateOf<VaultMember?>(null) }
	val vault by store.vault.collectAsState()
	val snackbar = remember { SnackbarHostState() }
	val message by store.message.collectAsState()
	val confirmer = rememberConfirmer(app)

	LaunchedEffect(Unit) {
		runCatching { app.core.me() }
		runCatching { app.core.ensureDevice() }
		store.refreshAll()
		app.appStore.refresh()
	}
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		store.message.value = null
		snackbar.showSnackbar(text)
	}
	// a notification's request: the sheet once the vault state names it
	LaunchedEffect(approveRequest, vault) {
		val wanted = approveRequest ?: return@LaunchedEffect
		val member = vault?.pending?.firstOrNull { it.device == wanted } ?: return@LaunchedEffect
		tab = Tab.Vault
		approving = member
		approveHandled()
	}
	val opened by app.openTab.collectAsState()
	LaunchedEffect(opened) {
		val name = opened ?: return@LaunchedEffect
		Tab.entries.firstOrNull { it.name == name }?.let { tab = it; page = null }
		app.openTab.value = null
	}
	val updates by app.appStore.installed.collectAsState()
	val storeApps by app.appStore.apps.collectAsState()
	val badge = remember(updates, storeApps) { app.appStore.updates().size }
	val back = { page = page?.parent?.let(Page::valueOf) }
	BackHandler(page != null) { back() }
	BackHandler(page == null && tab != Tab.Home) { tab = Tab.Home }

	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding()) {
			when (page) {
				Page.Log -> LogScreen(app) { page = null }
				Page.Recovery -> RecoveryScreen(app) { page = null }
				Page.Phone -> PhoneScreen(app, onBack = back, onMuted = { page = Page.Muted }, onClipboard = { page = Page.Clipboard })
				Page.Muted -> MutedAppsScreen(app, onBack = back)
				Page.Clipboard -> ClipboardScreen(app, onBack = back)
				null -> when (tab) {
					Tab.Home -> HomeScreen(app, shell, onReview = { approving = it }, onBell = { page = Page.Log })
					Tab.Devices -> DevicesScreen(app, shell, confirmer, onPhone = { page = Page.Phone })
					Tab.Vault -> VaultScreen(app, onReview = { approving = it }, onRecovery = { page = Page.Recovery })
					Tab.Server -> ServerScreen(app, onSecurity = { page = Page.Log })
					Tab.Apps -> AppsScreen(app)
				}
			}
		}
		Dock(tab, badge, Modifier.align(Alignment.BottomCenter)) {
			tab = it
			page = null
		}
		SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = dev.pshell.lib.ui.DockSpace + if (tab == Tab.Devices && page == null) 70.dp else 0.dp)) {
			Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
		}
	}
	approving?.let { member -> ApproveSheet(app, shell, member) { approving = null } }
	confirmer.Dialog()
}

/**
 * The floating dock (lib's Dock) with the Apps tab's count of waiting
 * updates as a red dot.
 */
@Composable
private fun Dock(selected: Tab, badge: Int, modifier: Modifier, onSelect: (Tab) -> Unit) {
	val c = Theme.colors
	Row(
		modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 14.dp).fillMaxWidth().height(66.dp)
			.shadow(18.dp, androidx.compose.foundation.shape.RoundedCornerShape(33.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(33.dp))
			.background(c.surface2.copy(alpha = 0.94f).compositeOver(c.bg)).padding(horizontal = 6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceAround,
	) {
		for (tab in Tab.entries) {
			val on = tab == selected
			Row(
				Modifier.height(46.dp).clip(CircleShape).background(if (on) c.primary.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
					.clickable { onSelect(tab) }.animateContentSize().padding(horizontal = if (on) 15.dp else 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
			) {
				Box {
					Glyph(tab.icon, 23f, if (on) c.primary else c.muted)
					if (tab == Tab.Apps && badge > 0) Box(
						Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp).size(16.dp).clip(CircleShape).background(c.red),
						contentAlignment = Alignment.Center,
					) { Text("$badge", color = androidx.compose.ui.graphics.Color(0xFF1D0808), style = Theme.text(10f, 700)) }
				}
				if (on) Text(tab.label, color = c.primary, style = Theme.text(13.5f, 650), maxLines = 1)
			}
		}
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
			kotlinx.coroutines.delay(600)
			refreshing = false
		}
	}, Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = bottom.dp))) {
			content()
			// room for the floating dock
			Spacer(Modifier.navigationBarsPadding().height(dev.pshell.lib.ui.DockSpace))
		}
	}
}

/** Ticks once a minute, so "3 min ago" moves on. */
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

/** `.large` with what sits at its end: a tab's title */
@Composable
fun Head(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.LargeTitle(title, Modifier.weight(1f))
		trailing()
	}
}

/** `.sect`: a section's head */
@Composable
fun Label(text: String) = dev.pshell.lib.ui.Section(text)
