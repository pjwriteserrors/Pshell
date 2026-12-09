package dev.pshell.streams.data

/** What the player decides on its own (tested without a player). */
object Playback {
	/** SponsorBlock's kinds that are jumped over without asking; intro and outro get a button. */
	val SKIPPED = setOf("sponsor", "selfpromo", "interaction")

	/** Where to start: the moment asked for, else where it was left (not a finished one). */
	fun start(progress: Progress?, at: Double?): Double = when {
		at != null -> at.coerceAtLeast(0.0)
		progress == null || progress.watched -> 0.0
		progress.dur > 0 && progress.pos / progress.dur >= Progress.WATCHED -> 0.0
		progress.pos < 10 -> 0.0
		else -> (progress.pos - 3).coerceAtLeast(0.0)
	}

	/** Inside a segment that is skipped: where it ends; null otherwise. [done] holds those skipped already (a jump back stays). */
	fun skip(position: Double, segments: List<Segment>, done: MutableSet<Segment>): Double? {
		val inside = segments.firstOrNull { it.category in SKIPPED && position >= it.start && position < it.end - 0.5 && it !in done } ?: return null
		done += inside
		return inside.end
	}

	/** The intro to offer skipping: the PC's mark, else SponsorBlock's. */
	fun intro(marks: Marks?, segments: List<Segment>): ClosedFloatingPointRange<Double>? =
		marks?.intro ?: segments.firstOrNull { it.category == "intro" }?.let { it.start..it.end }

	fun outro(marks: Marks?, segments: List<Segment>): ClosedFloatingPointRange<Double>? =
		marks?.outro ?: segments.firstOrNull { it.category == "outro" }?.let { it.start..it.end }

	fun silent(position: Double, marks: Marks?): Boolean = marks?.silences?.any { position >= it.start && position < it.endInclusive } == true

	/** What plays next: the next of tonight's list when this was on it, else (with auto next) the next episode of its series. */
	fun next(snapshot: Snapshot, video: String, today: String): String? {
		val list = Tonight.of(snapshot, today, watchedToo = true).map { it.id }
		val index = list.indexOf(video)
		// an evening that was planned ends where it was planned to
		if (index >= 0) return list.drop(index + 1).firstOrNull { it != video && snapshot.progress[it]?.watched != true }
		if (!snapshot.settings.autoNext) return null
		val series = snapshot.episodeById[video]?.first ?: return null
		return Ordering.after(series, video, snapshot.progress)?.id
	}
}
