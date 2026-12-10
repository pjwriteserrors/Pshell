package dev.pshell.health.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import dev.pshell.health.train.DayFacts
import dev.pshell.health.train.FOOD
import dev.pshell.health.train.Ingredient
import dev.pshell.health.train.LevelEvent
import dev.pshell.health.train.Library
import dev.pshell.health.train.OpenFoodFacts
import dev.pshell.health.train.Put
import dev.pshell.health.train.Trainer
import dev.pshell.health.train.Vitals
import dev.pshell.lib.core.ApiError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The Train tab's side of the repo: the planner's records (`training` of the
 * user, `food` of the household), a [Trainer] over them, the daily settle and
 * review, what the watch knows of last night, the Claude food requests and
 * Open Food Facts (docs/health-app.md "Training").
 */
class Training(private val context: Context, private val repo: Repo) {
	val library: Library by lazy { Library.parse(context.assets.open("exercises.json").bufferedReader().use { it.readText() }) }
	val off = OpenFoodFacts()
	private val zone: ZoneId get() = ZoneId.systemDefault()

	/** the first pull of `training` reached pcore (before it, nothing is written that could hide the server's records) */
	@Volatile var pulled = false
		private set

	/** pcore refused the household scope (not deployed yet): food stays here, pending */
	@Volatile private var foodRefused = false

	fun trainer(): Trainer = Trainer(
		library, repo.training.all(), repo.food.all(), LocalDate.now(zone), zone, System.currentTimeMillis(), repo.core.account.value?.name.orEmpty(),
	)

	fun hasProfile(): Boolean = repo.training.get("profile") != null

	fun apply(puts: List<Put>) {
		if (puts.isEmpty()) return
		for (p in puts) {
			val records = if (p.col == FOOD) repo.food else repo.training
			if (p.delete) records.delete(p.id) else records.put(p.id, p.fields)
		}
		flushSoon()
	}

	fun apply(put: Put) = apply(listOf(put))

	fun delete(id: String) {
		repo.training.delete(id)
		flushSoon()
	}

	fun flushSoon() = repo.scope.launch { flush() }

	private suspend fun flush() {
		runCatching { repo.training.flush() }
		if (!foodRefused) runCatching { repo.food.flush() }
	}

	/** With the others in Repo.refresh: send, fetch, and once a day settle and review. */
	suspend fun sync() {
		runCatching { repo.training.flush() }
		if (runCatching { repo.training.pull() }.isSuccess) pulled = true
		val food = runCatching { repo.food.pull() }
		foodRefused = (food.exceptionOrNull() as? ApiError)?.status == 400
		if (!foodRefused) runCatching { repo.food.flush() }
		if (pulled) daily()
	}

	/** Once a day: skipped plan days count (levels may fall), then the optimizer's look. */
	fun daily() {
		val today = LocalDate.now(zone).toString()
		if (repo.prefs.raw.getString(DAILY, null) == today) return
		val trainer = trainer()
		if (trainer.plan == null) return
		repo.prefs.raw.edit().putString(DAILY, today).apply()
		val (puts, events) = trainer.settle(headaches())
		apply(puts)
		val (_, changes) = trainer().review(days(), headaches())
		apply(changes)
		lost(events)
	}

	fun lost(events: List<LevelEvent>) {
		events.firstOrNull()?.let { e -> repo.say("${e.group.label} fell to level ${e.to}") }
	}

	// ── what the watch and the health records know ─────────────────────────
	fun headaches(): Set<String> = repo.headaches().map { it.date }.toSet()

	/** Last night and this morning; [sleep] and [quality] as entered when there is no watch. */
	fun vitals(sleep: Int? = null, quality: String? = null): Vitals {
		val today = repo.today()
		val night = repo.night(today)
		val day = repo.day(today)
		val from = LocalDate.parse(today).minusDays(30).toString()
		val past = repo.days().filter { it.date >= from && it.date < today }
		fun mean(values: List<Int>) = values.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()
		val watch = night != null && night.total > 0
		return Vitals(
			sleep = night?.total?.takeIf { it > 0 } ?: sleep,
			hrv = day?.hrv?.takeIf { it > 0 }?.toDouble(),
			hrvBase = mean(past.map { it.hrv }),
			resting = day?.resting?.takeIf { it > 0 }?.toDouble(),
			restingBase = mean(past.map { it.resting }),
			quality = quality,
			watch = watch,
		)
	}

	/** The watch's sleep, HRV and resting HR of the last 60 days, for the optimizer. */
	fun days(): Map<String, DayFacts> {
		val today = LocalDate.now(zone)
		return (0L..60L).associate { back ->
			val date = today.minusDays(back).toString()
			val night = repo.night(date)
			val day = repo.day(date)
			date to DayFacts(date, sleep = night?.total?.takeIf { it > 0 }, hrv = day?.hrv?.takeIf { it > 0 }?.toDouble(), resting = day?.resting?.takeIf { it > 0 }?.toDouble())
		}.filterValues { it.sleep != null || it.hrv != null || it.resting != null }
	}

	// ── food ───────────────────────────────────────────────────────────────
	/** A request to Claude on a PC: a photo (JPEG ≤ 40 kB as base64) and/or a text. */
	fun ask(photo: String?, text: String): String {
		val id = "aq:${UUID.randomUUID()}"
		repo.training.put(id, mapOf("photo" to photo, "text" to text.trim().ifEmpty { null }, "from" to if (photo != null) "photo" else "text", "state" to "waiting", "at" to System.currentTimeMillis()).filterValues { it != null })
		flushSoon()
		return id
	}

	suspend fun searchOff(text: String): List<Ingredient> = withContext(Dispatchers.IO) { off.search(text, by = repo.core.account.value?.name.orEmpty()) }

	suspend fun barcode(code: String): Ingredient? = withContext(Dispatchers.IO) { off.barcode(code, by = repo.core.account.value?.name.orEmpty()) }

	companion object {
		private const val DAILY = "train-daily"
		const val PHOTO_LIMIT = 40_000

		/** A photo for a request: at most 640 px, JPEG, base64 of at most 40 kB. */
		fun photo(bitmap: Bitmap): String? {
			var side = 640
			while (side >= 200) {
				val scale = side.toFloat() / maxOf(bitmap.width, bitmap.height)
				val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
				for (quality in listOf(80, 65, 50, 38)) {
					val out = ByteArrayOutputStream()
					small.compress(Bitmap.CompressFormat.JPEG, quality, out)
					val text = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
					if (text.length <= PHOTO_LIMIT) return text
				}
				side -= 120
			}
			return null
		}
	}
}
