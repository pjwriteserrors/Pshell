package dev.pshell.lib.viewer

import dev.pshell.lib.ui.Lang

import dev.pshell.lib.ui.tr
import java.util.Locale

/** A subtitle file to show with a video: where it is, its name and language. */
data class SubtitleTrack(val url: String, val name: String, val language: String, val mime: String)

/**
 * The subtitle files lying beside a video, as the desktop player finds them
 * (and Whisper on the PC writes them): `Film.srt`, `Film.de.srt`,
 * `Film.German.vtt`. Only SubRip and WebVTT – what ExoPlayer reads sideloaded.
 */
object Subtitles {
	const val SRT = "application/x-subrip"
	const val VTT = "text/vtt"

	/** One file found: its name in the folder, the language part ("" when none) and its type. */
	data class Found(val name: String, val language: String, val mime: String)

	fun mimeOf(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
		"srt" -> SRT
		"vtt" -> VTT
		else -> null
	}

	/** The subtitle files among [names] that belong to [video] (a file name), the plain one first, then by language. */
	fun beside(video: String, names: Collection<String>): List<Found> {
		val stem = video.substringAfterLast('/').substringBeforeLast('.')
		if (stem.isEmpty()) return emptyList()
		return names.mapNotNull { name ->
			val mime = mimeOf(name) ?: return@mapNotNull null
			val base = name.substringBeforeLast('.')
			when {
				base.equals(stem, ignoreCase = true) -> Found(name, "", mime)
				base.startsWith("$stem.", ignoreCase = true) -> {
					val tag = base.substring(stem.length + 1)
					if (tag.isEmpty() || tag.contains('/')) null else Found(name, tag, mime)
				}
				else -> null
			}
		}.sortedWith(compareBy({ it.language.isNotEmpty() }, { it.language.lowercase() }))
	}

	/** "de" → "German", "German" stays, "forced" stays as it is, "" → "Subtitles". */
	fun label(language: String): String {
		if (language.isEmpty()) return tr("Subtitles")
		val code = language.substringBefore('.').substringBefore('-').substringBefore('_')
		if (code.length in 2..3 && code.all { it.isLetter() }) {
			val name = Locale.forLanguageTag(code.lowercase()).getDisplayLanguage(Lang.locale)
			if (name.isNotEmpty() && !name.equals(code, ignoreCase = true)) return name
		}
		return language.replaceFirstChar { it.uppercase() }
	}

	/** The language code for the player ("de"), null when the tag is not one. */
	fun code(language: String): String? {
		val code = language.substringBefore('.').substringBefore('-').substringBefore('_').lowercase()
		if (code.length in 2..3 && code.all { it in 'a'..'z' }) {
			val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
			if (name.isNotEmpty() && name.lowercase() != code) return code
		}
		return Locale.getISOLanguages().firstOrNull { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).equals(language, ignoreCase = true) || Locale.forLanguageTag(it).getDisplayLanguage(Lang.locale).equals(language, ignoreCase = true) }
	}
}

/** Times on the seek bar: "18:52", "1:02:03", the rest as "−30:11". */
object Clock {
	fun of(ms: Long): String {
		val total = (ms.coerceAtLeast(0) / 1000)
		val hours = total / 3600
		val minutes = (total % 3600) / 60
		val seconds = total % 60
		return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
	}

	fun left(position: Long, duration: Long): String = "−" + of((duration - position).coerceAtLeast(0))

	/** Where a fraction of the bar lies in the video. */
	fun at(fraction: Float, duration: Long): Long = (fraction.coerceIn(0f, 1f) * duration).toLong()
}
