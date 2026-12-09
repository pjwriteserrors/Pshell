package dev.pshell.rhymes.data

/**
 * Line starts that survive merged words (docs/rhymes-app.md › timed): a time
 * goes with the text of its line, and is matched again to the lines as they
 * are now – the same lines in the same order (a longest common subsequence,
 * like difflib on the PC), the rest without a time.
 */
object Timed {
	fun align(timed: List<Pair<String, LineTime?>>, lines: List<String>): List<LineTime?> {
		val out = MutableList<LineTime?>(lines.size) { null }
		if (timed.isEmpty() || lines.isEmpty()) return out
		// the plain case: the words did not move
		if (timed.size == lines.size && timed.indices.all { timed[it].first == lines[it] }) return timed.map { it.second }.toMutableList()
		for ((from, to) in matches(timed.map { it.first }, lines)) out[to] = timed[from].second
		return out
	}

	/** Pairs of indexes (a, b) of equal lines in order, as many as can be. */
	fun matches(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
		val n = a.size
		val m = b.size
		val table = Array(n + 1) { IntArray(m + 1) }
		for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
			table[i][j] = if (a[i] == b[j]) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])
		}
		val out = ArrayList<Pair<Int, Int>>()
		var i = 0
		var j = 0
		while (i < n && j < m) {
			when {
				a[i] == b[j] -> {
					out += i to j
					i += 1
					j += 1
				}
				table[i + 1][j] >= table[i][j + 1] -> i += 1
				else -> j += 1
			}
		}
		return out
	}

	/**
	 * The starts after an edit made here: lines before and after what changed
	 * keep theirs; lines changed one for one keep theirs (a word fixed); a line
	 * cut in two keeps it on its first half; lines taken out take theirs along.
	 */
	fun carry(old: List<String>, times: List<LineTime?>, new: List<String>): List<LineTime?> {
		var prefix = 0
		while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix += 1
		var suffix = 0
		while (suffix < old.size - prefix && suffix < new.size - prefix && old[old.size - 1 - suffix] == new[new.size - 1 - suffix]) suffix += 1
		val out = MutableList<LineTime?>(new.size) { null }
		for (i in 0 until prefix) out[i] = times.getOrNull(i)
		for (k in 0 until suffix) out[new.size - 1 - k] = times.getOrNull(old.size - 1 - k)
		val oldMiddle = old.size - prefix - suffix
		val newMiddle = new.size - prefix - suffix
		when {
			oldMiddle == newMiddle -> for (k in 0 until newMiddle) out[prefix + k] = times.getOrNull(prefix + k)
			oldMiddle == 1 && newMiddle > 1 -> out[prefix] = times.getOrNull(prefix)
			oldMiddle > 1 && newMiddle == 1 -> out[prefix] = (prefix until prefix + oldMiddle).firstNotNullOfOrNull { times.getOrNull(it) }
		}
		return out
	}

	/** The record's `timed`: each line with its start. */
	fun pairs(lines: List<String>, times: List<LineTime?>): List<List<Any?>> =
		lines.mapIndexed { index, line -> listOf(line, LineTime.json(times.getOrNull(index))) }
}
