package dev.pshell.rhymes.engine

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

/** Words of one meaning: the kind ("noun", "verb", "adj" …), the words, and broader ones ("generic term"). */
data class Sense(val kind: String, val words: List<String>, val broader: List<String>)

/** What a thesaurus lookup gives: the senses, and those of their words that rhyme with the word asked for. */
data class Synonyms(val senses: List<Sense>, val rhyming: List<String>)

/**
 * LibreOffice's English thesaurus (from WordNet): words of the same meaning, by sense;
 * the port of `Thesaurus` in `scripts/rhymes/rhymes.py`.
 *
 * [datFile] is `th_en_US_v2.dat` (19 MB, fetched once from [URL] by the app, like the
 * PC). The word → place index is made once (a third of a second on a PC) and kept in [indexFile];
 * it is made again when the .dat is newer or of another size. Lookups read the .dat.
 */
class Thesaurus(private val datFile: File, private val indexFile: File) {
	private class Index(val keyBytes: ByteArray, val keyOff: IntArray, val at: IntArray)

	@Volatile private var index: Index? = null

	/** Whether the index is there (the thesaurus could be read). */
	val available: Boolean get() = index != null

	/** Reads or makes the index; false while there is no .dat. Called by [lookup]; slow the first time. */
	@Synchronized
	fun ensure(): Boolean {
		if (index != null) return true
		if (!datFile.exists()) return false
		index = runCatching { readIndex() }.getOrNull() ?: makeIndex()
		return true
	}

	/** The senses of a word, as the PC gives them: up to 14 words and 4 broader ones each, antonyms left out. */
	fun lookup(word: String): List<Sense> {
		if (!ensure()) return emptyList()
		val at = find(word.lowercase())
		if (at < 0) return emptyList()
		val asked = word.lowercase()
		val senses = ArrayList<Sense>()
		RandomAccessFile(datFile, "r").use { file ->
			val lines = LineReader(file, at.toLong())
			val head = lines.next()
			val count = head.substringAfterLast('|').trim().toIntOrNull() ?: 0
			repeat(count) {
				val parts = lines.next().split("|")
				val kind = parts[0].trim('(', ')')
				val words = ArrayList<String>()
				val broader = ArrayList<String>()
				for (p in parts.drop(1)) {
					when {
						p.endsWith(" (generic term)") -> broader.add(p.dropLast(15))
						p.endsWith(" (similar term)") -> words.add(p.dropLast(15))
						"(antonym)" in p -> continue
						p.lowercase() != asked -> words.add(NOTE.replace(p, ""))
					}
				}
				if (words.isNotEmpty() || broader.isNotEmpty()) senses.add(Sense(kind, words.take(14), broader.take(4)))
			}
		}
		return senses
	}

	/** The senses of [word], and the words of them whose last word rhymes with [rhymeWith] (the end of the line before). */
	fun synonyms(word: String, rhymeWith: String, ph: Phonetics): Synonyms {
		val senses = lookup(word)
		val rhyming = ArrayList<String>()
		if (rhymeWith.isNotEmpty()) {
			val target = ph.pron(rhymeWith)
			val tail = if (target.isNotEmpty()) Phonetics.tail(target) else emptyList()
			for (sense in senses) {
				for (w in sense.words) {
					val p = ph.pron(w.split(" ").last())
					if (p.isNotEmpty() && tail.isNotEmpty() && Phonetics.tail(p) == tail) rhyming.add(w)
				}
			}
		}
		return Synonyms(senses, rhyming)
	}

	private fun find(key: String): Int {
		val index = index ?: return -1
		val bytes = key.encodeToByteArray()
		var lo = 0
		var hi = index.at.size - 1
		while (lo <= hi) {
			val mid = (lo + hi) ushr 1
			val from = index.keyOff[mid]
			val c = java.util.Arrays.compareUnsigned(index.keyBytes, from, index.keyOff[mid + 1], bytes, 0, bytes.size)
			when {
				c < 0 -> lo = mid + 1
				c > 0 -> hi = mid - 1
				else -> return index.at[mid]
			}
		}
		return -1
	}

	// index file: "THX1", u64 size of the .dat, u32 keys, u16[keys] UTF-8 lengths, the keys (sorted), u32[keys] places
	private fun readIndex(): Index? {
		if (!indexFile.exists() || indexFile.lastModified() < datFile.lastModified()) return null
		DataInputStream(BufferedInputStream(indexFile.inputStream(), 1 shl 16)).use { data ->
			val magic = ByteArray(4).also { data.readFully(it) }
			if (String(magic, Charsets.US_ASCII) != "THX1" || data.readLong() != datFile.length()) return null
			val n = data.readInt()
			val keyOff = IntArray(n + 1)
			for (i in 0 until n) keyOff[i + 1] = keyOff[i] + data.readUnsignedShort()
			val keyBytes = ByteArray(keyOff[n]).also { data.readFully(it) }
			val at = IntArray(n) { data.readInt() }
			return Index(keyBytes, keyOff, at)
		}
	}

	private fun makeIndex(): Index {
		val first = LinkedHashMap<String, Int>()
		datFile.inputStream().use { input ->
			val line = ByteArrayOutputStream(256)
			val buffer = ByteArray(1 shl 16)
			var at = 0L
			var start = 0L
			var number = 0
			fun take() {
				val bytes = line.toByteArray()
				line.reset()
				if (number++ == 0 || bytes.isNotEmpty() && bytes[0] == '('.code.toByte()) return
				val text = String(bytes, Charsets.UTF_8)
				val word = if ('|' in text) text.substringBeforeLast('|') else ""
				first.putIfAbsent(word.lowercase(), start.toInt())
			}
			while (true) {
				val count = input.read(buffer)
				if (count < 0) break
				var from = 0
				for (i in 0 until count) {
					if (buffer[i] == '\n'.code.toByte()) {
						line.write(buffer, from, i - from)
						take()
						start = at + i + 1
						from = i + 1
					}
				}
				line.write(buffer, from, count - from)
				at += count
			}
			if (line.size() > 0) take()
		}
		val keys = first.entries.map { it.key.toByteArray(Charsets.UTF_8) to it.value }
			.filter { it.first.size <= 0xFFFF }
			.sortedWith { a, b -> java.util.Arrays.compareUnsigned(a.first, b.first) }
		val keyOff = IntArray(keys.size + 1)
		for ((i, k) in keys.withIndex()) keyOff[i + 1] = keyOff[i] + k.first.size
		val keyBytes = ByteArray(keyOff[keys.size])
		for ((i, k) in keys.withIndex()) k.first.copyInto(keyBytes, keyOff[i])
		val index = Index(keyBytes, keyOff, IntArray(keys.size) { keys[it].second })
		runCatching {
			indexFile.parentFile?.mkdirs()
			val part = File(indexFile.path + ".part")
			DataOutputStream(part.outputStream().buffered(1 shl 16)).use { out ->
				out.write("THX1".toByteArray(Charsets.US_ASCII))
				out.writeLong(datFile.length())
				out.writeInt(keys.size)
				for (k in keys) out.writeShort(k.first.size)
				out.write(keyBytes)
				for (k in keys) out.writeInt(k.second)
			}
			if (!part.renameTo(indexFile)) part.delete()
		}
		return index
	}

	/** Lines of the .dat from a place on, as UTF-8, without their "\n". */
	private class LineReader(private val file: RandomAccessFile, at: Long) {
		private val buffer = ByteArray(8192)
		private var length = 0
		private var pos = 0

		init {
			file.seek(at)
		}

		fun next(): String {
			val line = ByteArrayOutputStream(512)
			while (true) {
				if (pos == length) {
					length = file.read(buffer)
					pos = 0
					if (length <= 0) {
						length = 0
						break
					}
				}
				val b = buffer[pos++]
				if (b == '\n'.code.toByte()) break
				line.write(b.toInt())
			}
			return String(line.toByteArray(), Charsets.UTF_8)
		}
	}

	companion object {
		/** Where the PC fetches the thesaurus from (scripts/rhymes/rhymes.py). */
		const val URL = "https://raw.githubusercontent.com/LibreOffice/dictionaries/master/en/th_en_US_v2.dat"

		// " (related term)" and the like at the end: Python's re.sub(r" \(.*\)$", "", p)
		private val NOTE = Regex("(?s) \\(.*\\)\\z")
	}
}
