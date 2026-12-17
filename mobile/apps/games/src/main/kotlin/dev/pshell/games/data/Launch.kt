package dev.pshell.games.data

import dev.pshell.lib.ui.tr

/**
 * Playing a game of a PC, step by step (docs/games-app.md "Play here"):
 * the PC awake (woken through pcore when it sleeps, with Sunshine when it is
 * for the phone), the game started there (the phone daemon's `games launch`,
 * game mode comes on with its window), then – to play here – Sunshine and
 * Moonlight with the desktop the game is on. Pure: what is done is [Ops].
 */
class Launch(val pcName: String, val stream: Boolean, private val changed: (List<Step>) -> Unit = {}) {
	enum class Kind { Awake, Game, Sunshine, Moonlight }
	enum class Phase { Todo, Current, Done, Failed }

	data class Step(val kind: Kind, val phase: Phase, val note: String = "")

	/** What the game's start said. */
	data class Started(val via: String, val gamemode: Boolean)

	interface Ops {
		/** up as far as pcore and the link know, and linked */
		suspend fun awake(): Boolean

		/** woken ([stream]: Sunshine with it) and waited for until it is linked; false when it did not come */
		suspend fun wake(stream: Boolean): Boolean

		/** the game started on the PC; a failure throws with what to say */
		suspend fun start(): Started

		/** Sunshine runs (started when not), waited for */
		suspend fun sunshine(): Boolean

		/** Moonlight knows the phone (paired) */
		fun paired(): Boolean

		/** Moonlight opened with the PC's desktop; false when it could not */
		suspend fun open(): Boolean
	}

	sealed interface Result {
		data object Done : Result

		/** waits for the pairing PIN before Moonlight */
		data object Pair : Result
		data class Failed(val kind: Kind, val message: String) : Result
	}

	var steps: List<Step> = Kind.entries.filter { stream || it == Kind.Awake || it == Kind.Game }.map { Step(it, Phase.Todo) }
		private set

	private fun set(kind: Kind, phase: Phase, note: String = "") {
		steps = steps.map { if (it.kind == kind) Step(kind, phase, note) else it }
		changed(steps)
	}

	fun phase(kind: Kind) = steps.firstOrNull { it.kind == kind }?.phase

	suspend fun run(ops: Ops): Result {
		if (ops.awake()) set(Kind.Awake, Phase.Done)
		else {
			set(Kind.Awake, Phase.Current, tr("waking"))
			if (!ops.wake(stream)) {
				set(Kind.Awake, Phase.Failed, tr("did not wake"))
				return Result.Failed(Kind.Awake, tr("%s did not wake", pcName))
			}
			set(Kind.Awake, Phase.Done, tr("woken"))
		}
		set(Kind.Game, Phase.Current, tr("starting"))
		val started = try {
			ops.start()
		} catch (error: kotlinx.coroutines.CancellationException) {
			throw error
		} catch (error: Exception) {
			val message = error.message?.takeIf { it.isNotBlank() } ?: tr("The game did not start")
			set(Kind.Game, Phase.Failed)
			return Result.Failed(Kind.Game, message)
		}
		set(Kind.Game, Phase.Done, if (started.gamemode) tr("game mode on") else started.via)
		if (!stream) return Result.Done
		return connect(ops)
	}

	/** Sunshine and Moonlight (again, after pairing or a Moonlight that did not open). */
	suspend fun connect(ops: Ops): Result {
		if (phase(Kind.Sunshine) != Phase.Done) {
			set(Kind.Sunshine, Phase.Current, tr("starting"))
			if (!ops.sunshine()) {
				set(Kind.Sunshine, Phase.Failed, tr("not running"))
				return Result.Failed(Kind.Sunshine, tr("Sunshine is not running"))
			}
			set(Kind.Sunshine, Phase.Done)
		}
		if (!ops.paired()) return Result.Pair
		set(Kind.Moonlight, Phase.Current)
		if (!ops.open()) {
			set(Kind.Moonlight, Phase.Failed)
			return Result.Failed(Kind.Moonlight, tr("Moonlight did not open"))
		}
		set(Kind.Moonlight, Phase.Done)
		return Result.Done
	}
}
