package dev.pshell.core.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandoffTest {
	@Test fun takesTheSubjectAsTitle() {
		val page = Handoff.page("https://example.org/a?b=1", "Example page")
		assertEquals(Handoff.Page("https://example.org/a?b=1", "Example page"), page)
	}

	@Test fun takesTheTextAroundTheLinkWithoutASubject() {
		val page = Handoff.page("Kino heute – https://kino.example/film/42.", null)
		assertEquals("https://kino.example/film/42", page?.url)
		assertEquals("Kino heute", page?.title)
	}

	@Test fun aTextWithoutALinkIsNoPage() {
		assertNull(Handoff.page("nothing to open here", "Subject"))
	}

	@Test fun anEmptySubjectFallsBackToNothing() {
		assertEquals("", Handoff.page("https://example.org", "  ")?.title)
	}
}
