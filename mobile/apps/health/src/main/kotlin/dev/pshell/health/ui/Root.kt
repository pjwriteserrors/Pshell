package dev.pshell.health.ui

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
import dev.pshell.health.data.Headache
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

	/** the screen stays on (a workout) */
	fun keepOn(on: Boolean)
}

/** The tabs (docs/mockups/health-tabs.html): training's areas, the watch as one tab of its own. */
enum class TabId(val label: String, val icon: String) {
	Plan("Plan", "calendar_today"),
	Food("Food", "silverware_fork_knife"),
	Progress("Progress", "chart_line"),
	Album("Album", "cards_outline"),
	Watch("Watch", "watch");

	val training get() = this != Watch
}

/** The Watch tab's own tabs: what it measured and the watch itself. */
enum class WatchTab(val label: String) { Today("Today"), Sleep("Sleep"), Body("Body"), Insights("Insights"), Device("Device") }

sealed interface Page {
	data object Water : Page
	data object Setup : Page
	data object Faces : Page
	data object Notify : Page
	data object Settings : Page
	data object Hidden : Page
	data object Headaches : Page

	// Train (docs/mockups/workout-planner.html): open within the tab, the bar stays
	data object Feel : Page
	data object Workout : Page
	data class AddFood(val request: String? = null, val camera: Boolean = false) : Page
	data object FindFood : Page
	data object Nutrients : Page
	data class NewDish(val dish: String? = null) : Page
	data object AddIngredient : Page
	data object Profile : Page
	data object TrainSettings : Page
	data class Levels(val ladder: String?, val group: String) : Page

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
	/** a new one (null) or one to change */
	data class Headache(val entry: dev.pshell.health.data.Headache?) : Sheet

	/** a new alarm at a free place, or one to change */
	data class Alarm(val alarm: dev.pshell.zepp.Alarm) : Sheet

	/** a saved dish or ingredient (`dish:…` / `ing:…` of `food`) eaten */
	data class Eat(val ref: String) : Sheet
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

	fun headache(entry: Headache? = null) {
		sheet = Sheet.Headache(entry)
	}

	fun alarm(alarm: Alarm) {
		sheet = Sheet.Alarm(alarm)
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
		Glyph("heart_pulse", 48f, Theme.colors.primary)
		Text("netcore", Modifier.padding(top = 14.dp, bottom = 22.dp), color = Theme.colors.fg, style = Theme.text(20f, 700), textAlign = TextAlign.Center)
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
	BackHandler(nav.sheet != null) { nav.sheet = null }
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
							WatchTab.Device -> WatchScreen(app, shell, nav)
						}
						else -> TrainScreen(app, shell, nav)
					}
					Page.Water -> WaterPage(app, nav)
					Page.Setup -> SetupPage(app, shell, nav)
					Page.Faces -> FacesPage(app, nav)
					Page.Notify -> NotifyPage(app, shell, nav)
					Page.Settings -> SettingsPage(app, nav)
					Page.Hidden -> HiddenPage(app, nav)
					Page.Headaches -> HeadachesPage(app, nav)
					Page.Feel -> FeelPage(app, nav)
					Page.Workout -> WorkoutPage(app, shell, nav)
					is Page.AddFood -> key(page) { AddFoodPage(app, shell, nav, page) }
					Page.FindFood -> FindFoodPage(app, shell, nav)
					Page.Nutrients -> NutrientsPage(app, nav)
					is Page.NewDish -> key(page) { NewDishPage(app, nav, page.dish) }
					Page.AddIngredient -> AddIngredientPage(app, shell, nav)
					Page.Profile -> ProfilePage(app, nav)
					Page.TrainSettings -> TrainSettingsPage(app, nav)
					is Page.Levels -> key(page) { LevelsPage(app, nav, page) }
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
			val cards = remember(repo.version.collectAsState().value) { repo.train.hasProfile() && repo.train.trainer().profile.features.cards }
			// no Watch tab without a watch (it is chosen in Train settings then); Album only with the cards
			val tabs = TabId.entries.filter { (it != TabId.Watch || address.isNotEmpty() || nav.tab == TabId.Watch) && (it != TabId.Album || cards) }
			if (page == null || nav.tab.training && page != Page.Workout && page != Page.Camera && page !is CardsPage.Reveal) NavBar(tabs, nav.tab) { nav.go(it) }
		}
		Sheets(app, nav)
	}
}

/** `.nav` */
@Composable
private fun NavBar(tabs: List<TabId>, selected: TabId, onSelect: (TabId) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.surface).navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().height(74.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
			for (tab in tabs) {
				val on = tab == selected
				Column(
					Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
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

/** The sheets over everything: a headache's, an alarm's. */
@Composable
private fun Sheets(app: App, nav: Nav) {
	val sheet = nav.sheet
	AnimatedVisibility(sheet != null, enter = fadeIn(), exit = fadeOut()) {
		Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null) { nav.sheet = null })
	}
	AnimatedVisibility(sheet != null, Modifier.fillMaxSize(), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
		Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
			var last by remember { mutableStateOf(sheet) }
			if (sheet != null) last = sheet
			Column(
				Modifier.fillMaxWidth().heightIn(max = 680.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Theme.colors.surface)
					.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 20.dp),
			) {
				Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3))
				when (val shown = last) {
					is Sheet.Headache -> key(shown) { HeadacheSheet(app, nav, shown.entry) }
					is Sheet.Alarm -> key(shown) { AlarmSheet(app, nav, shown.alarm) }
					is Sheet.Eat -> key(shown) { EatSheet(app, nav, shown.ref) }
					null -> Unit
				}
			}
		}
	}
}
