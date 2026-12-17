package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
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
import androidx.compose.foundation.layout.heightIn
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
import dev.pshell.health.App
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.zepp.Alarm

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()

	/** Android's permission dialogs */
	fun ask(vararg permissions: String)

	fun listenerSettings()

	fun openUrl(url: String)

	/** a file of the phone (Gadgetbridge's export), copied to the cache */
	fun pickFile(done: (java.io.File) -> Unit)

	/** a barcode from the camera */
	fun scan(done: (String) -> Unit)

	/** a photo from the camera, or one of the gallery */
	fun photo(gallery: Boolean, done: (android.graphics.Bitmap) -> Unit)

	/** the text on a picture (ML Kit, on the phone), null when there is none */
	fun read(bitmap: android.graphics.Bitmap, done: (String?) -> Unit)

	/** the screen stays on (a workout) */
	fun keepOn(on: Boolean)
}

/** The tabs (docs/mockups/redesign/structure-daily.html): training's areas, the watch as one tab of its own; the album is Progress › Cards. */
enum class TabId(val label: String, val icon: String) {
	Plan("Plan", "calendar_today"),
	Food("Food", "silverware_fork_knife"),
	Progress("Progress", "chart_line"),
	Watch("Watch", "watch");

	val training get() = this != Watch
}

/** The Watch tab's segments: what it measured (the watch itself is in Settings › Watch). */
enum class WatchTab(val label: String) { Today("Today"), Sleep("Sleep"), Body("Body"), Insights("Insights") }

sealed interface Page {
	data object Water : Page
	data object Setup : Page
	data object Faces : Page
	data object Notify : Page
	/** the one settings page (the cog on Plan) */
	data object Settings : Page
	/** the watch: link, battery, fetch, find, alarms (Settings › Watch › Device) */
	data object Device : Page
	/** every setting the watch reports */
	data object WatchSettings : Page
	/** progress photos: how often, when, where they go (Settings › Progress photos) */
	data object PhotoSettings : Page
	data object Hidden : Page

	// Train (docs/mockups/workout-planner.html): open within the tab, the bar stays
	data object Feel : Page
	data object Workout : Page
	data class AddFood(val request: String? = null, val camera: Boolean = false) : Page
	data object FindFood : Page
	data object Nutrients : Page
	/** a day's nutrients, [open] one with its sources */
	data class NutrientsDay(val day: java.time.LocalDate, val open: String? = null) : Page
	data class NewDish(val dish: String? = null) : Page
	data object AddIngredient : Page
	data object Profile : Page
	data class Levels(val ladder: String?, val group: String) : Page
	/** a booked stretching session, new when [id] is null (docs/health-stretching.md) */
	data class StretchExtra(val id: Int? = null) : Page
	data object PostureCheck : Page

	// Body (docs/mockups/train-body-photos.html)
	data object Measurements : Page
	/** guided, from [start] (a measure's key) or the first */
	data class Measure(val start: String? = null) : Page
	data object MeasureHistory : Page
	data object Photos : Page
	data class Compare(val pose: String = "front", val b: String? = null) : Page
	data object Camera : Page

	// Fuel (docs/mockups/train-fuel.html)
	data object FuelToday : Page
	data object FuelWeek : Page
}

sealed interface Sheet {
	/** a new alarm at a free place, or one to change */
	data class Alarm(val alarm: dev.pshell.zepp.Alarm) : Sheet

	/** a saved dish or ingredient (`dish:…` / `ing:…` of `food`) eaten */
	/** [piece]: the "one piece" editor open (from a dish part without one) */
	data class Eat(val ref: String, val piece: Boolean = false) : Sheet

	/** an `ate:` record of the food log */
	data class Eaten(val id: String) : Sheet

	/** how to do an exercise right (the active workout) */
	data class Form(val exercise: String) : Sheet

	/** a scanned product without values: the label's photo or an estimate (in a dish being built) */
	data class Facts(val ref: String) : Sheet

	/** the workout's ✕: continue later, end and save, discard */
	data object StopWorkout : Sheet

	/** the parked workout's End: save or discard */
	data object EndParked : Sheet
}

class Nav {
	var tab by mutableStateOf(TabId.Plan)
	var watch by mutableStateOf(WatchTab.Today)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)
	val train = TrainNav()

	fun push(page: Page) {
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

	fun go(watch: WatchTab) {
		this.watch = watch
		go(TabId.Watch)
	}

	fun alarm(alarm: Alarm) {
		sheet = Sheet.Alarm(alarm)
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Health) {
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
		Glyph("heart_pulse", 48f, Theme.colors.primary)
		Text(tr("netcore"), Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
		Btn(action, onClick)
	}
}

/** The PCs' breaks topics while the app is in front. */
@Composable
private fun Topics(app: App) {
	val pcs by app.core.pcs.collectAsState()
	for (pc in pcs.filter { it.linked }) key(pc.id) {
		LaunchedEffect(pc.id) {
			try {
				app.core.topic(pc.id, "breaks").collect { app.repo.takeLive(pc, it) }
			} finally {
				app.repo.dropLive(pc.id)
			}
		}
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
	Topics(app)
	BackHandler(nav.sheet == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && nav.tab != TabId.Plan) { nav.go(TabId.Plan) }
	val page = nav.pages.lastOrNull()
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize()) {
			Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
				when (page) {
					null -> when (nav.tab) {
						TabId.Watch -> when (nav.watch) {
							WatchTab.Today -> TodayScreen(app, nav)
							WatchTab.Sleep -> SleepScreen(app, nav)
							WatchTab.Body -> BodyScreen(app, nav)
							WatchTab.Insights -> InsightsScreen(app, nav)
						}
						else -> TrainScreen(app, shell, nav)
					}
					Page.Water -> WaterPage(app, nav)
					Page.Setup -> SetupPage(app, shell, nav)
					Page.Faces -> FacesPage(app, nav)
					Page.Notify -> NotifyPage(app, shell, nav)
					Page.Settings -> HealthSettings(app, shell, nav)
					Page.Device -> WatchScreen(app, shell, nav)
					Page.WatchSettings -> WatchSettingsPage(app, nav)
					Page.PhotoSettings -> PhotoSettingsPage(app, nav)
					Page.Hidden -> HiddenPage(app, nav)
					Page.Feel -> FeelPage(app, nav)
					Page.Workout -> WorkoutPage(app, shell, nav)
					is Page.AddFood -> key(page) { AddFoodPage(app, shell, nav, page) }
					Page.FindFood -> FindFoodPage(app, shell, nav)
					Page.Nutrients -> NutrientsPage(app, nav)
					is Page.NutrientsDay -> key(page) { NutrientsPage(app, nav, page.day, page.open) }
					is Page.NewDish -> key(page) { NewDishPage(app, nav, page.dish) }
					Page.AddIngredient -> AddIngredientPage(app, shell, nav)
					Page.Profile -> ProfilePage(app, nav)
					is Page.Levels -> key(page) { LevelsPage(app, nav, page) }
					is Page.StretchExtra -> key(page) { StretchExtraPage(app, nav, page.id) }
					Page.PostureCheck -> PostureCheckPage(app, nav)
					Page.Measurements -> MeasurementsPage(app, nav)
					is Page.Measure -> key(page) { MeasurePage(app, nav, page) }
					Page.MeasureHistory -> MeasureHistoryPage(app, nav)
					Page.Photos -> PhotosPage(app, nav)
					is Page.Compare -> key(page) { ComparePage(app, nav, page) }
					Page.Camera -> CameraPage(app, shell, nav)
					Page.FuelToday -> FuelTodayPage(app, nav)
					Page.FuelWeek -> FuelWeekPage(app, nav)
					is CardsPage -> CardsPages(app, nav, page)
				}
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
			}
			val address by app.prefs.address.flow.collectAsState()
			// no Watch tab without a watch (it is chosen in Settings › Watch then)
			val tabs = TabId.entries.filter { it != TabId.Watch || address.isNotEmpty() || nav.tab == TabId.Watch }
			if (page == null || nav.tab.training && page != Page.Workout && page != Page.Camera && page !is CardsPage.Reveal) NavBar(tabs, nav.tab) { nav.go(it) }
		}
		Sheets(app, shell, nav)
	}
}

/** the redesign's floating dock */
@Composable
private fun NavBar(tabs: List<TabId>, selected: TabId, onSelect: (TabId) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.bg)) {
		dev.pshell.lib.ui.Dock(tabs.map { dev.pshell.lib.ui.DockItem(it.icon, tr(it.label)) }, tabs.indexOf(selected).coerceAtLeast(0), { onSelect(tabs[it]) })
	}
}

/** The sheets over everything (the kit's one sheet). */
@Composable
private fun Sheets(app: App, shell: Shell, nav: Nav) {
	val sheet = nav.sheet ?: return
	// the exercise guide scrolls itself
	dev.pshell.lib.ui.KitSheet({ nav.sheet = null }, scroll = sheet !is Sheet.Form) {
		when (sheet) {
			is Sheet.Alarm -> key(sheet) { AlarmSheet(app, nav, sheet.alarm) }
			is Sheet.Eat -> key(sheet) { EatSheet(app, shell, nav, sheet.ref, sheet.piece) }
			is Sheet.Facts -> key(sheet) { FactsSheet(app, shell, nav, sheet.ref) }
			is Sheet.Eaten -> key(sheet) { EatenSheet(app, nav, sheet.id) }
			is Sheet.Form -> key(sheet) { FormSheet(app, nav, sheet.exercise) }
			Sheet.StopWorkout -> StopWorkoutSheet(app, nav)
			Sheet.EndParked -> EndParkedSheet(app, nav)
		}
	}
}

/** Another pshell app at one of its tabs (Mind's Today, Kitchen's Cook, Calendar's Today); nothing when it is not installed. */
fun openApp(context: android.content.Context, pkg: String, tab: String = "", extras: Map<String, String> = emptyMap()) {
	val intent = android.content.Intent().setClassName(pkg, "$pkg.MainActivity").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
	if (tab.isNotEmpty()) intent.putExtra("tab", tab)
	extras.forEach { (k, v) -> intent.putExtra(k, v) }
	runCatching { context.startActivity(intent) }
}
