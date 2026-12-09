package dev.pshell.nas

import dev.pshell.lib.core.parseJson
import dev.pshell.nas.data.Backup
import dev.pshell.nas.data.Du
import dev.pshell.nas.data.DupeGroup
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Hlc
import dev.pshell.nas.data.NasTask
import dev.pshell.nas.data.Paths
import dev.pshell.nas.data.Photo
import dev.pshell.nas.data.Plan
import dev.pshell.nas.data.Seen
import dev.pshell.nas.data.Share
import dev.pshell.nas.data.Shared
import dev.pshell.nas.data.Status
import dev.pshell.nas.data.Timeline
import dev.pshell.nas.data.UploadItem
import dev.pshell.nas.data.UploadJob
import dev.pshell.nas.data.Where
import dev.pshell.nas.data.YearAgo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

private val utc: ZoneId = ZoneOffset.UTC
private fun at(day: LocalDate, hour: Int = 12) = day.atTime(hour, 0).toEpochSecond(ZoneOffset.UTC)

class FormatTest {
	@Test
	fun sizes() {
		assertEquals("512 B", Format.size(512))
		assertEquals("4 KB", Format.size(4_100))
		assertEquals("2.4 MB", Format.size(2_400_000))
		assertEquals("86 MB", Format.size(86_200_000))
		assertEquals("720 GB", Format.size(720_000_000_000))
		assertEquals("2.71 TB", Format.size(2_710_000_000_000))
		assertEquals("1.0 MB", Format.size(999_999))
	}

	@Test
	fun days() {
		val today = LocalDate.of(2026, 12, 8)
		assertEquals("Today", Format.day(at(today).toDouble(), today, utc))
		assertEquals("Yesterday", Format.day(at(today.minusDays(1)).toDouble(), today, utc))
		assertEquals("Mar 3", Format.day(at(LocalDate.of(2026, 3, 3)).toDouble(), today, utc))
		assertEquals("Jan 12, 2025", Format.day(at(LocalDate.of(2025, 1, 12)).toDouble(), today, utc))
		assertEquals("Today 3:00", Format.dayTime(at(today, 3).toDouble(), today, utc))
		assertEquals("", Format.day(0.0, today, utc))
	}

	@Test
	fun counts() {
		assertEquals("42 items", Format.items(42, 3))
		assertEquals("7 folders", Format.items(7, 7))
		assertEquals("1 item", Format.items(1, 0))
		assertEquals("Empty", Format.items(0, 0))
		assertEquals("", Format.items(null, null))
		assertEquals("14 photos", Format.things(List(14) { "image" }))
		assertEquals("1 video", Format.things(listOf("video")))
		assertEquals("3 items", Format.things(listOf("image", "video", "image")))
		assertEquals("2 files", Format.things(listOf("pdf", "image")))
		assertEquals("2 min ago", Format.ago(1000.0 - 150, 1000.0))
		assertEquals("38 %", Format.percent(0.384))
	}

	@Test
	fun videoTitles() {
		assertEquals("Severance · S02E04", Format.videoTitle("/Videos/Serien/Severance/Season 2/Severance.S02E04.Woes.Hollow.1080p.mkv"))
		assertEquals("Severance · S02E04", Format.videoTitle("/Videos/Serien/Severance/S02E04.mkv"))
		assertEquals("Dune", Format.videoTitle("/Videos/Filme/Dune.mkv"))
	}

	@Test
	fun fileLines() {
		val today = LocalDate.of(2026, 12, 8)
		val file = Entry("Mietvertrag.pdf", "/Documents/Mietvertrag.pdf", false, 2_400_000, at(LocalDate.of(2026, 3, 3)).toDouble(), "application/pdf", "pdf", false, false)
		assertEquals("2.4 MB", Format.fileLine(file, today).substringBefore(" ·"))
		val folder = file.copy(name = "Steuern", path = "/Documents/Steuern", dir = true, items = 42, folders = 2)
		assertEquals("42 items", Format.fileLine(folder, today))
	}
}

class PlanTest {
	@Test
	fun byDateFolders() {
		val taken = LocalDate.of(2026, 12, 3).atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
		assertEquals("/Photos/2026/12", Plan.folder("/Photos", true, taken, utc))
		assertEquals("/Photos/2026/12", Plan.folder("/Photos/", true, taken, utc))
		assertEquals("/Photos", Plan.folder("/Photos", false, taken, utc))
		assertEquals("/2026/12", Plan.folder("/", true, taken, utc))
		assertEquals("Photos / 2026 / 12", Plan.shown("/Photos", true, taken, utc))
	}

	@Test
	fun renaming() {
		assertEquals("IMG_1.jpg", Plan.name("IMG_1.jpg", "", 0, 3))
		assertEquals("Urlaub.jpg", Plan.name("IMG_1.jpg", "Urlaub", 0, 1))
		assertEquals("Urlaub 01.jpg", Plan.name("IMG_1.jpg", "Urlaub", 0, 14))
		assertEquals("Urlaub 14.mp4", Plan.name("VID.mp4", "Urlaub", 13, 14))
		assertEquals("Urlaub 001.jpg", Plan.name("a.jpg", "Urlaub", 0, 120))
		assertEquals("Notes", Plan.name("README", "Notes", 0, 1))
		assertEquals("a_b.jpg", Plan.name("x.jpg", "a/b", 0, 1))
	}

	@Test
	fun aJobInTheOrderTheyWereTaken() {
		val dec = LocalDate.of(2026, 12, 3).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
		val nov = LocalDate.of(2026, 11, 20).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
		val files = listOf(
			Shared("content://media/external/images/media/2", "B.jpg", 10, dec, dec, true),
			Shared("content://media/external/images/media/1", "A.jpg", 20, nov, nov, true),
		)
		val job = Plan.job("/Photos", files, byDate = true, rename = "Trip", deleteOriginals = true, now = 5, zone = utc)
		assertEquals(listOf("/Photos/2026/11/Trip 01.jpg", "/Photos/2026/12/Trip 02.jpg"), job.items.map { it.target })
		assertTrue(job.deleteOriginals)
		assertEquals("2 photos", job.title)
		val mixed = Plan.job("/", files + Shared("content://x/doc", "a.pdf", 1, dec, 0, false), byDate = false, rename = "", deleteOriginals = true, zone = utc)
		assertFalse(mixed.deleteOriginals)
		assertEquals("/a.pdf", mixed.items.last().target)
		assertNull(mixed.items.last().mtime)
	}

	@Test
	fun progressAndResume() {
		val a = UploadItem("u1", "a.jpg", 100, "/a.jpg", null, "image")
		val b = UploadItem("u2", "b.jpg", 300, "/b.jpg", null, "image")
		var job = UploadJob("j", "/", listOf(a, b), 0)
		assertEquals(0f, job.fraction)
		assertEquals(a, job.next())
		job = job.with(Plan.resume(a, 60))
		assertEquals(60L, job.sent)
		assertEquals(0.15f, job.fraction, 0.001f)
		job = job.with(job.items[0].copy(done = true)).with(Plan.resume(b, 900))
		assertEquals(400L, job.sent)
		assertTrue(job.complete.not() || job.items.all { it.done })
		assertEquals(1, job.doneCount)
		assertEquals(0L, Plan.resume(b, -5).offset)
		val again = UploadJob.of(parseJson(job.toJson().toString()))
		assertEquals(job, again)
	}
}

class ModelsTest {
	@Test
	fun entries() {
		val json = parseJson("""{"path":"/Documents","entries":[
			{"name":"Steuern","path":"/Documents/Steuern","dir":true,"size":0,"mtime":1.7e9,"kind":"other","favorite":true,"items":42,"folders":2},
			{"name":"scan.jpg","path":"/Documents/scan.jpg","dir":false,"size":1100000,"mtime":1.7e9,"kind":"image","thumb":true}]}""")
		val list = Entry.list(json)
		assertEquals(2, list.size)
		assertEquals("folder", list[0].type)
		assertEquals(42, list[0].items)
		assertEquals("image", list[1].type)
		assertNull(list[1].items)
		assertEquals("/Documents", list[1].parent)
		assertEquals("pdf", Entry("x.PDF", "/x.PDF", false, 1, 0.0, "", "other", false, false).type)
	}

	@Test
	fun duplicatesAndStorage() {
		val groups = DupeGroup.list(parseJson("""[{"size":200,"kind":"same","paths":["/a","/b","/c"],"each":100},{"size":50,"kind":"same","paths":["/d","/e"],"each":50},{"size":1,"paths":["/only"]}]"""))
		assertEquals(2, groups.size)
		assertEquals(3 to 250L, DupeGroup.total(groups))

		val du = Du.of(parseJson("""{"name":"/","path":"/","size":2000,"kinds":{"video":{"size":1360,"count":3},"image":{"size":500,"count":9},"other":{"size":40,"count":1},"pdf":{"size":100,"count":1}},"children":[
			{"name":"Videos","path":"/Videos","size":1360,"children":[{"name":"Serien","path":"/Videos/Serien","size":980,"children":[]},{"name":"Filme","path":"/Videos/Filme","size":380,"children":[]}]},
			{"name":"Photos","path":"/Photos","size":600,"children":[{"name":"2025","path":"/Photos/2025","size":300,"children":[]},{"name":"2026","path":"/Photos/2026","size":300,"children":[]}]},
			{"name":"(files)","path":"/","size":40,"files":true,"children":[]}]}"""))
		val largest = Du.largest(du)
		assertEquals(listOf("/Videos/Serien", "/Photos"), largest.map { it.first.path })
		assertEquals(1f, largest[0].second)
		assertEquals(600f / 980, largest[1].second, 0.001f)
		assertEquals(listOf("Videos" to 1360L, "Photos" to 500L, "Other" to 140L), Du.legend(du.kinds))
	}

	@Test
	fun tasksSharesBackupsStatus() {
		val task = NasTask.list(parseJson("""[{"id":"t1","type":"upscale","label":"Upscale","paths":["/IMG_3982.jpg"],"state":"waiting_pc","where":"","progress":0,"created":5}]""")).single()
		assertTrue(task.open)
		val share = Share.list(parseJson("""[{"id":"s","kind":"download","paths":["/a"],"url":"http://x/s/t","expires":100,"downloads":0,"max_downloads":null}]""")).single()
		assertTrue(share.active(50.0))
		assertFalse(share.active(150.0))
		val backups = Backup.list(parseJson("""{"iseeu":{"value":{"last":200,"ok":true,"size":1200000000,"host":"iseeu"},"updated":1},"cogi":{"value":{"last":100,"ok":false,"error":"locked"}}}"""))
		assertEquals(listOf("iseeu", "cogi"), backups.map { it.host })
		assertFalse(backups[1].ok)
		val status = Status.of(parseJson("""{"disk":{"total":4000,"free":1290,"used":2710},"worker":{"connected":true,"device":"iseeu"},"tasks":{"queued":2,"running":1}}"""))
		assertEquals(0.6775f, status.disk.fraction, 0.0001f)
		assertEquals("iseeu", status.workerName)
	}

	@Test
	fun paths() {
		assertEquals("Photos / 2026 / 12", Paths.display("/Photos/2026/12"))
		assertEquals("NAS", Paths.display("/"))
		assertEquals(listOf("/" to "NAS", "/Documents" to "Documents", "/Documents/Steuern" to "Steuern"), Paths.crumbs("/Documents/Steuern"))
		assertEquals("/", Paths.parent("/a"))
		assertEquals("/a/b.txt", Paths.join("/a/", "b.txt"))
		assertEquals("nas:/Videos/x.mkv", Paths.syncWhere("/Videos/x.mkv"))
	}

	@Test
	fun addresses() {
		assertEquals(listOf("http://10.8.0.1:8096", "http://192.168.178.22:8096"), Where.candidates("http://10.8.0.1:8097", null, false))
		assertEquals(listOf("http://192.168.178.22:8096", "http://10.8.0.1:8096", Where.EMULATOR), Where.candidates(null, null, true))
	}
}

class PhotosTest {
	private fun photo(path: String, day: LocalDate, place: String = "") = Photo(path, at(day), place, "", emptyList(), 0, 0)

	@Test
	fun aYearAgo() {
		val target = LocalDate.of(2025, 12, 8)
		val photos = listOf(
			photo("/p/a.jpg", LocalDate.of(2025, 12, 6), "Porto"),
			photo("/p/b.jpg", LocalDate.of(2025, 12, 9), "Lisbon"),
			photo("/p/c.jpg", LocalDate.of(2025, 12, 9), "Lisbon"),
			photo("/p/d.jpg", LocalDate.of(2025, 12, 20)),
		)
		val memory = YearAgo.pick(photos, target, utc)!!
		assertEquals(LocalDate.of(2025, 12, 9), memory.day)
		assertEquals("Lisbon", memory.place)
		assertEquals(2, memory.photos.size)
		assertEquals("Dec 9, 2025 · Lisbon · 2 photos", YearAgo.line(memory))
		assertNull(YearAgo.pick(listOf(photo("/p/d.jpg", LocalDate.of(2025, 12, 20))), target, utc))
	}

	@Test
	fun monthsAndAlbums() {
		val photos = listOf(
			photo("/Phone photos/2026/12/a.jpg", LocalDate.of(2026, 12, 1)),
			photo("/Phone photos/2026/11/b.jpg", LocalDate.of(2026, 11, 3)),
			photo("/Photos/Urlaub Lissabon/c.jpg", LocalDate.of(2026, 12, 4)),
			photo("/Photos/Urlaub Lissabon/d.mp4", LocalDate.of(2026, 12, 5)),
		)
		val months = Timeline.months(photos, utc)
		assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11)), months.map { it.first })
		assertEquals(listOf("d.mp4", "c.jpg", "a.jpg"), months[0].second.map { it.name })
		assertTrue(months[0].second[0].video)
		assertEquals("/Phone photos", Timeline.album("/Phone photos/2026/12/a.jpg"))
		assertEquals(listOf("/Photos/Urlaub Lissabon"), Timeline.albums(photos).map { it.first })
	}
}

class ProgressTest {
	@Test
	fun idsAsTheShellMakesThem() {
		// scripts/sync/adapters.py Progress.rid
		assertEquals("v-05c869de7a143bdfd806d0fd", Seen.id("video", "S02E04.mkv", 123456))
		assertEquals("p-4b259a934e12cf89525560f9", Seen.id("pdf", "Mietvertrag.pdf", 2400000))
		assertTrue(Seen.watched(93.0, 100.0))
		assertFalse(Seen.watched(50.0, 100.0))
	}

	@Test
	fun clocks() {
		var wall = 1_700_000_000_000L
		val clock = Hlc("p1", { wall })
		assertEquals("001700000000000-0000-p1", clock.now())
		assertEquals("001700000000000-0001-p1", clock.now())
		clock.observe("001700000000500-0003-other")
		assertEquals("001700000000500-0004-p1", clock.now())
		wall += 1000
		val later = clock.now()
		assertEquals("001700000001000-0000-p1", later)
		assertTrue(later > "001700000000500-0004-p1")
		clock.observe("garbage")
		assertTrue(clock.now() > later)
	}
}
