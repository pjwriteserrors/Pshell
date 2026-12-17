package dev.pshell.games.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.games.App
import dev.pshell.games.data.Format
import dev.pshell.games.data.FreeGame
import dev.pshell.games.data.Share
import dev.pshell.games.data.Wish
import dev.pshell.lib.ui.BigNumber
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** Screen 5: the deals – what is free now and soon (pcore, Epic and Steam) | the wish list. */
@Composable
fun DealsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	var adding by remember { mutableStateOf(false) }
	Body({ repo.refreshDeals() }) {
		PageHeader(tr("Deals"), actions = if (nav.deal == 1) listOf(HeaderAction("plus") { adding = true }) else emptyList())
		Segmented(listOf(tr("Free"), tr("Wishlist")), nav.deal, { nav.deal = it }, Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp))
		if (nav.deal == 0) FreeList(app, shell) else WishList(app, shell)
	}
	if (adding) AddWish(app) { adding = false }
}

@Composable
private fun FreeList(app: App, shell: Shell) {
	val repo = app.repo
	val free by repo.free.collectAsState()
	val soon by repo.soon.collectAsState()
	val now = System.currentTimeMillis() / 1000
	if (free.isEmpty()) EmptyState("gift_outline", tr("Nothing free"))
	else {
		FreeHero(app, free.first(), now) { shell.open(free.first().url) }
		if (free.size > 1) Card(tight = true) { for (game in free.drop(1)) FreeRow(app, game, now) { shell.open(game.url) } }
	}
	if (soon.isNotEmpty()) {
		Label(tr("Next week"))
		Card(tight = true) { for (game in soon) FreeRow(app, game, now, null) }
	}
}

/** the first free game, big: its picture, a countdown, Get */
@Composable
private fun FreeHero(app: App, game: FreeGame, now: Long, onGet: () -> Unit) {
	Box(Modifier.padding(bottom = 12.dp).fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(30.dp)).clickable(onClick = onGet)) {
		Picture(app, game.image, game.title, Modifier.fillMaxSize(), radius = 0.dp)
		Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0.35f to androidx.compose.ui.graphics.Color.Transparent, 1f to androidx.compose.ui.graphics.Color(0xD9000000))))
		val left = if (game.until > 0) Format.left(game.until, now) else ""
		if (left.isNotEmpty()) KitPill(tr("%s left", left), Tone.Ok, "timer_outline", Modifier.align(Alignment.TopStart).padding(14.dp))
		Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Column(Modifier.weight(1f)) {
				StoreTag(game.store)
				Text(game.title, Modifier.padding(top = 6.dp), color = androidx.compose.ui.graphics.Color.White, style = Theme.text(22f, 750, (-0.5).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
			}
			Btn(tr("Get"), onGet, height = 42.dp, size = 14f, padding = 18.dp)
		}
	}
}

/** `.free`: the store's picture, the title, the store and until when, Get. */
@Composable
private fun FreeRow(app: App, game: FreeGame, now: Long, onGet: (() -> Unit)?) {
	Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Picture(app, game.image, game.title, Modifier.size(120.dp, 68.dp).alpha(if (onGet == null) 0.7f else 1f))
		Column(Modifier.weight(1f)) {
			Text(game.title, color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				StoreTag(game.store)
				val time = when {
					onGet == null && game.from > 0 -> tr("from %s", Format.moment(game.from, now))
					game.until > 0 -> tr("until %s", Format.moment(game.until, now))
					else -> ""
				}
				if (time.isNotEmpty()) Text(time, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
			}
		}
		if (onGet != null) Btn(tr("Get"), onGet, height = 34.dp, size = 13f, padding = 14.dp)
	}
}

/** `.free .store` */
@Composable
private fun StoreTag(store: String) {
	Text(
		store.uppercase(), Modifier.clip(RoundedCornerShape(5.dp)).background(Theme.colors.surface3).padding(horizontal = 6.dp, vertical = 2.dp),
		color = Theme.colors.fg, style = Theme.text(10f, 700), maxLines = 1,
	)
}

/** the wish list with the stores' prices; on sale first */
@Composable
private fun WishList(app: App, shell: Shell) {
	val repo = app.repo
	val wishes by repo.wishes.collectAsState()
	val scope = rememberCoroutineScope()
	var open by remember { mutableStateOf<Wish?>(null) }
	val sale = wishes.filter { it.onSale || it.atTarget }.sortedByDescending { it.discount }
	val watching = wishes.filter { it !in sale }
	if (wishes.isEmpty()) EmptyState("heart_outline", tr("Wishlist empty"))
	sale.firstOrNull()?.takeIf { it.onSale }?.let { best ->
		Hero(Modifier.padding(bottom = 12.dp), accent = Theme.colors.green, onClick = { open = best }) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Picture(app, best.image.ifEmpty { steamHeader(best) }, best.title, Modifier.size(96.dp, 64.dp), radius = 16.dp)
				Column(Modifier.weight(1f)) {
					BigNumber("−${best.discount} %", size = 32f, color = Theme.colors.green)
					Text(best.title, color = Theme.colors.fg, style = Theme.text(14.5f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Text(listOfNotNull(best.text.ifEmpty { null }, if (best.atTarget) tr("target reached") else null).joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				}
			}
		}
	}
	if (sale.isNotEmpty()) {
		Label(tr("On sale"))
		Card(tight = true) { for (wish in sale) WishRow(app, wish) { open = wish } }
	}
	if (watching.isNotEmpty()) {
		Label(tr("Watching"))
		Card(tight = true) { for (wish in watching) WishRow(app, wish) { open = wish } }
	}
	open?.let { wish ->
		WishSheet(app, wish, onOpen = { shell.open(wish.url) }, onDismiss = { open = null }) { scope.launch { repo.unwish(wish) } }
	}
}

/** `.li.wish`: the picture, the title, the discount or the target, the price. */
@Composable
private fun WishRow(app: App, wish: Wish, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Picture(app, wish.image.ifEmpty { steamHeader(wish) }, wish.title, Modifier.size(42.dp), radius = 14.dp)
		Column(Modifier.weight(1f)) {
			Text(wish.title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				if (wish.onSale) Text(
					"−${wish.discount} %", Modifier.clip(RoundedCornerShape(6.dp)).background(Theme.colors.green).padding(horizontal = 6.dp, vertical = 2.dp),
					color = Theme.colors.bg, style = Theme.text(11f, 800), maxLines = 1,
				)
				val note = when {
					wish.atTarget -> tr("target reached")
					wish.lowest -> tr("lowest so far")
					wish.target != null -> tr("Target %s", Format.target(wish.target))
					else -> dev.pshell.games.data.Tells.store(wish.store)
				}
				Text(note, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
			}
		}
		Column(horizontalAlignment = Alignment.End) {
			if (wish.text.isNotEmpty()) Text(wish.text, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1)
			if (wish.onSale && wish.initial != null && wish.initial > (wish.final ?: 0)) Text(
				Format.euros(wish.initial), color = Theme.colors.muted,
				style = Theme.text(11f, 600).merge(TextStyle(textDecoration = TextDecoration.LineThrough)), maxLines = 1,
			)
		}
	}
}

private fun steamHeader(wish: Wish) =
	if (wish.store == "steam" && wish.key.all(Char::isDigit)) "https://shared.cloudflare.steamstatic.com/store_item_assets/steam/apps/${wish.key}/header.jpg" else ""

/** A store link (pasted) as a wish. */
@Composable
private fun AddWish(app: App, onDismiss: () -> Unit) {
	val scope = rememberCoroutineScope()
	var text by remember { mutableStateOf("") }
	val request = Share.parse(text)
	KitSheet(onDismiss, tr("Add to wishlist")) {
		Field(text, { text = it }, tr("Store link"), Modifier.padding(bottom = 16.dp), icon = "link_variant")
		Btn(request?.title ?: tr("Add"), {
			val wanted = request ?: return@Btn
			scope.launch { if (app.repo.wish(wanted) != null) onDismiss() }
		}, Modifier.fillMaxWidth(), icon = "heart_outline", height = 52.dp, enabled = request != null)
	}
}

/** A wish: its store page, a target price, removing it. */
@Composable
private fun WishSheet(app: App, wish: Wish, onOpen: () -> Unit, onDismiss: () -> Unit, onRemove: () -> Unit) {
	val scope = rememberCoroutineScope()
	var target by remember(wish.id) { mutableStateOf(wish.target?.let { Format.target(it).removeSuffix(" €") }.orEmpty()) }
	KitSheet(onDismiss, wish.title) {
		Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Field(target, { target = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(9) }, tr("Target €"), Modifier.weight(1f), icon = "target",
				keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal)
			Btn(tr("Set"), {
				scope.launch { if (app.repo.target(wish, Format.cents(target))) onDismiss() }
			}, height = 48.dp, padding = 16.dp, enabled = target.isEmpty() || Format.cents(target) != null)
		}
		Card(tight = true) {
			if (wish.url.isNotEmpty()) ListRow("open_in_new", tr("Store page"), onClick = { onOpen(); onDismiss() })
			ListRow("delete_outline", tr("Remove"), iconColor = Theme.colors.red, onClick = { onRemove(); onDismiss() })
		}
	}
}
