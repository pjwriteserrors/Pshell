package dev.pshell.lib.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageRowTest {
	@Test
	fun appsFollowNetcoreFirst() {
		assertEquals(listOf("", "en", "de"), languageOptions(follow = true))
		assertEquals(listOf("netcore", "English", "Deutsch"), languageOptions(true).map(::languageLabel))
	}

	@Test
	fun netcoreHasNoFollowOption() {
		assertEquals(listOf("en", "de"), languageOptions(follow = false))
	}
}
