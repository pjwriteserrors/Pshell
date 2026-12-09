package dev.pshell.nas.data

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** The Photos screen's order: months, newest first; albums as the folders the pictures are in. */
object Timeline {
	fun months(photos: List<Photo>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<YearMonth, List<Photo>>> =
		photos.filter { it.taken > 0 }.sortedByDescending { it.taken }
			.groupBy { YearMonth.from(Instant.ofEpochSecond(it.taken).atZone(zone)) }
			.toList().sortedByDescending { it.first }

	private val dated = Regex("/(19|20)\\d{2}(/\\d{1,2})?(/\\d{1,2})?$")

	/** "/Phone photos/2026/12" and "/Phone photos/2025" are dates, not albums: their folder is "/Phone photos" */
	fun album(path: String): String {
		val folder = Paths.parent(path)
		return dated.replace(folder, "").ifEmpty { "/" }
	}

	/** the folders with pictures, biggest first, the camera's own one left out */
	fun albums(photos: List<Photo>, camera: String = "/Phone photos"): List<Pair<String, List<Photo>>> =
		photos.groupBy { album(it.path) }.filterKeys { it != camera && it != "/" }.toList().sortedByDescending { it.second.size }

	fun entry(photo: Photo): Entry = Entry(photo.name, photo.path, false, 0, photo.taken.toDouble(), "", if (photo.video) "video" else "image", true, false)
}
