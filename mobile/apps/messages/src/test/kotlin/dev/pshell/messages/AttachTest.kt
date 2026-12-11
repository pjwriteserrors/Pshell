package dev.pshell.messages

import dev.pshell.lib.link.LinkError
import dev.pshell.lib.nas.NasError
import dev.pshell.messages.data.MailPlan
import dev.pshell.messages.data.Pick
import dev.pshell.messages.data.Picks
import dev.pshell.messages.data.Sending
import dev.pshell.messages.data.Sizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AttachTest {
	private val mb = 1024L * 1024
	private val photo = Pick("IMG_2041.jpg", (2.4 * mb).toLong(), "image/jpeg", "content://media/1")
	private val contract = Pick("Mietvertrag.pdf", (1.1 * mb).toLong(), "", nas = "/Documents/Mietvertrag.pdf")
	private val video = Pick("Walkthrough.mp4", 186 * mb, "video/mp4", "content://media/2")

	@Test
	fun theMockupsMailTakesTheSmallOnesAndLinksTheVideo() {
		val split = MailPlan.split(listOf(photo, contract, video))
		assertEquals(listOf(photo, contract), split.mailed)
		assertEquals(listOf(video), split.linked)
		assertEquals("Walkthrough.mp4 goes as a NAS link (too big for mail)", MailPlan.linkLine(split.linked))
	}

	@Test
	fun manyMiddleSizedFilesFillTheMailSmallestFirst() {
		val files = listOf(9L, 4L, 7L, 6L).mapIndexed { i, size -> Pick("f$i", size * mb, "", "content://f/$i") }
		val split = MailPlan.split(files)
		// 4 + 6 + 7 = 17 MB fit, the 9 no longer does; the order picked stays
		assertEquals(listOf("f1", "f2", "f3"), split.mailed.map { it.name })
		assertEquals(listOf("f0"), split.linked.map { it.name })
		assertEquals(17 * mb, split.mailedSize)
		assertEquals("", MailPlan.linkLine(emptyList()))
		assertEquals("2 files go as NAS links (too big for mail)", MailPlan.linkLine(files.take(2)))
	}

	@Test
	fun exactlyTheLimitStillGoesInTheMail() {
		val split = MailPlan.split(listOf(Pick("a", MailPlan.LIMIT, "", "content://a")))
		assertEquals(1, split.mailed.size)
		assertEquals(1, MailPlan.split(listOf(Pick("a", MailPlan.LIMIT + 1, "", "content://a"))).linked.size)
	}

	@Test
	fun linksGoBelowTheText() {
		val url = "https://nas.example/s/abc"
		assertEquals("Here you go\n\nWalkthrough.mp4 (186 MB): $url", MailPlan.withLinks("Here you go\n", listOf(video to url)))
		assertEquals("Walkthrough.mp4 (186 MB): $url", MailPlan.withLinks(" ", listOf(video to url)))
		assertEquals("Only text", MailPlan.withLinks("Only text", emptyList()))
	}

	@Test
	fun chipsAreThereOnceAndGoAgain() {
		var picks = Picks.add(emptyList(), listOf(photo, contract))
		picks = Picks.add(picks, listOf(photo))
		assertEquals(2, picks.size)
		picks = Picks.toggle(picks, video)
		assertTrue(Picks.has(picks, video.id))
		picks = Picks.toggle(picks, video)
		assertFalse(Picks.has(picks, video.id))
		picks = Picks.remove(picks, contract.id)
		assertEquals(listOf(photo), picks)
		// the same name from the phone and from the NAS are two files
		assertEquals(2, Picks.add(listOf(Pick("a.pdf", 1, "", "content://a")), listOf(Pick("a.pdf", 1, "", nas = "/a.pdf"))).size)
	}

	@Test
	fun picksKeepTheirWay() {
		assertEquals(photo, Pick.of(photo.json()))
		assertEquals(contract, Pick.of(contract.json()))
		assertTrue(contract.fromNas)
		assertEquals("file_pdf_box", contract.icon)
		assertEquals("file_video_outline", video.icon)
		assertTrue(photo.image)
		assertNull(Pick.of(Pick("a", 1, "").json()))
	}

	@Test
	fun sizesAndProgress() {
		assertEquals("2.4 MB", Sizes.size(photo.size))
		assertEquals("186 MB", Sizes.size(video.size))
		assertEquals("820 KB", Sizes.size(820 * 1024))
		assertEquals("12 B", Sizes.size(12))
		assertEquals("Sending · 2.2 of 3.5 MB", Sizes.progress((2.2 * mb).toLong(), (3.5 * mb).toLong()))
		assertEquals("Sending", Sizes.progress(0, 0))
	}

	@Test
	fun freeNames() {
		assertEquals("a.mp4", MailPlan.freeName("a.mp4", emptySet()))
		assertEquals("a (2).mp4", MailPlan.freeName("a.mp4", setOf("a.mp4", "a (1).mp4")))
		assertEquals("x_y", MailPlan.freeName("x/y", emptySet()))
		assertEquals("/Shared/Mail/2026-12-11", MailPlan.nasFolder("2026-12-11"))
	}

	@Test
	fun aMailOnItsWayIsKeptAndGoesOnWhereItStopped() {
		val entry = Sending(
			"1-a", "acc|chat", "acc", "me@example.org", listOf("ev@example.org"), "", "Here you go", "m1", listOf(photo, contract, video),
			listOf(video.id), 1000, Sending.SENDING, uploaded = mapOf(photo.id to "/home/u/.cache/pshell/messages/outgoing/1/IMG_2041.jpg"),
		)
		val back = Sending.of(entry.json())!!
		assertEquals(entry, back)
		// the NAS file is not uploaded by the phone
		assertEquals(photo.size + video.size, back.total)
		assertEquals(photo.size, back.doneBefore)
		// one under way when the app went waits again; a sent one is gone after a while
		val sent = entry.copy(id = "2-b", state = Sending.SENT, sentAt = 5000)
		val restored = Sending.restore(listOf(entry, sent), 5000 + Sending.SHOWN_SENT + 1)
		assertEquals(listOf(Sending.WAITING), restored.map { it.state })
	}

	@Test
	fun offlineWaitsTheRestSays() {
		assertTrue(Sending.waits(LinkError("offline", "")))
		assertTrue(Sending.waits(LinkError("timeout", "")))
		assertFalse(Sending.waits(LinkError("failed", "The NAS is not mounted on the PC")))
		assertTrue(Sending.waits(IOException("connect")))
		assertTrue(Sending.waits(NasError(0, "")))
		assertFalse(Sending.waits(NasError(403, "denied")))
		assertFalse(Sending.waits(IllegalStateException("a.pdf can no longer be read")))
	}
}
