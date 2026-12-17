package dev.pshell.games.data

import dev.pshell.lib.ui.tr

/**
 * What the phone tells of pcore's deals (nothing else notifies the phone of
 * them: pcore's `free_game` and `game_sale` events go to the shells): a game
 * free now that was not told yet, a wish whose discount rose since it was
 * told, a wish that reached its target. Pure, the keys kept by the caller.
 */
object Tells {
	data class Tell(val key: String, val channel: String, val title: String, val text: String, val url: String)

	const val FREE = "free"
	const val SALE = "sale"

	/**
	 * [told]: keys told before (`free:<id>@<from>`, `target:<wish>`);
	 * [discounts]: the discount each wish was told at. The first time
	 * ([first]) nothing is told, everything is taken as known.
	 */
	fun fresh(free: List<FreeGame>, wishes: List<Wish>, told: Set<String>, discounts: Map<String, Int>, first: Boolean, now: Long): List<Tell> {
		if (first) return emptyList()
		val out = ArrayList<Tell>()
		for (game in free) {
			if (!game.now || (game.until in 1 until now)) continue
			val key = freeKey(game)
			if (key in told) continue
			out += Tell(key, FREE, tr("Free: %s", game.title), if (game.until > 0) tr("until %s", Format.moment(game.until, now)) else store(game.store), game.url)
		}
		for (wish in wishes) {
			val before = discounts[wish.id] ?: 0
			if (wish.atTarget && "target:${wish.id}" !in told) {
				out += Tell("target:${wish.id}", SALE, "${wish.title} ${wish.text}", tr("Target %s reached", Format.target(wish.target ?: 0)), wish.url)
			} else if (wish.discount > before) {
				out += Tell("sale:${wish.id}:${wish.discount}", SALE, "${wish.title} −${wish.discount} %", wish.text, wish.url)
			}
		}
		return out
	}

	fun freeKey(game: FreeGame) = "free:${game.id}@${game.from}"

	/** What is kept after telling: the discounts now (back at 0: told again later), targets reached and still there. */
	fun remember(free: List<FreeGame>, wishes: List<Wish>, told: Set<String>): Pair<Set<String>, Map<String, Int>> {
		val keys = free.filter { it.now }.map(::freeKey).toSet() + told.filter { it.startsWith("free:") } +
			wishes.filter { it.atTarget }.map { "target:${it.id}" }
		return keys.toList().takeLast(400).toSet() to wishes.associate { it.id to it.discount }
	}

	fun store(store: String) = when (store) {
		"epic" -> "Epic Games Store"
		"steam" -> "Steam"
		"gog" -> "GOG"
		else -> store
	}
}
