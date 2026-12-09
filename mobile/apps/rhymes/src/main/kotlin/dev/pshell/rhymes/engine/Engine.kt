package dev.pshell.rhymes.engine

import dev.pshell.rhymes.engine.Phonetics.Companion.VOWELS
import dev.pshell.rhymes.engine.Phonetics.Companion.WORD
import dev.pshell.rhymes.engine.Phonetics.Companion.base
import dev.pshell.rhymes.engine.Phonetics.Companion.coda
import dev.pshell.rhymes.engine.Phonetics.Companion.codaClass
import dev.pshell.rhymes.engine.Phonetics.Companion.normal
import dev.pshell.rhymes.engine.Phonetics.Companion.stresses
import dev.pshell.rhymes.engine.Phonetics.Companion.syllables
import dev.pshell.rhymes.engine.Phonetics.Companion.tail
import dev.pshell.rhymes.engine.Phonetics.Companion.vowel
import dev.pshell.rhymes.engine.Phonetics.Companion.vowelsOf
import kotlin.math.abs

/** A line of the user's own songs or ideas, for [Engine.learn]. */
data class OwnLine(val text: String, val song: String = "")

/** A rhyme offered: one word or a phrase, its syllables, and for "yours" the song it is from. */
data class Item(val text: String, val syllables: Int, val song: String? = null)

/** Rhymes of one kind: "multi", "perfect", "near" or "yours", the best first. */
data class Group(val kind: String, val items: List<Item>)

/** The rhymes for a word or phrase: its syllables and vowels (base phones), the groups that have any. */
data class Found(val syllables: Int, val known: Boolean, val vowels: List<String>, val groups: List<Group>)

/** One piece of a way of cutting the words before the cursor: words [from, to). */
data class Piece(val from: Int, val to: Int, val text: String)

/** The rhymes for the words [from, to). */
data class Span(val from: Int, val to: Int, val found: Found)

/** The last (up to) three words, every way of cutting them (the whole first), and each piece's rhymes. */
data class Around(val words: List<String>, val splits: List<List<Piece>>, val spans: List<Span>)

/**
 * A word of a line. [s], [e]: where it starts and ends in the line, in UTF-16 units
 * (String indexes, what Compose's TextRange takes; the Python helper gives code points,
 * which differ after a character outside the BMP, an emoji). [n] syllables; [g] the
 * rhyme group; [m] for a word of a multi, "line:first word" of the run it is in;
 * [r] how often the word comes back (3 or more); [u] the dictionary does not know it.
 */
data class WordInfo(
	val s: Int,
	val e: Int,
	val n: Int,
	val g: Int? = null,
	val m: String? = null,
	val r: Int? = null,
	val u: Boolean = false,
)

/**
 * A line: its text [t], syllables, stresses ("0101"), scheme letter ("" for a line
 * without words), its words, and [self] when its last word ends another line of the
 * section too (the same word rhyming with itself).
 */
data class LineInfo(
	val t: String,
	val syl: Int,
	val stress: String,
	val scheme: String,
	val words: List<WordInfo>,
	val self: Boolean = false,
)

/** A heading ("[Hook 2]"): its line, name, kind ("hook"), and for an empty repeat the line of the first. */
data class Section(val line: Int, val name: String, val kind: String, val ref: Int?)

/** The analysis of a song: every line, the sections, how many rhyme groups. */
data class Analysis(val lines: List<LineInfo>, val sections: List<Section>, val groups: Int)

/**
 * Rhymes for words and phrases, and what rhymes in a text: the port of
 * `scripts/rhymes/engine.py`, the same tables, orders and tie-breaks.
 *
 *   byTail    the rhyming part of a word (last stressed vowel to the end) → words
 *   byVowels  the last 1..4 vowels of a word → words (multisyllable rhymes)
 *   byWhole   all the vowels of a short word → words (the second word of a pair)
 *
 * Only words that are used (the 50 000 most common) and the user's own words are
 * offered. Call [build] once (a fraction of a second), [learn] whenever the user's
 * songs change; [around], [rhymes] and [analyze] may then be called from any thread.
 */
class Engine(private val ph: Phonetics) {
	private class Own(val text: String, val coda: List<String>, val song: String)

	@Volatile private var byTail: Map<List<String>, List<String>> = emptyMap()
	@Volatile private var byVowels: Map<List<String>, List<String>> = emptyMap()
	@Volatile private var byWhole: Map<List<String>, List<String>> = emptyMap()
	@Volatile private var own: Map<List<String>, List<Own>> = emptyMap()
	private val cache = HashMap<Pair<List<String>, Int>, Found>()

	/** How many words are offered (what the tables hold). */
	@Volatile var size: Int = 0
		private set

	/**
	 * Builds the tables: the used words the dictionary knows, the most used first, then
	 * [extraWords] (the user's own words) not in the usage list. Builds them anew each call.
	 */
	fun build(extraWords: Iterable<String> = emptyList()) {
		val words = ph.rankedKnown().filter { LOWER_WORD.matches(it) } +
			extraWords.map(::normal).filter { !ph.ranked(it) }
		val tails = HashMap<List<String>, MutableList<String>>()
		val vowels = HashMap<List<String>, MutableList<String>>()
		val whole = HashMap<List<String>, MutableList<String>>()
		val seen = HashSet<String>()
		var count = 0
		for (word in words) {
			if (!seen.add(word)) continue
			val pron = ph.pron(word)
			if (pron.isEmpty() || word.codePointCount(0, word.length) < 2 && word != "a" && word != "i") continue
			count++
			tails.getOrPut(tail(pron)) { ArrayList() }.add(word)
			val vs = vowelsOf(pron).map(::base)
			for (k in 1..minOf(MAX_VOWELS, vs.size)) vowels.getOrPut(vs.takeLast(k)) { ArrayList() }.add(word)
			if (vs.size in 1..<MAX_VOWELS) whole.getOrPut(vs) { ArrayList() }.add(word)
		}
		byTail = tails
		byVowels = vowels
		byWhole = whole
		size = count
		synchronized(cache) { cache.clear() }
	}

	/** Phrases (1–4 words) of the user's own songs and ideas, by their vowels: offered as "yours". */
	fun learn(lines: List<OwnLine>) {
		val table = HashMap<List<String>, MutableList<Own>>()
		val known = HashSet<Pair<String, List<String>>>()
		for (line in lines) {
			val tokens = WORD.findAll(line.text).map { it.value }.toList()
			for (end in tokens.indices) {
				for (start in maxOf(0, end - 3)..end) {
					val phrase = tokens.subList(start, end + 1)
					val pron = phrasePron(phrase)
					if (pron.isEmpty()) continue
					val vs = vowelsOf(pron).map(::base)
					if (vs.size !in 1..MAX_VOWELS) continue
					val text = phrase.joinToString(" ").lowercase()
					if (!known.add(text to vs)) continue
					table.getOrPut(vs) { ArrayList() }.add(Own(text, coda(pron), line.song))
				}
			}
		}
		own = table
		synchronized(cache) { cache.clear() }
	}

	private fun phrasePron(words: List<String>): Pron {
		val out = ArrayList<String>()
		for (word in words) {
			val pron = ph.pron(word)
			if (pron.isEmpty()) return emptyList()
			out.addAll(pron)
		}
		return out
	}

	/** The last three words before the cursor: every way of cutting them, each piece with its rhymes. */
	fun around(words: List<String>, limit: Int = 48): Around {
		val picked = words.filter { WORD.matches(it) }.takeLast(3)
		if (picked.isEmpty()) return Around(emptyList(), emptyList(), emptyList())
		ph.guess(picked)
		val n = picked.size
		val cuts = ArrayList<List<IntArray>>()
		for (mask in 0 until (1 shl (n - 1))) {
			val pieces = ArrayList<IntArray>()
			var start = 0
			for (i in 0 until n - 1) {
				if (mask and (1 shl i) != 0) {
					pieces.add(intArrayOf(start, i + 1))
					start = i + 1
				}
			}
			pieces.add(intArrayOf(start, n))
			cuts.add(pieces)
		}
		// the whole phrase first, then fewer pieces before more
		cuts.sortWith { x, y ->
			if (x.size != y.size) x.size - y.size
			else x.indices.firstNotNullOfOrNull { i ->
				val a = -(x[i][1] - x[i][0])
				val b = -(y[i][1] - y[i][0])
				if (a != b) a - b else null
			} ?: 0
		}
		val spans = LinkedHashMap<Pair<Int, Int>, Found>()
		val splits = cuts.map { pieces ->
			pieces.map { (a, b) ->
				val text = picked.subList(a, b)
				if ((a to b) !in spans) spans[a to b] = rhymes(text, limit)
				Piece(a, b, text.joinToString(" "))
			}
		}
		return Around(picked, splits, spans.map { (k, found) -> Span(k.first, k.second, found) })
	}

	/** Rhymes for a word or a phrase (multi, perfect, near, yours), cached. */
	fun rhymes(words: List<String>, limit: Int = 48): Found {
		val key = words.map(::normal) to limit
		synchronized(cache) { cache[key]?.let { return it } }
		val found = find(words, limit)
		synchronized(cache) {
			if (cache.size > 600) cache.clear()
			cache[key] = found
		}
		return found
	}

	private fun find(words: List<String>, limit: Int): Found {
		val pron = phrasePron(words)
		if (pron.isEmpty()) return Found(0, false, emptyList(), emptyList())
		val byTail = byTail
		val byVowels = byVowels
		val byWhole = byWhole
		val own = words.map(::normal).toSet()
		val last = normal(words.last())
		val lastShort = last.codePointCount(0, last.length) <= 2
		val vs = vowelsOf(pron).map(::base)
		val n = vs.size
		val end = coda(pron)
		val endClass = codaClass(end)
		val targetTail = tail(pron)
		val groups = ArrayList<Group>()

		fun rank(word: String) = ph.usage(word)
		fun fits(word: String) = word !in own && !word.endsWith(last) || (word !in own && lastShort)
		fun take(list: List<String>?, k: Int) = list.orEmpty().take(k)

		// perfect: the same from the last stressed vowel on
		val perfect = byTail[targetTail].orEmpty().filter(::fits)
			.map { w -> Triple(if (words.size > 1) abs(syllables(ph.pron(w)) - n) else 0, rank(w), w) }
			.sortedWith(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second })
			.map { it.third }.take(maxOf(0, limit))
		if (words.size == 1) groups.add(Group("perfect", perfect.map(::item)))

		// multi: every vowel of the phrase, one word or two
		if (n >= 2) {
			val multi = ArrayList<Pair<Double, String>>()
			for (word in take(byVowels[vs.takeLast(MAX_VOWELS)], 1500)) {
				val p = ph.pron(word)
				if (!fits(word) || vowelsOf(p).size > n + 1) continue
				multi.add(score(p, pron) + rank(word) / 9000.0 to word)
			}
			val pairs = ArrayList<Pair<Double, String>>()
			val stressesOfPron = stresses(pron)
			for (cut in 1 until n) {
				val first = take(byVowels[vs.subList(0, cut)], 80)
					.filter { it !in own && it !in FILLER && rank(it) < 12000 }
					.sortedWith(compareBy<String> { it in STOP }.thenBy { rank(it) })
				val second = byWhole[vs.subList(cut, n)].orEmpty()
					.filter { it !in own && it !in FILLER && rank(it) < 15000 }
					.take(400)
					.map { w ->
						val c = coda(ph.pron(w))
						Triple(booleanArrayOf(c != end, codaClass(c) != endClass, w in STOP), rank(w), w)
					}
					.sortedWith { x, y ->
						(0..2).firstNotNullOfOrNull { i -> x.first[i].compareTo(y.first[i]).takeIf { it != 0 } }
							?: x.second.compareTo(y.second)
					}
					.take(16).map { it.third }
				for (a in first.take(18)) {
					val pa = ph.pron(a)
					// the first word's last vowel stressed where the phrase's is
					if (stresses(pa).takeLast(1) == listOf(0) && stressesOfPron[cut - 1] != 0) continue
					for (b in second) {
						val p = pa + ph.pron(b)
						if (a in STOP && b in STOP) continue
						val stops = (if (a in STOP) 1 else 0) + (if (b in STOP) 1 else 0)
						pairs.add(score(p, pron) + (rank(a) + rank(b)) / 5000.0 + 0.6 + 0.45 * stops to "$a $b")
					}
				}
			}
			// word for word: each word of the phrase swapped for one with its vowels and a like end
			if (words.size in 2..3) {
				val options = ArrayList<List<String>>()
				for ((i, word) in words.withIndex()) {
					val p = ph.pron(word)
					if (normal(word) in STOP) {
						options.add(listOf(normal(word)))
						continue
					}
					val lastWord = i == words.size - 1
					val wv = vowelsOf(p).map(::base)
					val pTail = tail(p)
					val pCoda = coda(p)
					val pClass = codaClass(pCoda)
					val self = normal(word)
					val found = take(byWhole[wv], 3000)
						.filter { it !in FILLER && it !in STOP && rank(it) < 20000 && it != self }
						.map { w ->
							val q = ph.pron(w)
							val c = coda(q)
							Triple(booleanArrayOf(lastWord && tail(q) != pTail, c != pCoda, codaClass(c) != pClass), rank(w), w)
						}
						.sortedWith { x, y ->
							(0..2).firstNotNullOfOrNull { k -> x.first[k].compareTo(y.first[k]).takeIf { it != 0 } }
								?: x.second.compareTo(y.second)
						}
						.take(5).map { it.third }
					options.add(found.ifEmpty { listOf(self) })
				}
				var combos: List<List<String>> = listOf(emptyList())
				for (choice in options) combos = combos.flatMap { c -> choice.map { w -> c + w } }
				val normals = words.map(::normal)
				for (combo in combos) {
					if (normals == combo || combo.indices.count { combo[it] == normals[it] } == words.size) continue
					val p = phrasePron(combo)
					pairs.add(score(p, pron) + combo.sumOf { rank(it) } / 9000.0 + 0.1 to combo.joinToString(" "))
				}
			}
			pairs.sortWith(BY_SCORE)
			val used = HashMap<String, Int>()
			for ((score, phrase) in pairs) {
				val parts = phrase.split(" ")
				if (parts.any { it !in STOP && (used[it] ?: 0) >= 3 }) continue
				for (w in parts) used[w] = (used[w] ?: 0) + 1
				multi.add(score to phrase)
			}
			multi.sortWith(BY_SCORE)
			val seen = HashSet<String>()
			var items = ArrayList<Item>()
			for ((_, text) in multi) {
				if (!seen.add(text)) continue
				items.add(item(text))
				if (items.size >= limit) break
			}
			if (words.size == 1) {
				val same = perfect.toSet()
				items = items.filterTo(ArrayList()) { it.text !in same }
			}
			groups.add(0, Group("multi", items))
		}

		// near: the same stressed vowel, an end that sounds alike
		if (words.size == 1 || n <= 2) {
			groups.add(Group("near", near(pron, own, perfect, limit).map(::item)))
		}

		// yours: from the user's songs and ideas
		val asked = words.joinToString(" ") { normal(it) }
		val mine = (if (n > 0) own(vs.takeLast(MAX_VOWELS)) else emptyList())
			.filter { it.text != asked }
			.map { entry -> Triple((if (entry.coda != end) 1 else 0) + (if (codaClass(entry.coda) != endClass) 1 else 0), entry.text, entry.song) }
			.sortedWith { x, y ->
				if (x.first != y.first) x.first - y.first
				else comparePy(x.second, y.second).takeIf { it != 0 } ?: comparePy(x.third, y.third)
			}
		if (mine.isNotEmpty()) groups.add(Group("yours", mine.take(maxOf(0, limit)).map { (_, t, s) -> Item(t, n, s) }))
		return Found(n, words.all { ph.prons(it).isNotEmpty() }, vs, groups.filter { it.items.isNotEmpty() })
	}

	private fun own(vowels: List<String>): List<Own> = own[vowels].orEmpty()

	private fun near(pron: Pron, own: Set<String>, perfect: List<String>, limit: Int): List<String> {
		val t = tail(pron)
		if (t.isEmpty()) return emptyList()
		val stressed = t[0]
		val rest = t.subList(1, t.size)
		val restVowels = rest.filter { it in VOWELS }
		val shape = codaClass(rest.filter { it !in restVowels })
		val shapeSet = shape.toSet()
		val skip = perfect.toSet()
		val found = ArrayList<Triple<Int, Int, String>>()
		for (word in byVowels[listOf(stressed) + restVowels].orEmpty().take(4000)) {
			if (word in skip || word in own) continue
			val wt = tail(ph.pron(word))
			if (wt.isEmpty() || wt[0] != stressed || wt == t) continue
			val wRest = wt.subList(1, wt.size)
			val wVowels = wRest.filter { it in restVowels || it in VOWELS }
			if (wVowels != restVowels) continue
			val wShape = codaClass(wRest.filter { it !in wVowels })
			val wSet = wShape.toSet()
			val distance = when {
				wShape == shape -> 0
				wShape.size == shape.size || abs(wShape.size - shape.size) == 1 && (shapeSet.containsAll(wSet) || wSet.containsAll(shapeSet)) -> 1
				else -> 3
			}
			if (distance > 1) continue
			found.add(Triple(distance, ph.usage(word), word))
		}
		found.sortWith { x, y ->
			if (x.first != y.first) x.first - y.first
			else if (x.second != y.second) x.second.compareTo(y.second)
			else comparePy(x.third, y.third)
		}
		return found.take(maxOf(0, limit)).map { it.third }
	}

	/** How alike two phrases with the same vowels sound: 0 is the same, more is further. */
	private fun score(candidate: Pron, target: Pron): Double {
		val cutsA = cuts(candidate)
		val b = cuts(target)
		// line them up from the end
		val a = if (cutsA.size >= b.size) cutsA.subList(cutsA.size - b.size, cutsA.size) else List(b.size - cutsA.size) { emptyList<String>() } + cutsA
		var total = 0.0
		for (i in b.indices) {
			val x = a[i]
			val y = b[i]
			val weight = if (i == b.size - 1) 2.2 else if (i == 0) 0.5 else 0.8
			if (x == y) continue
			total += when {
				codaClass(x) == codaClass(y) -> 0.35 * weight
				x.any { it in y } -> 0.6 * weight
				else -> 1.0 * weight
			}
		}
		// stress where the phrase has it
		val st = stresses(target)
		val sc = stresses(candidate)
		if ((if (st.isEmpty()) sc else sc.takeLast(st.size)) != st) total += 0.3
		return total
	}

	private fun cuts(pron: Pron): List<List<String>> {
		val out = ArrayList<List<String>>()
		var current = ArrayList<String>()
		for (p in pron) {
			if (vowel(p)) {
				out.add(current)
				current = ArrayList()
			} else {
				current.add(p)
			}
		}
		out.add(current)
		return out
	}

	private fun item(text: String): Item {
		val pron = phrasePron(text.split(" "))
		return Item(text, if (pron.isNotEmpty()) syllables(pron) else 0)
	}

	// ── the text ─────────────────────────────────────────────────────────

	private class Tok(val s: Int, val e: Int, val w: String, val pron: Pron)

	/** A node of the rhyme groups: a word (line, index) or a multi's vowels; ordered like the Python tuples. */
	private sealed class Node : Comparable<Node> {
		data class W(val i: Int, val j: Int) : Node()
		data class M(val gram: List<String>) : Node()

		override fun compareTo(other: Node): Int = when {
			this is M && other is W -> -1
			this is W && other is M -> 1
			this is W && other is W -> if (i != other.i) i.compareTo(other.i) else j.compareTo(other.j)
			else -> compareLists((this as M).gram, (other as M).gram)
		}
	}

	private class Place(val i: Int, val j1: Int, val j2: Int)

	private class Cover(val k: Int, val line: Int, val first: Int)

	/**
	 * Syllables, stresses, the rhyme scheme and which words rhyme, line by line: words of
	 * the same rhyming part, and runs of 2–4 matching vowels ending on a stressed one
	 * (multis), within [window] lines of the same section. Words are given by their place
	 * in the line ([WordInfo.s], [WordInfo.e], UTF-16 indexes).
	 */
	fun analyze(text: String, window: Int = 4): Analysis {
		val lines = text.split("\n")
		val tokens = lines.map { line -> WORD.findAll(line).map { Triple(it.range.first, it.range.last + 1, it.value) }.toList() }
		ph.guess(tokens.flatten().map { it.third })
		val sections = ArrayList<Section>()
		val heads = HashMap<String, Int>()
		val sectionOf = IntArray(lines.size)
		val isHead = BooleanArray(lines.size) { HEAD.matches(lines[it]) }
		var current = -1
		for ((i, line) in lines.withIndex()) {
			val head = HEAD.matchEntire(line)
			if (head != null) {
				val name = head.groupValues[1].trim()
				val key = TRAILING_NUMBER.replace(name, "").lowercase()
				val next = (i + 1 until lines.size).firstOrNull { isHead[it] } ?: lines.size
				val bodyEmpty = (i + 1 until next).all { lines[it].isBlank() || isHead[it] }
				val lower = name.lowercase()
				val ref = if (bodyEmpty) heads[lower] else null
				if (!bodyEmpty && lower !in heads) heads[lower] = i
				current = sections.size
				sections.add(Section(i, name, key, ref))
			}
			sectionOf[i] = current
		}

		// every word: how it sounds
		val info = tokens.mapIndexed { i, row ->
			if (isHead[i]) emptyList() else row.map { (s, e, word) -> Tok(s, e, normal(word).trim('\''), ph.pron(word)) }
		}

		// single words: the same rhyming part, a few lines apart, not the same word
		val parent = HashMap<Node, Node>()
		fun find(x0: Node): Node {
			var x = x0
			while (true) {
				val p = parent.getOrPut(x) { x }
				if (p == x) return x
				parent[x] = parent.getValue(p)
				x = parent.getValue(x)
			}
		}
		fun join(a: Node, b: Node) {
			val ra = find(a)
			val rb = find(b)
			if (ra != rb) {
				if (ra > rb) parent[ra] = rb else parent[rb] = ra
			}
		}

		val byKey = LinkedHashMap<List<String>, MutableList<IntArray>>()
		for ((i, items) in info.withIndex()) {
			for ((j, item) in items.withIndex()) {
				if (item.pron.isEmpty()) continue
				val atEnd = j == items.size - 1
				if (item.w in STOP && !atEnd) continue
				byKey.getOrPut(tail(item.pron)) { ArrayList() }.add(intArrayOf(i, j))
			}
		}
		for (places in byKey.values) {
			for (x in places.indices) {
				for (y in x + 1 until places.size) {
					val (i1, j1) = places[x]
					val (i2, j2) = places[y]
					if (i2 - i1 > window) break
					if (info[i1][j1].w != info[i2][j2].w && sectionOf[i1] == sectionOf[i2]) join(Node.W(i1, j1), Node.W(i2, j2))
				}
			}
		}

		// multis: the same vowels over two or more syllables, ending on a stressed one
		val multi = LinkedHashMap<Triple<Int, Int, Int>, List<String>>()
		val grams = LinkedHashMap<List<String>, MutableList<Place>>()
		for ((i, items) in info.withIndex()) {
			val stream = ArrayList<Pair<String, Int>>()
			for ((j, item) in items.withIndex()) {
				for (p in item.pron) if (vowel(p)) stream.add(p to j)
				if (item.pron.isEmpty() || stream.isEmpty() || stream.last().second != j) continue
				// the vowels before the end of word j
				for (k in 2..MAX_VOWELS) {
					if (stream.size < k) break
					val piece = stream.subList(stream.size - k, stream.size)
					val strong = piece.count { it.first !in WEAK }
					if (strong < 2 || piece.last().first.endsWith("0") && piece.size == 2) continue
					grams.getOrPut(piece.map { base(it.first) }) { ArrayList() }.add(Place(i, piece[0].second, j))
				}
			}
		}
		class Run(val k: Int, val a: Place, val b: Place, val gram: List<String>)
		val spans = ArrayList<Run>()
		fun spelled(p: Place) = (p.j1..p.j2).joinToString(" ") { info[p.i][it].w }
		for ((gram, places) in grams) {
			if (places.size < 2) continue
			for (x in places.indices) {
				for (y in x + 1 until places.size) {
					val a = places[x]
					val b = places[y]
					if (b.i - a.i > window || sectionOf[a.i] != sectionOf[b.i]) continue
					if (a.i == b.i && !(a.j2 < b.j1 || b.j2 < a.j1)) continue
					if (spelled(a) == spelled(b)) continue
					spans.add(Run(gram.size, a, b, gram))
				}
			}
		}
		spans.sortBy { -it.k }
		val covered = HashMap<Pair<Int, Int>, Cover>()
		for (run in spans) {
			for (place in listOf(run.a, run.b)) {
				val ws = (place.j1..place.j2).map { place.i to it }
				if (ws.any { (covered[it]?.k ?: Int.MIN_VALUE) > run.k }) continue
				for (w in ws) covered[w] = Cover(run.k, place.i, place.j1)
			}
			join(Node.M(run.gram), Node.M(run.gram))
			multi[Triple(run.a.i, run.a.j1, run.a.j2)] = run.gram
			multi[Triple(run.b.i, run.b.j1, run.b.j2)] = run.gram
		}
		// the multis of one vowel sequence are one group; their words join it
		for ((place, gram) in multi) {
			val (i, j1, j2) = place
			for (m in j1..j2) {
				if (covered[i to m]?.k == gram.size) join(Node.M(gram), Node.W(i, m))
			}
		}

		val spelledBy = HashMap<Node, MutableSet<String>>()
		for (node in parent.keys.toList()) {
			if (node is Node.W) spelledBy.getOrPut(find(node)) { HashSet() }.add(info[node.i][node.j].w)
		}
		val groups = HashMap<Node, Int>()
		var order = 0
		for ((i, items) in info.withIndex()) {
			for (j in items.indices) {
				val node = Node.W(i, j)
				if (node !in parent) continue
				val root = find(node)
				if (root !in groups) {
					groups[root] = if (spelledBy[root].orEmpty().size < 2) -1 else order++
				}
			}
		}

		// how often a word that means something comes back
		val counts = HashMap<String, Int>()
		for ((i, items) in info.withIndex()) {
			if (sections.isNotEmpty() && sectionOf[i] >= 0 && sections[sectionOf[i]].ref != null) continue
			for (item in items) {
				if (item.w !in STOP && item.w.codePointCount(0, item.w.length) > 2) counts[item.w] = (counts[item.w] ?: 0) + 1
			}
		}

		val letterOf = LinkedHashMap<Pair<Int, Any>, String>()
		val out = ArrayList<LineInfo>()
		for ((i, items) in info.withIndex()) {
			var syllableCount = 0
			val stress = StringBuilder()
			val wordsOut = ArrayList<WordInfo>()
			for ((j, item) in items.withIndex()) {
				val pron = item.pron
				val n = if (pron.isNotEmpty()) syllables(pron) else 1
				syllableCount += n
				var marks = if (pron.isNotEmpty()) stresses(pron) else listOf(1)
				if (n == 1 && item.w in STOP) marks = listOf(0)
				for (s in marks) stress.append(minOf(s, 1))
				val node = Node.W(i, j)
				val group = if (node in parent) groups[find(node)] ?: -1 else -1
				var g: Int? = null
				var m: String? = null
				if (group >= 0) {
					g = group
					covered[i to j]?.let { m = "${it.line}:${it.first}" }
				}
				val count = counts[item.w] ?: 0
				wordsOut.add(WordInfo(item.s, item.e, n, g, m, if (count >= 3) count else null, pron.isEmpty()))
			}
			var scheme = ""
			if (items.isNotEmpty()) {
				val last = Node.W(i, items.size - 1)
				val group = if (last in parent) groups[find(last)] ?: -1 else -1
				val section = sectionOf[i]
				val key: Pair<Int, Any> = section to (if (group >= 0) group else "solo $i")
				scheme = letterOf.getOrPut(key) { letters(letterOf.keys.count { it.first == section }) }
			}
			out.add(LineInfo(lines[i], if (items.isNotEmpty()) syllableCount else 0, stress.toString(), scheme, wordsOut))
		}
		// the same word at the end of two lines of one section rhymes with itself
		val ends = LinkedHashMap<Pair<Int, String>, MutableList<Int>>()
		for ((i, items) in info.withIndex()) {
			if (items.isNotEmpty()) ends.getOrPut(sectionOf[i] to items.last().w) { ArrayList() }.add(i)
		}
		for ((key, rows) in ends) {
			if (rows.size > 1 && key.second !in STOP) for (i in rows) out[i] = out[i].copy(self = true)
		}
		return Analysis(out, sections, order)
	}

	companion object {
		/** Words that rhyme with everything and carry no rhyme of their own inside a line. */
		val STOP: Set<String> = """
			a an the and or but if of to in on at by for with from as is am are was were be been being it its it's i i'm
			me my we us our you your he him his she her they them their this that these those there here so do does did
			not no yes up out off just than then too very can can't will won't would should could has have had get got
			gonna wanna like what who how when where why which all some any each every one ya yo uh oh ooh ah yeah
		""".split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()

		/** Sounds rather than words: never the half of a pair. */
		val FILLER: Set<String> = "er uh um ah oh eh hm hmm mm ooh aw ow huh ha oy".split(" ").toSet()

		/** Vowels said so weakly that they do not make a multi on their own. */
		private val WEAK = setOf("AH0", "IH0", "ER0", "IY0", "UH0")
		private const val MAX_VOWELS = 4
		private val LOWER_WORD = Regex("[a-z][a-z']*")
		// Python's \s and \d are Unicode-aware; spelled out, since Android's
		// regex engine (ICU) refuses Java's (?U)
		private const val SPACE = "[\\s\\p{Z}]"
		private val HEAD = Regex("$SPACE*\\[([^\\]]+)\\]$SPACE*")
		private val TRAILING_NUMBER = Regex("$SPACE*\\p{Nd}+$")

		private val BY_SCORE = Comparator<Pair<Double, String>> { x, y ->
			when {
				x.first < y.first -> -1
				x.first > y.first -> 1
				else -> comparePy(x.second, y.second)
			}
		}

		/** The scheme letter: A … Z, AA, AB … */
		fun letters(n: Int): String {
			val out = StringBuilder()
			var k = n + 1
			while (k > 0) {
				val r = (k - 1) % 26
				k = (k - 1) / 26
				out.insert(0, 'A' + r)
			}
			return out.toString()
		}

		/** Strings ordered like Python's: by code point (Kotlin's compareTo orders UTF-16 units). */
		internal fun comparePy(a: String, b: String): Int {
			var i = 0
			var j = 0
			while (i < a.length && j < b.length) {
				val x = a.codePointAt(i)
				val y = b.codePointAt(j)
				if (x != y) return x.compareTo(y)
				i += Character.charCount(x)
				j += Character.charCount(y)
			}
			return (a.length - i).compareTo(b.length - j)
		}

		private fun compareLists(a: List<String>, b: List<String>): Int {
			for (i in 0 until minOf(a.size, b.size)) {
				val c = comparePy(a[i], b[i])
				if (c != 0) return c
			}
			return a.size.compareTo(b.size)
		}
	}
}
