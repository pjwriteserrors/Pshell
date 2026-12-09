package dev.pshell.remote.ui

import android.content.Intent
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun start(intent: Intent): Boolean
	fun clipboardText(): String?
	fun keepScreenOn(on: Boolean)

	/** the phone's volume keys while set: true when taken */
	var volumeKeys: ((up: Boolean) -> Boolean)?
}

/** `.nav` */
enum class Tab(val label: String, val icon: String) {
	Pc("PC", "monitor"),
	Touchpad("Touchpad", "gesture_tap"),
	Media("Media", "music"),
	Commands("Commands", "view_dashboard_outline"),
}

/** A screen over the tabs. */
sealed interface Page {
	data object Canvas : Page
	data object Present : Page
}

class Nav {
	var tab by mutableStateOf(Tab.Pc)
	val pages = mutableStateListOf<Page>()

	/** the stream sheet over the PC tab */
	var streaming by mutableStateOf(false)

	/** the keyboard's field open below the touchpad */
	var typing by mutableStateOf(false)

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

/** The base app is missing or not signed in: one button that opens it. */
@Composable
private fun Needs(action: String, onClick: () -> Unit) {
	Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
		Glyph("remote", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	val remote = app.remote
	val snackbar = remember { SnackbarHostState() }
	val message by remote.message.collectAsState()
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		remote.message.value = null
		snackbar.showSnackbar(text)
	}
	// pcore's power look while the app is in front
	LifecycleResumeEffect(Unit) {
		val job = remote.scope.launchLoop(5_000) { remote.refreshPower() }
		onPauseOrDispose { job.cancel() }
	}
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != Tab.Pc) { nav.go(Tab.Pc) }
	val page = nav.pages.lastOrNull()

	Column(Modifier.fillMaxSize()) {
		Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
			when (page) {
				Page.Canvas -> CanvasScreen(app, nav)
				Page.Present -> PresentScreen(app, shell, nav)
				null -> when (nav.tab) {
					Tab.Pc -> PcScreen(app, shell, nav)
					Tab.Touchpad -> TouchpadScreen(app, shell, nav)
					Tab.Media -> MediaScreen(app)
					Tab.Commands -> CommandsScreen(app, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page == null) NavBar(nav.tab) { nav.go(it) }
		else Box(Modifier.navigationBarsPadding())
	}
	if (nav.streaming) StreamSheet(app, shell) { nav.streaming = false }
}

/** `.nav` */
@Composable
private fun NavBar(selected: Tab, onSelect: (Tab) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.surface).navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().height(74.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
			for (tab in Tab.entries) {
				val on = tab == selected
				Column(
					Modifier.width(72.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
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

/** [block] now and then every [millis] until cancelled. */
fun kotlinx.coroutines.CoroutineScope.launchLoop(millis: Long, block: suspend () -> Unit) = launch {
	while (true) {
		runCatching { block() }
		delay(millis)
	}
}
