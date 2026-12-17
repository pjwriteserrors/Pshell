package dev.pshell.printer.ui

import dev.pshell.lib.ui.tr
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Dock
import dev.pshell.lib.ui.DockItem
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.printer.App

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun start(intent: Intent): Boolean

	/** scans a QR code; false when there is no camera or scanner */
	fun scan(done: (String) -> Unit): Boolean

	/** Smart Home: its Sockets tab with [plug] marked, or its settings (the power price) */
	fun openSmartHome(plug: String?, settings: Boolean = false)
}

enum class TabId(val label: String, val icon: String) {
	Print("Print", "printer_3d"),
	Filament("Filament", "printer_3d_nozzle"),
	Stats("Stats", "chart_bar"),
}

/** A screen over the tabs. */
sealed interface Page {
	data class Spool(val id: String) : Page
	data object Camera : Page
	data object Settings : Page
}

class Nav {
	var tab by mutableStateOf(TabId.Print)
	val pages = mutableStateListOf<Page>()

	/** what a notification or widget asked for: "weigh", "load", "swap", "add" */
	var ask by mutableStateOf<String?>(null)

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

/** The printer's accent (the mockup's `#f5a524`); lib/ui has no AppAccent for it yet. */
private const val ACCENT = 0xFFF5A524

fun accented(palette: Palette): Palette {
	var accent = Color(ACCENT)
	var step = 0
	while (step < 10 && Palette.contrast(accent, palette.bg) < 3f) {
		accent = if (palette.dark) lerp(accent, Color.White, 0.12f) else lerp(accent, Color.Black, 0.12f)
		step += 1
	}
	val dark = lerp(accent, Color.Black, 0.86f)
	val light = lerp(accent, Color.White, 0.92f)
	val on = if (Palette.contrast(accent, dark) >= Palette.contrast(accent, light)) dark else light
	return palette.copy(primary = accent, onPrimary = on)
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(accented(palette)) {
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
		Glyph("printer_3d", 48f, Theme.colors.primary)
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
	LaunchedEffect(Unit) { repo.refresh() }
	BackHandler(nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.pages.isEmpty() && nav.tab != TabId.Print) { nav.go(TabId.Print) }
	val page = nav.pages.lastOrNull()
	if (page is Page.Camera) {
		CameraScreen(app, nav)
		return
	}
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().statusBarsPadding().then(if (page != null) Modifier.navigationBarsPadding() else Modifier)) {
			when (page) {
				is Page.Spool -> SpoolScreen(app, nav, page.id)
				Page.Settings -> SettingsScreen(app, shell, nav)
				is Page.Camera, null -> when (nav.tab) {
					TabId.Print -> PrintTab(app, shell, nav)
					TabId.Filament -> FilamentScreen(app, shell, nav)
					TabId.Stats -> StatsScreen(app)
				}
			}
			SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (page == null) DockSpace else 8.dp)) {
				Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
			}
		}
		Dock(
			TabId.entries.map { DockItem(it.icon, tr(it.label)) }, TabId.entries.indexOf(nav.tab), { nav.go(TabId.entries[it]) },
			Modifier.align(Alignment.BottomCenter), visible = page == null,
		)
	}
}
