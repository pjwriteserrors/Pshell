package dev.pshell.games.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.Glyph
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pshell.games.App
import dev.pshell.games.data.Game
import dev.pshell.games.data.Launch
import dev.pshell.lib.stream.Moonlight
import dev.pshell.lib.stream.PairRow
import dev.pshell.lib.stream.StepRow
import dev.pshell.lib.stream.Stream
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.Segmented
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Screen 3: playing a game – its PC woken when it sleeps, the game started
 * there, then (to play here) Sunshine and the hand-over to Moonlight with the
 * PC's desktop, where the game is (`:lib:stream`, as Remote does).
 */
@Composable
fun PlaySheet(app: App, shell: Shell, play: Play, onChange: (Play) -> Unit, onDismiss: () -> Unit) {
	val repo = app.repo
	val library by repo.library.collectAsState()
	val game = library.game(play.key)
	if (game == null) {
		LaunchedEffect(Unit) { onDismiss() }
		return
	}
	// the PC is picked here: a game on more than one PC waits for Start
	val copies = library.copies(game)
	val waiting = copies.size > 1 && !play.chosen
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val moonlight = remember { Moonlight.installed(context) }
	val name = game.pc
	val pcs by repo.pcs.collectAsState()
	val pcId = pcs.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id.orEmpty()
	val stream = remember(game.key, pcId) {
		Stream(repo.power, pcId, repo.prefs, { repo.pcOf(name)?.awake }, { name }, repo::say)
	}
	var steps by remember(play) { mutableStateOf(Launch(name, play.stream).steps) }
	val launch = remember(play) { Launch(name, play.stream) { steps = it } }
	var result by remember(play) { mutableStateOf<Launch.Result?>(null) }
	var pin by remember { mutableStateOf("") }
	val ops = remember(play, stream) { ops(app, shell, game, stream, play.stream) }

	fun react(outcome: Launch.Result) {
		result = outcome
		when (outcome) {
			is Launch.Result.Failed -> repo.say(outcome.message)
			Launch.Result.Done -> scope.launch {
				if (!play.stream) repo.say(tr("%1\$s started on %2\$s", game.name, name))
				delay(if (play.stream) 400 else 1_200)
				onDismiss()
			}
			Launch.Result.Pair -> {}
		}
	}

	LaunchedEffect(play) { if (!waiting) react(launch.run(ops)) }

	val controller = remember(play) { if (play.stream) controller() else null }
	KitSheet(onDismiss, game.name) {
		if (copies.size > 1) Segmented(
			copies.map { it.pc }, copies.indexOfFirst { it.key == game.key }.coerceAtLeast(0),
			{ index -> if (waiting) onChange(Play(copies[index].key, play.stream)) }, Modifier.fillMaxWidth().padding(bottom = 6.dp),
		)
		if (play.stream) Row(
			Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
				.background(if (controller != null) Theme.colors.surface2 else Theme.colors.amber.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 10.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph(if (controller != null) "controller_classic_outline" else "alert_circle_outline", 20f, if (controller != null) Theme.colors.primary else Theme.colors.amber)
			Text(controller ?: tr("No controller connected"), color = Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1)
		}
		Column(Modifier.padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 18.dp)) {
			for (step in steps) {
				val phase = when (step.phase) {
					Launch.Phase.Todo -> Stream.Phase.Todo
					Launch.Phase.Current -> Stream.Phase.Current
					Launch.Phase.Done -> Stream.Phase.Done
					Launch.Phase.Failed -> Stream.Phase.Failed
				}
				when (step.kind) {
					Launch.Kind.Awake -> StepRow(tr("%s awake", name), phase, step.note)
					Launch.Kind.Game -> StepRow(tr("Game started"), phase, step.note)
					Launch.Kind.Sunshine -> StepRow("Sunshine", phase, step.note)
					Launch.Kind.Moonlight -> {
						if (result == Launch.Result.Pair) {
							StepRow(tr("Paired"), Stream.Phase.Todo, onClick = {
								stream.markPaired()
								scope.launch { react(launch.connect(ops)) }
							})
							PairRow(pin, { pin = it }, {
								scope.launch {
									if (stream.pair(pin)) {
										pin = ""
										react(launch.connect(ops))
									}
								}
							}, if (moonlight) ({ Moonlight.open(context)?.let(shell::start) }) else null)
						}
						StepRow(if (moonlight) tr("Opening Moonlight") else "Moonlight", phase, icon = "open_in_new")
					}
				}
			}
		}
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Btn(tr("Cancel"), onDismiss, Modifier.weight(1f), primary = false, height = 52.dp, size = 15f)
			val failed = result as? Launch.Result.Failed
			when {
				waiting -> Btn(tr("Start"), { onChange(play.copy(chosen = true)) }, Modifier.weight(1f), icon = "play", height = 52.dp, size = 15f)
				failed != null && (failed.kind == Launch.Kind.Awake || failed.kind == Launch.Kind.Game) ->
					Btn(tr("Again"), { result = null; scope.launch { react(launch.run(ops)) } }, Modifier.weight(1f), height = 52.dp, size = 15f)
				!play.stream -> {}
				!moonlight -> Btn(tr("Install Moonlight"), { shell.start(Moonlight.install(context)) }, Modifier.weight(1f), icon = "download", height = 52.dp, size = 15f)
				else -> Btn(tr("Connect"), { scope.launch { react(launch.connect(ops)) } }, Modifier.weight(1f), icon = "cast_connected", height = 52.dp, size = 15f,
					enabled = launch.phase(Launch.Kind.Game) == Launch.Phase.Done && !stream.opening && launch.phase(Launch.Kind.Sunshine) != Launch.Phase.Current)
			}
		}
	}
}

/** The steps as the app takes them: pcore's power, the link, `:lib:stream`. */
private fun ops(app: App, shell: Shell, game: Game, stream: Stream, here: Boolean) = object : Launch.Ops {
	private val repo = app.repo
	private fun pc() = repo.pcOf(game.pc)

	// signed in is enough: without the link pcore relays the start (Repo.start)
	private fun ready() = pc()?.linked == true || repo.power.look(pc()?.id.orEmpty())?.session == true

	override suspend fun awake(): Boolean {
		repo.power.refresh()
		return ready()
	}

	override suspend fun wake(stream: Boolean): Boolean {
		if (pc()?.id.isNullOrEmpty()) return false
		return sunshineOn(stream)
	}

	private suspend fun sunshineOn(wanted: Boolean): Boolean = stream.wake(wanted) { ready() }

	override suspend fun start(): Launch.Started = repo.start(game, here)

	override suspend fun sunshine(): Boolean = stream.startSunshine()

	override fun paired(): Boolean = stream.paired

	override suspend fun open(): Boolean {
		val launch = stream.connect(Moonlight.DESKTOP) ?: return false
		return shell.start(Moonlight.intent(launch))
	}
}

/** the name of a game controller connected to the phone, null when there is none */
private fun controller(): String? = android.view.InputDevice.getDeviceIds().asSequence()
	.mapNotNull { android.view.InputDevice.getDevice(it) }
	.firstOrNull { device ->
		val sources = device.sources
		!device.isVirtual && (sources and android.view.InputDevice.SOURCE_GAMEPAD == android.view.InputDevice.SOURCE_GAMEPAD ||
			sources and android.view.InputDevice.SOURCE_JOYSTICK == android.view.InputDevice.SOURCE_JOYSTICK)
	}?.name
