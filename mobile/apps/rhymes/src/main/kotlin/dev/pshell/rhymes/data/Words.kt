package dev.pshell.rhymes.data

import android.content.Context
import dev.pshell.rhymes.engine.Analysis
import dev.pshell.rhymes.engine.Engine
import dev.pshell.rhymes.engine.Found
import dev.pshell.rhymes.engine.OwnLine
import dev.pshell.rhymes.engine.Phonetics
import dev.pshell.rhymes.engine.Sense
import dev.pshell.rhymes.engine.Thesaurus as Th
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The rhymes on the phone, offline: the dictionary that came with the app
 * (assets/rhymes/dict.bin, made from the PC's CMU dictionary and usage list
 * at build time), the "Yours" rhymes from the user's own songs and ideas, and
 * LibreOffice's thesaurus – fetched once into the app's storage (19 MB, too
 * big for the APK), from where the PC fetches it too.
 */
class Words(private val context: Context, private val scope: CoroutineScope) {
	enum class Thesaurus { Missing, Loading, Ready }

	data class Synonyms(val senses: List<Sense>, val rhyming: List<String>)

	val ready = MutableStateFlow(false)
	val thesaurus = MutableStateFlow(Thesaurus.Missing)
	private val lock = Mutex()
	private var ph: Phonetics? = null
	private var engine: Engine? = null
	private val datFile = File(context.filesDir, "thesaurus/th_en_US_v2.dat")
	private val th = Th(datFile, File(context.filesDir, "thesaurus/index.bin"))
	private var learning: Job? = null
	private var learnt = emptyList<OwnLine>()

	init {
		scope.launch(Dispatchers.Default) {
			val loaded = runCatching { context.assets.open(Phonetics.ASSET).use { Phonetics.load(it) } }.getOrNull() ?: return@launch
			val made = Engine(loaded)
			made.build()
			lock.withLock {
				ph = loaded
				engine = made
				if (learnt.isNotEmpty()) made.learn(learnt)
			}
			ready.value = true
		}
		if (datFile.exists()) scope.launch(Dispatchers.IO) { thesaurus.value = if (th.ensure()) Thesaurus.Ready else Thesaurus.Missing }
	}

	/** The user's own lines (songs, ideas; not the daily days, like the PC): learnt a moment after they change. */
	fun learn(library: Library) {
		learning?.cancel()
		learning = scope.launch(Dispatchers.Default) {
			delay(2000)
			val lines = library.songs.flatMap { song -> Lyrics.written(song.text ?: "").lines.map { OwnLine(it, song.title) } } +
				library.ideas.map { OwnLine(it.text, "Ideas") }
			if (lines == learnt) return@launch
			lock.withLock {
				learnt = lines
				engine?.learn(lines)
			}
		}
	}

	suspend fun rhymes(words: List<String>): Found? = withContext(Dispatchers.Default) { lock.withLock { engine?.rhymes(words) } }

	suspend fun analyze(text: String): Analysis? = withContext(Dispatchers.Default) { lock.withLock { engine?.analyze(text) } }

	/** "M IH1 K S" */
	fun phones(word: String): String = ph?.pron(word)?.joinToString(" ").orEmpty()

	suspend fun synonyms(word: String, rhymeWith: String): Synonyms? = withContext(Dispatchers.IO) {
		val phonetics = ph ?: return@withContext null
		if (!th.ensure()) return@withContext null
		val found = th.synonyms(word, rhymeWith, phonetics)
		Synonyms(found.senses, found.rhyming)
	}

	fun fetchThesaurus() {
		if (thesaurus.value == Thesaurus.Loading) return
		thesaurus.value = Thesaurus.Loading
		scope.launch(Dispatchers.IO) {
			val ok = runCatching {
				datFile.parentFile?.mkdirs()
				val part = File(datFile.parentFile, datFile.name + ".part")
				val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
				http.newCall(Request.Builder().url(Th.URL).header("User-Agent", "Pshell-Rhymes/1.0").build()).execute().use { response ->
					if (!response.isSuccessful) error("HTTP ${response.code}")
					response.body.byteStream().use { input -> part.outputStream().use { input.copyTo(it) } }
				}
				part.renameTo(datFile) && th.ensure()
			}.getOrDefault(false)
			thesaurus.value = if (ok) Thesaurus.Ready else Thesaurus.Missing
		}
	}

	companion object {
		/** The words of a line as the engine cuts them. */
		fun tokens(line: String): List<String> = Phonetics.WORD.findAll(line).map { it.value }.toList()
	}
}
