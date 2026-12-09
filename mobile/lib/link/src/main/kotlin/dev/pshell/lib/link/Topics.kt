package dev.pshell.lib.link

/**
 * Who wants which topic of which PC, counted: a topic is subscribed when the
 * first asks for it and dropped when the last lets go. The base app's link
 * and the feature apps' client keep one each.
 */
class Topics {
	private val counts = HashMap<String, HashMap<String, Int>>()

	/** Counts [topics] of [pc] once more; the ones nobody wanted before. */
	@Synchronized
	fun add(pc: String, topics: Collection<String>): List<String> {
		val mine = counts.getOrPut(pc) { HashMap() }
		return topics.distinct().filter { topic ->
			val before = mine[topic] ?: 0
			mine[topic] = before + 1
			before == 0
		}
	}

	/** Counts [topics] of [pc] once less; the ones nobody wants any more. */
	@Synchronized
	fun remove(pc: String, topics: Collection<String>): List<String> {
		val mine = counts[pc] ?: return emptyList()
		val gone = topics.distinct().filter { topic ->
			val before = mine[topic] ?: return@filter false
			if (before <= 1) mine.remove(topic) else mine[topic] = before - 1
			before <= 1
		}
		if (mine.isEmpty()) counts.remove(pc)
		return gone
	}

	@Synchronized
	fun of(pc: String): Set<String> = counts[pc]?.keys?.toSet().orEmpty()

	/** every PC with what is wanted of it */
	@Synchronized
	fun all(): Map<String, Set<String>> = counts.mapValues { it.value.keys.toSet() }

	@Synchronized
	fun clear() = counts.clear()
}
