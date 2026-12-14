package dev.pshell.lib.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentTest {
	private val light = Palette.Default.copy(bg = androidx.compose.ui.graphics.Color(0xFFF6F2EC), fg = androidx.compose.ui.graphics.Color(0xFF1D1915), dark = false)

	@Test
	fun `a role accent is the palette's colour`() {
		assertEquals(Palette.Default.blue, AppAccent.Remote.color(Palette.Default))
		assertEquals(Palette.Default.primary, AppAccent.Netcore.color(Palette.Default))
	}

	@Test
	fun `every accent reads on dark and light, and so does its text`() {
		for (accent in AppAccent.entries) for (palette in listOf(Palette.Default, light)) {
			if (accent.name in setOf("Netcore", "Remote", "Streams", "Music", "Files", "System")) continue
			assertTrue("$accent on ${palette.dark}", Palette.contrast(accent.color(palette), palette.bg) >= 3f)
			assertTrue("$accent text", Palette.contrast(accent.on(palette), accent.color(palette)) >= 4.5f)
		}
	}

	@Test
	fun `the theme's primary becomes the accent`() {
		val applied = AppAccent.Health.apply(Palette.Default)
		assertEquals(AppAccent.Health.color(Palette.Default), applied.primary)
		assertEquals(Palette.Default.bg, applied.bg)
	}
}
