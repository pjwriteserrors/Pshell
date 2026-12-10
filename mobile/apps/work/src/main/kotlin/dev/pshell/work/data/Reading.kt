package dev.pshell.work.data

import java.security.MessageDigest
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * The fast reader's rules as core/services/Reader.qml has them, so the phone
 * and the PC read alike: the words, the letter the eye rests on, how long a
 * word stays, a text's id and title.
 */
object Reading {
	val speeds = listOf(250, 300, 400, 500)
	private val space = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
	private val sentenceEnd = Regex("[.!?…][\"'“”„»«)\\]]*$")
	private val clauseEnd = Regex("[,;:–—][\"'“”„»«)\\]]*$")

	fun letter(character: Char) = character.lowercase() != character.uppercase() || character in '0'..'9'

	fun spoken(word: String) = word.any(::letter)

	fun words(text: String): List<String> {
		val words = ArrayList<String>()
		for (token in text.replace("\u00AD", "").split(space)) {
			if (token.isEmpty()) continue
			// a dash on its own stays with the word before it
			if (words.isNotEmpty() && !spoken(token)) words[words.lastIndex] = words.last() + " " + token
			else words.add(token)
		}
		return words
	}

	/** the letter the eye rests on: a little left of the middle; quotes and brackets around the word do not count */
	fun pivot(word: String): Int {
		var start = 0
		while (start < word.length && !letter(word[start])) start += 1
		if (start >= word.length) return 0
		var end = word.length
		while (end > start && !letter(word[end - 1])) end -= 1
		val length = end - start
		return start + when {
			length <= 1 -> 0
			length <= 5 -> 1
			length <= 9 -> 2
			length <= 13 -> 3
			else -> 4
		}
	}

	fun endsSentence(word: String) = sentenceEnd.containsMatchIn(word)

	/** how long a word stays, in milliseconds */
	fun duration(word: String, wpm: Int, punctuation: Boolean = true): Long {
		var factor = 1.0
		if (punctuation) {
			if (endsSentence(word)) factor = 2.2
			else if (clauseEnd.containsMatchIn(word)) factor = 1.5
		}
		// a long word takes longer to take in
		if (word.length > 9) factor += min(0.6, (word.length - 9) * 0.06)
		return (60_000.0 / wpm.coerceIn(100, 1000) * factor).roundToLong()
	}

	/** a text is known by its words, on the PC alike (Qt.md5) */
	fun id(words: List<String>): String =
		"r-" + MessageDigest.getInstance("MD5").digest(words.joinToString(" ").toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

	/** its first line, cut at a word */
	fun title(text: String): String {
		val line = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().replace(space, " ")
		if (line.length <= 60) return line
		val cut = line.take(60)
		val at = cut.lastIndexOf(' ')
		return (if (at > 20) cut.take(at) else cut).trimEnd { it.isWhitespace() || it in ",;:.–—-" } + "…"
	}

	/** where ten words back is */
	fun back(index: Int, by: Int = 10) = (index - by).coerceAtLeast(0)

	/** minutes the words from [index] on still take, rounded, at least one */
	fun minutesLeft(count: Int, index: Int, wpm: Int): Int = Math.round((count - index).coerceAtLeast(0) / wpm.coerceAtLeast(1).toDouble()).toInt().coerceAtLeast(1)

	/** "1 240" */
	fun number(value: Int): String = "%,d".format(java.util.Locale.ROOT, value).replace(',', '\u00A0')
}

/** A text being read, as the `progress` collection keeps it (`kind: read`, the text as document). */
data class ReadText(val id: String, val title: String, val text: String, val index: Int, val count: Int, val wpm: Int, val at: Long) {
	val finished get() = count > 0 && index >= count - 1
	val progress get() = if (count > 1) index.toFloat() / (count - 1) else 0f
}

/** The notes' grid: two columns, a long note over both; the order stays as far as it can. */
object NoteGrid {
	data class Row(val notes: List<Note>, val wide: Boolean)

	fun wide(note: Note) = note.body.trim().length > 110

	fun rows(notes: List<Note>): List<Row> {
		val rows = ArrayList<Row>()
		var waiting: Note? = null
		for (note in notes) {
			when {
				wide(note) -> rows += Row(listOf(note), true)
				waiting == null -> waiting = note
				else -> {
					rows += Row(listOf(waiting, note), false)
					waiting = null
				}
			}
		}
		waiting?.let { rows += Row(listOf(it), false) }
		return rows
	}
}
