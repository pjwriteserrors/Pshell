package dev.pshell.smarthome.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.Scene

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun start(intent: Intent): Boolean

	/** scans a QR code; false when there is no camera or scanner */
	fun scan(done: (String) -> Unit): Boolean
}

enum class TabId(val label: String, val icon: String) {
	Home("Home", "home_outline"),
	Light("Light", "lightbulb_outline"),
	Energy("Energy", "lightning_bolt"),
	Devices("Sockets", "power_socket_eu"),
}

/** A screen over the tabs. */
sealed interface Page {
	data class Strip(val id: String) : Page
	data class StripSetup(val id: String) : Page
	data class Effects(val id: String, val tab: Int) : Page
	data class PcLighting(val pc: String) : Page
	data class SceneEdit(val id: String) : Page
	data class Pick(val games: Boolean) : Page
	data class Plug(val id: String) : Page
	data class Washer(val id: String) : Page
	data class Vacuum(val id: String) : Page
	data class VacuumSettings(val id: String) : Page
	data object Printer : Page
	data class Spool(val id: String) : Page
	data object Camera : Page
	data object Readings : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Home)
	val pages = mutableStateListOf<Page>()

	/** Light: the lights (false) or the scenes (true) */
	var scenes by mutableStateOf(false)

	/** the meter reading sheet, asked for by a widget or the reminder */
	var askReading by mutableStateOf(false)

	/** the printer page's tab: 0 print, 1 filament, 2 stats */
	var printerTab by mutableStateOf(0)

	/** what a notification or widget asked of the printer page: "weigh", "load", "swap", "add" */
	var printerAsk by mutableStateOf<String?>(null)

	/** the scene being edited (kept while the pick page is open) */
	var draft by mutableStateOf<Scene?>(null)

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
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.SmartHome) {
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
		Glyph("home_lightbulb_outline", 48f, Theme.colors.primary)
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
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Home) { nav.go(TabId.Home) }
	val page = nav.pages.lastOrNull()
	if (page is Page.Camera) {
		CameraScreen(app, nav)
		return
	}
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding() else Modifier)) {
			when (page) {
				is Page.Strip -> StripScreen(app, nav, page.id)
				is Page.StripSetup -> StripSetupScreen(app, nav, page.id)
				is Page.Effects -> EffectsScreen(app, nav, page.id, page.tab)
				is Page.PcLighting -> PcLightingScreen(app, nav, page.pc)
				is Page.SceneEdit -> SceneEditScreen(app, nav, page.id)
				is Page.Pick -> PickScreen(app, nav, page.games)
				is Page.Plug -> PlugScreen(app, nav, page.id)
				is Page.Washer -> WasherScreen(app, nav, page.id)
				is Page.Vacuum -> VacuumScreen(app, nav, page.id)
				is Page.VacuumSettings -> VacuumSettingsScreen(app, nav, page.id)
				is Page.Readings -> ReadingsScreen(app, nav)
				Page.Printer -> PrinterScreen(app, shell, nav)
				is Page.Spool -> SpoolScreen(app, nav, page.id)
				is Page.Camera, null -> when (nav.tab) {
					TabId.Home -> HomeScreen(app, nav)
					TabId.Light -> LightScreen(app, nav)
					TabId.Energy -> EnergyScreen(app, nav)
					TabId.Devices -> DevicesScreen(app, nav)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (page == null) dev.pshell.lib.ui.DockSpace else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		if (page == null) dev.pshell.lib.ui.Dock(
			TabId.entries.map { dev.pshell.lib.ui.DockItem(it.icon, it.label) }, TabId.entries.indexOf(nav.tab), { nav.go(TabId.entries[it]) },
			Modifier.align(Alignment.BottomCenter),
		)
	}
}
