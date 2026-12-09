package dev.pshell.rhymes.engine

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream

/**
 * A pronunciation: ARPAbet phones, vowels carrying their stress (0 none, 1 primary,
 * 2 secondary): "trucks" → `[T, R, AH1, K, S]`.
 */
typealias Pron = List<String>

/**
 * How English words sound: the CMU Pronouncing Dictionary and how often words are
 * used, the port of `scripts/rhymes/phonetics.py`.
 *
 * Everything comes from the asset `rhymes/dict.bin` (made by `dict.gradle.kts`). It
 * stays in a few flat arrays (about 6 MB of heap): words are found by a binary search over
 * their UTF-8 bytes, phones are byte codes. There is no espeak on the phone: a word the
 * dictionary does not know has no pronunciation ([guess] does nothing).
 */
class Phonetics private constructor(
	private val phoneNames: Array<String>,
	private val wordBytes: ByteArray,
	private val wordOff: IntArray,
	private val ranks: CharArray,
	private val pronStart: IntArray,
	private val phoneOff: IntArray,
	private val phones: ByteArray,
	private val byRank: IntArray,
) {
	/** How many words the asset holds (dictionary and usage list together). */
	val size: Int get() = ranks.size

	/** Whether the dictionary has the word itself (no rules applied). */
	fun known(word: String): Boolean = has(normal(word))

	/** Every way the word is said, the dictionary's first; with the rules for goin', mix's and kids'. */
	fun prons(word: String): List<Pron> {
		val w = normal(word)
		if (w.isEmpty()) return emptyList()
		at(w).let { if (it.isNotEmpty()) return it }
		at(w.trim('\'')).let { if (it.isNotEmpty()) return it }
		// goin' → going, said with an N
		if (w.endsWith("in'")) {
			val full = at(w.trimEnd('\'') + "g")
			if (full.isNotEmpty()) {
				return full.map { pron -> pron.mapIndexed { i, p -> if (p != "NG" || i < pron.size - 1) p else "N" } }
			}
		}
		if (w.endsWith("'s") && has(w.dropLast(2))) {
			return at(w.dropLast(2)).map { pron ->
				pron + if (pron.lastOrNull() !in setOf("S", "Z", "SH", "CH")) listOf("Z") else listOf("AH0", "Z")
			}
		}
		if (w.endsWith("s'") && has(w.dropLast(1))) return at(w.dropLast(1))
		return emptyList()
	}

	/** The usual pronunciation, empty when the word is unknown: `pron("mix")` → `[M, IH1, K, S]`. */
	fun pron(word: String): Pron = prons(word).firstOrNull() ?: emptyList()

	/** The word's place in the list of the most used words (0 the most used), 99999 when not in it. */
	fun usage(word: String): Int {
		val id = find(normal(word))
		return if (id < 0 || ranks[id] == NONE) 99999 else ranks[id].code
	}

	/** espeak-ng asks how unknown words sound on the PC; there is none on the phone. */
	@Suppress("UNUSED_PARAMETER")
	fun guess(words: Iterable<String>) {}

	/** The listed words the dictionary knows, the most used first (what `ph.rank if w in ph.words` gives). */
	internal fun rankedKnown(): List<String> =
		byRank.filter { pronStart[it + 1] > pronStart[it] }.map { word(it) }

	/** Whether the usage list has exactly this spelling. */
	internal fun ranked(word: String): Boolean {
		val id = find(word)
		return id >= 0 && ranks[id] != NONE
	}

	private fun has(word: String): Boolean {
		val id = find(word)
		return id >= 0 && pronStart[id + 1] > pronStart[id]
	}

	private fun at(word: String): List<Pron> {
		val id = find(word)
		if (id < 0) return emptyList()
		val from = pronStart[id]
		val to = pronStart[id + 1]
		if (from == to) return emptyList()
		return (from until to).map { j -> (phoneOff[j] until phoneOff[j + 1]).map { phoneNames[phones[it].toInt() and 0xFF] } }
	}

	private fun word(id: Int): String = String(wordBytes, wordOff[id], wordOff[id + 1] - wordOff[id], Charsets.UTF_8)

	private fun find(word: String): Int {
		if (word.isEmpty()) return -1
		val key = word.encodeToByteArray()
		var lo = 0
		var hi = ranks.size - 1
		while (lo <= hi) {
			val mid = (lo + hi) ushr 1
			val c = compare(mid, key)
			when {
				c < 0 -> lo = mid + 1
				c > 0 -> hi = mid - 1
				else -> return mid
			}
		}
		return -1
	}

	private fun compare(id: Int, key: ByteArray): Int {
		val from = wordOff[id]
		val len = wordOff[id + 1] - from
		val n = minOf(len, key.size)
		for (i in 0 until n) {
			val a = wordBytes[from + i].toInt() and 0xFF
			val b = key[i].toInt() and 0xFF
			if (a != b) return a - b
		}
		return len - key.size
	}

	companion object {
		private const val NONE = '￿'

		/** The asset's path inside the APK's assets. */
		const val ASSET = "rhymes/dict.bin"

		val VOWELS = setOf("AA", "AE", "AH", "AO", "AW", "AY", "EH", "ER", "EY", "IH", "IY", "OW", "OY", "UH", "UW")

		/** Sounds that are near each other at the end of a word: a slant rhyme. */
		val CLASSES = mapOf(
			"P" to "stop", "B" to "stop", "T" to "stop", "D" to "stop", "K" to "stop", "G" to "stop",
			"M" to "nasal", "N" to "nasal", "NG" to "nasal",
			"F" to "fric", "V" to "fric", "TH" to "fric", "DH" to "fric", "S" to "sib", "Z" to "sib", "SH" to "sib", "ZH" to "sib",
			"CH" to "aff", "JH" to "aff", "HH" to "h", "L" to "liq", "R" to "liq", "W" to "glide", "Y" to "glide",
		)

		/** A word in a line of lyrics (ASCII letters and digits, with ' or ’ inside or around). */
		val WORD = Regex("[A-Za-z0-9]+(?:['’][A-Za-z]+)*['’]?|['’][A-Za-z]+")

		/** Reads the dictionary asset (made by `dict.gradle.kts`); the stream is read to its end, not closed. */
		fun load(input: InputStream): Phonetics {
			val data = DataInputStream(if (input is BufferedInputStream) input else BufferedInputStream(input, 1 shl 16))
			val magic = ByteArray(4).also { data.readFully(it) }
			require(String(magic, Charsets.US_ASCII) == "RHY1") { "not a rhymes dictionary" }
			val phoneNames = Array(data.readUnsignedByte()) {
				String(ByteArray(data.readUnsignedByte()).also { b -> data.readFully(b) }, Charsets.US_ASCII).intern()
			}
			val n = data.readInt()
			val lengths = ByteArray(n).also { data.readFully(it) }
			val wordOff = IntArray(n + 1)
			for (i in 0 until n) wordOff[i + 1] = wordOff[i] + (lengths[i].toInt() and 0xFF)
			val wordBytes = ByteArray(wordOff[n]).also { data.readFully(it) }
			val rankBytes = ByteArray(n * 2).also { data.readFully(it) }
			val ranks = CharArray(n) { ((rankBytes[it * 2].toInt() and 0xFF shl 8) or (rankBytes[it * 2 + 1].toInt() and 0xFF)).toChar() }
			val counts = ByteArray(n).also { data.readFully(it) }
			val pronStart = IntArray(n + 1)
			for (i in 0 until n) pronStart[i + 1] = pronStart[i] + (counts[i].toInt() and 0xFF)
			val prons = data.readInt()
			require(prons == pronStart[n]) { "broken rhymes dictionary" }
			val pronLengths = ByteArray(prons).also { data.readFully(it) }
			val phoneOff = IntArray(prons + 1)
			for (i in 0 until prons) phoneOff[i + 1] = phoneOff[i] + (pronLengths[i].toInt() and 0xFF)
			val phoneCount = data.readInt()
			require(phoneCount == phoneOff[prons]) { "broken rhymes dictionary" }
			val phones = ByteArray(phoneCount).also { data.readFully(it) }
			// the listed words by their rank (ranks are line numbers, so no two are the same)
			val slots = IntArray(0xFFFF) { -1 }
			for (i in 0 until n) if (ranks[i] != NONE) slots[ranks[i].code] = i
			val byRank = slots.filter { it >= 0 }.toIntArray()
			return Phonetics(phoneNames, wordBytes, wordOff, ranks, pronStart, phoneOff, phones, byRank)
		}

		/** Reads the dictionary from a file (the JVM tests read the build's asset). */
		fun load(file: File): Phonetics = file.inputStream().use { load(it) }

		/** Lower case, ’ as '. */
		fun normal(word: String): String = word.lowercase().replace('’', '\'')

		/** Whether the phone is a vowel (it carries a stress digit). */
		fun vowel(phone: String): Boolean = phone.isNotEmpty() && phone.last().isDigit()

		/** The phone without its stress: "AH1" → "AH". */
		fun base(phone: String): String = phone.trimEnd('0', '1', '2')

		fun vowelsOf(pron: Pron): List<String> = pron.filter(::vowel)

		fun syllables(pron: Pron): Int = pron.count(::vowel)

		fun stresses(pron: Pron): List<Int> = pron.filter(::vowel).map { it.last().digitToInt() }

		/** The rhyming part: from the last stressed vowel to the end, stress left out. */
		fun tail(pron: Pron): List<String> {
			val marks = pron.indices.filter { vowel(pron[it]) }
			if (marks.isEmpty()) return pron.takeLast(2)
			val start = marks.lastOrNull { pron[it].endsWith("1") }
				?: marks.lastOrNull { pron[it].endsWith("2") }
				?: marks.last()
			return pron.subList(start, pron.size).map(::base)
		}

		/** The sounds after the last vowel. */
		fun coda(pron: Pron): List<String> {
			val i = pron.indexOfLast(::vowel)
			return pron.subList(i + 1, pron.size).toList()
		}

		/** Each phone by the kind of sound it is (stop, nasal, sib …), for slant rhymes. */
		fun codaClass(phones: List<String>): List<String> = phones.map { CLASSES[it] ?: it }
	}
}
