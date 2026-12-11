package dev.pshell.health.data

import dev.pshell.health.train.Coaching
import dev.pshell.health.watch.Duties
import dev.pshell.health.watch.Link
import dev.pshell.zepp.Buzz
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The watch during a workout: its live heart rate (null when there is none)
 * and a buzz at the end of a rest. The session asks [Coach.hr]; without a watch
 * it is [None] and everything works without heart rate.
 */
interface LiveHr {
	val bpm: StateFlow<Int?>

	fun start()

	fun stop()

	fun buzz(kind: Buzz.Kind)

	/** The workout on the watch's music screen; null gives it back to what plays. */
	fun line(line: Coaching.WatchLine?)

	object None : LiveHr {
		override val bpm: StateFlow<Int?> = MutableStateFlow(null)
		override fun start() {}
		override fun stop() {}
		override fun buzz(kind: Buzz.Kind) {}
		override fun line(line: Coaching.WatchLine?) {}
	}

	/** The watch's link: live heart rate is ref-counted there (one stop per start); null for the first ~20 s. */
	object Watch : LiveHr {
		override val bpm: StateFlow<Int?> get() = Link.heartRate
		override fun start() = Link.liveHeartRate(true)
		override fun stop() = Link.liveHeartRate(false)
		override fun buzz(kind: Buzz.Kind) = Link.buzz(kind)
		override fun line(line: Coaching.WatchLine?) = Duties.coachLine(line)
	}
}

/** What the workout uses (a test can put [LiveHr.None] here). */
object Coach {
	@Volatile var hr: LiveHr = LiveHr.Watch

	/** While a workout runs with the watch: a music button of the watch, true when it took it ([Coaching.button]). */
	@Volatile var button: ((String) -> Boolean)? = null
}
