package dev.pshell.words

import dev.pshell.words.data.Languages
import dev.pshell.words.data.Translator
import dev.pshell.words.data.direction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The launcher's >t rules (core/services/Translator.qml) and both endpoints' answers (recorded 2026-12-09). */
class TranslatorTest {
	private val google = """[[["Das Treffen wurde verschoben.","The meeting moved.",null,null,3,null,null,[[]],[[["84d48e73ebfa38d4d681515b81e0b72a","en_de_2023q1.md"]]]]],null,"en",null,null,null,1,[],[["en"],null,[1],["en"]]]"""
	private val googleTwo = """[[["Hallo ","Hello ",null,null,10],["Welt","world",null,null,10]],null,"en"]"""
	private val dictionary = """[[["Fernweh","wanderlust",null,null,2]],[["noun",["Fernweh","Wanderlust","Wandertrieb"],[["Fernweh",["wanderlust"],null,0.29559943,"das"]],"wanderlust",1]],"en",null,null,null,1,[],[["en"],null,[1],["en"]]]"""
	private val memory = """{"responseData":{"translatedText":"Hello, world","match":0.85,"detectedLanguage":"es"},"quotaFinished":false,"responseDetails":"","responseStatus":200}"""
	private val memoryRefused = """{"responseData":{"translatedText":"","match":0},"responseStatus":403}"""

	@Test
	fun parsesGoogle() {
		assertEquals("Das Treffen wurde verschoben." to "en", Translator.parseGoogle(google))
		assertEquals("Hallo Welt" to "en", Translator.parseGoogle(googleTwo))
		assertNull(Translator.parseGoogle("""[[],null,"en"]"""))
		assertNull(Translator.parseGoogle("<html>"))
		assertNull(Translator.parseGoogle(null))
	}

	@Test
	fun parsesMyMemory() {
		assertEquals("Hello, world" to "es", Translator.parseMyMemory(memory))
		assertNull(Translator.parseMyMemory(memoryRefused))
		assertNull(Translator.parseMyMemory("nope"))
	}

	@Test
	fun alternatives() {
		assertEquals(listOf("Fernweh", "Wanderlust", "Wandertrieb"), Translator.parseAlternatives(dictionary))
		// no dictionary part: the translation itself
		assertEquals(listOf("Das Treffen wurde verschoben."), Translator.parseAlternatives(google))
	}

	@Test
	fun urls() {
		assertEquals(
			"https://translate.googleapis.com/translate_a/single?client=dict-chrome-ex&sl=auto&tl=de&dt=t&q=Hallo%20Welt%20%26%20mehr",
			Translator.googleUrl("Hallo Welt & mehr", "auto", "de"),
		)
		assertTrue(Translator.googleUrl("x", "en", "de", dictionary = true).contains("&sl=en&tl=de&dt=t&dt=bd&q=x"))
		assertEquals("https://api.mymemory.translated.net/get?q=Hallo&langpair=Autodetect|en", Translator.myMemoryUrl("Hallo", "auto", "en"))
		assertEquals("https://api.mymemory.translated.net/get?q=Hallo&langpair=de|en", Translator.myMemoryUrl("Hallo", "de", "en"))
	}

	/** a fake web: answers by the target language and who is asked */
	private fun fake(detected: String, asked: MutableList<String>, googleUp: Boolean = true) = Translator { url ->
		asked += url
		val target = Regex("[?&]tl=([a-z]+)").find(url)?.groupValues?.get(1) ?: Regex("langpair=[^|]+\\|([a-z]+)").find(url)?.groupValues?.get(1)
		when {
			url.startsWith("https://translate.googleapis.com") && googleUp -> """[[["in $target","x",null,null,1]],null,"$detected"]"""
			url.startsWith("https://translate.googleapis.com") -> null
			else -> """{"responseData":{"translatedText":"mm $target","detectedLanguage":"$detected"},"responseStatus":200}"""
		}
	}

	@Test
	fun autoTakesGermanToEnglishAndTheRestToGerman() = runBlocking {
		val asked = mutableListOf<String>()
		val english = fake("en", asked).translate("The meeting moved.")!!
		assertEquals("in de", english.text)
		assertEquals("de", english.target)
		assertEquals("en", english.source)
		assertEquals(1, asked.size)

		asked.clear()
		val german = fake("de", asked).translate("Kündigungsfrist")!!
		assertEquals("in en", german.text)
		assertEquals("en", german.target)
		assertEquals("de", german.source)
		// to German first, then again to English
		assertEquals(2, asked.size)

		asked.clear()
		val spanish = fake("es", asked).translate("¿Dónde está la estación?", "auto", "auto")!!
		assertEquals("de", spanish.target)
	}

	@Test
	fun anExplicitTargetIsKept() = runBlocking {
		val asked = mutableListOf<String>()
		val done = fake("de", asked).translate("Hallo", "auto", "fr")!!
		assertEquals("in fr", done.text)
		assertEquals(1, asked.size)
		// a German source picked by hand goes to English at once
		asked.clear()
		assertEquals("en", fake("de", asked).translate("Hallo", "de", "auto")!!.target)
		assertEquals(1, asked.size)
	}

	@Test
	fun myMemoryWhenGoogleFails() = runBlocking {
		val asked = mutableListOf<String>()
		val done = fake("en", asked, googleUp = false).translate("Hello")!!
		assertEquals("mm de", done.text)
		assertEquals("MyMemory", done.provider)
		assertEquals(2, asked.size)
		val none = Translator { null }.translate("Hello")
		assertNull(none)
		assertNull(Translator { null }.translate("  "))
	}

	@Test
	fun languages() {
		assertEquals("German", Languages.name("de"))
		assertEquals("English", Languages.name("en-GB"))
		assertEquals("Korean", Languages.name("ko"))
		assertEquals("XX", Languages.name("xx"))
		assertEquals(13, Languages.all.size)
		assertEquals("EN → DE", direction("en", "de"))
		assertEquals("Auto → DE", direction("", "de"))
	}
}
