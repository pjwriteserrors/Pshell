package dev.pshell.health.data

import androidx.compose.runtime.snapshotFlow
import dev.pshell.health.train.Coaching
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.PcState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The PCs as the workout's coach (`features.coach_pc`, docs/health-app.md):
 * every change of the session goes to the linked, unlocked PCs whose
 * `train-coach` plugin is on (`train.coach`, the heart rate at most every
 * [HR_GAP]), at least every [KEEP] so the PC knows it still runs, `train.end`
 * at the end. The PC's buttons come back as the `train` event `action` and
 * reach [act] on the main thread. [shown]: a PC's shell shows it.
 */
class PcCoach(
	private val core: CoreConnection,
	private val scope: CoroutineScope,
	private val session: String,
	/** read in a snapshot: what changes the picture (not the clock) */
	private val key: () -> Any,
	private val view: () -> Coaching.View,
	private val act: (Coaching.Action) -> Unit,
) {
	private val _shown = MutableStateFlow(false)
	val shown: StateFlow<Boolean> = _shown
	private val sent = HashSet<String>()
	private val listening = HashMap<String, Job>()
	private val wake = Channel<Unit>(Channel.CONFLATED)
	private var jobs: List<Job> = emptyList()

	fun start() {
		jobs = listOf(
			scope.launch(Dispatchers.Main) { snapshotFlow(key).collect { wake.trySend(Unit) } },
			scope.launch(Dispatchers.Main) {
				var last = 0L
				Coach.hr.bpm.collect {
					val now = System.currentTimeMillis()
					if (now - last >= HR_GAP) {
						last = now
						wake.trySend(Unit)
					}
				}
			},
			scope.launch {
				while (true) {
					delay(KEEP)
					wake.trySend(Unit)
				}
			},
			scope.launch { core.pcs.collect { wake.trySend(Unit) } },
			// one thread for the sends and the bookkeeping: the main one (calls only wait)
			scope.launch(Dispatchers.Main) {
				for (unit in wake) push()
			},
		)
	}

	private suspend fun push() {
		val args = json(view().payload()) as JsonObject
		var any = false
		for (pc in targets(core.pcs.value)) {
			if (pc.id !in listening) listening[pc.id] = listen(pc.id)
			val answer = runCatching { core.call(pc.id, "train", "coach", args, timeoutSeconds = 8) }.getOrNull() ?: continue
			sent += pc.id
			if (answer["shown"].bool) any = true
		}
		_shown.value = any
	}

	private fun listen(pc: String): Job = scope.launch {
		core.events(pc, "train").collect { event ->
			if (event.name != "action" || event.data["id"].str != session) return@collect
			val action = Coaching.Action.of(event.data["action"].str) ?: return@collect
			withContext(Dispatchers.Main) { act(action) }
		}
	}

	/** The end: the PCs that showed it close it. */
	fun stop() {
		jobs.forEach { it.cancel() }
		listening.values.forEach { it.cancel() }
		listening.clear()
		_shown.value = false
		val shownOn = sent.toList()
		if (shownOn.isEmpty()) return
		scope.launch(NonCancellable) {
			val args = JsonObject(mapOf("id" to JsonPrimitive(session)))
			for (pc in shownOn) runCatching { core.call(pc, "train", "end", args, timeoutSeconds = 8) }
		}
	}

	companion object {
		const val HR_GAP = 5_000L
		const val KEEP = 60_000L

		/** Where the coach shows: linked, the plugin on, not locked (nobody looks at a locked one). */
		fun targets(pcs: List<PcState>): List<PcState> = pcs.filter { it.linked && it.on("train-coach") && it.locked != true }

		/**
		 * "Show on the PC" for a card: {name, rarity (common … mythic), sub,
		 * number, frame, foil, kick}, big for a few seconds on the PCs the
		 * coach would use. True when a PC's shell showed it.
		 */
		suspend fun showCard(core: CoreConnection, card: Map<String, Any?>): Boolean {
			val args = json(card.filterValues { it != null }) as JsonObject
			var shown = false
			for (pc in targets(core.pcs.value)) {
				val answer = runCatching { core.call(pc.id, "train", "card", args, timeoutSeconds = 8) }.getOrNull() ?: continue
				if (answer["shown"].bool) shown = true
			}
			return shown
		}
	}
}
