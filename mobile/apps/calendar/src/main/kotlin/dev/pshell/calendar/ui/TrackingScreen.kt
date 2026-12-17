package dev.pshell.calendar.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Switch
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Birthday
import dev.pshell.calendar.data.Birthdays
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.Parcels
import dev.pshell.calendar.data.Person
import dev.pshell.calendar.data.Repo
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Watch
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

enum class Kind {
	Parcels, Prices, Pages, Gifts;

	val label: String get() = when (this) {
		Parcels -> tr("Parcels")
		Prices -> tr("Prices")
		Pages -> tr("Pages")
		Gifts -> tr("Gifts")
	}
}

/** Mockup screen 4: parcels, prices, pages and gift ideas (core's watches). */
@Composable
fun TrackingScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val watches by repo.watches.collectAsState()
	val contacts by repo.contacts.collectAsState()
	var kind by rememberSaveable { mutableStateOf(Kind.Parcels) }
	var adding by remember { mutableStateOf<Kind?>(null) }
	var number by remember { mutableStateOf("") }
	var gift by remember { mutableStateOf<Watch?>(null) }
	var acting by remember { mutableStateOf<Watch?>(null) }
	val today = LocalDate.now()

	// shared text or a scan: add the parcel
	LaunchedEffect(nav.shared) {
		val text = nav.shared ?: return@LaunchedEffect
		nav.shared = null
		kind = Kind.Parcels
		number = Parcels.numberIn(text) ?: text.trim().take(40)
		adding = Kind.Parcels
	}

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { repo.refreshAll() }, bottom = 90) {
			dev.pshell.lib.ui.PageHeader(tr("Tracking"), actions = listOf(dev.pshell.lib.ui.HeaderAction("barcode_scan") {
				shell.scan { scanned ->
					number = Parcels.numberIn(scanned) ?: Parcels.clean(scanned)
					kind = Kind.Parcels
					adding = Kind.Parcels
				}
			}))
			dev.pshell.lib.ui.ChipRow(Modifier.padding(bottom = 12.dp)) {
				val counts = mapOf(
					Kind.Parcels to watches.count { it.parcel && !it.done }, Kind.Prices to watches.count { it.priceWatch },
					Kind.Pages to watches.count { it.page }, Kind.Gifts to 0,
				)
				for (k in Kind.entries) dev.pshell.lib.ui.KitChip(if ((counts[k] ?: 0) > 0) "${k.label} · ${counts[k]}" else k.label, kind == k) { kind = k }
			}

			when (kind) {
				Kind.Parcels -> {
					ClipboardOffer(repo, shell, watches) {
						number = it
						adding = Kind.Parcels
					}
					val open = watches.filter { it.parcel && !it.done }
					if (open.isNotEmpty()) Card(tight = true) {
						for (parcel in open) ParcelRow(parcel, today) { nav.push(Page.Parcel(parcel.id)) }
					}
					val done = watches.filter { it.parcel && it.done }
					if (done.isNotEmpty()) {
						Label(tr("Delivered"))
						Card(tight = true) { for (parcel in done.take(10)) ParcelRow(parcel, today) { nav.push(Page.Parcel(parcel.id)) } }
					}
					val fallen = watches.filter { it.priceWatch && (it.change ?: 0.0) < 0 }
					if (fallen.isNotEmpty()) {
						Label(tr("Prices"))
						Card(tight = true) { for (w in fallen) PriceRow(w) { acting = w } }
					}
				}
				Kind.Prices -> {
					val list = watches.filter { it.priceWatch }
					if (list.isNotEmpty()) Card(tight = true) { for (w in list) PriceRow(w) { acting = w } }
				}
				Kind.Pages -> {
					val list = watches.filter { it.page }
					if (list.isNotEmpty()) Card(tight = true) {
						for (w in list) ListRow("web", w.name, iconColor = Theme.colors.cyan, onClick = { acting = w },
							subtitle = { Sub(if (w.error.isNotEmpty()) w.error else w.value.ifEmpty { w.url }) })
					}
				}
				Kind.Gifts -> {
					val groups = remember(watches, contacts) { Birthdays.grouped(watches.filter { it.gift }, contacts, today) }
					for ((person, list) in groups) {
						val title = person?.let { p ->
							val day = p.birthday?.next(today)
							if (day == null) p.name else p.name + " · " + Say.short(day) + (p.birthday.age(day)?.let { " · $it" } ?: "")
						} ?: tr("Others")
						Label(title)
						Card(tight = true) {
							for (w in list) ListRow(
								"gift_outline", w.name, iconColor = Theme.colors.pink, onClick = { gift = w },
								subtitle = { Sub(w.price?.let { Say.money(it, w.currency) } ?: w.url.removePrefix("https://").substringBefore('/')) },
							) {
								if (w.url.isNotEmpty()) Box(Modifier.size(34.dp).clip(CircleShape).clickable { shell.open(w.url) }, contentAlignment = Alignment.Center) {
									Glyph("open_in_new", 18f, Theme.colors.muted)
								}
							}
						}
					}
				}
			}
		}
		Fab("plus", tr("Add")) {
			if (kind == Kind.Gifts) gift = Watch("", "product", "", "", "", false, "", "", null) else {
				number = ""
				adding = kind
			}
		}
	}

	when (adding) {
		Kind.Parcels -> AddParcel(repo, number) { adding = null }
		Kind.Prices -> AddPrice(repo) { adding = null }
		Kind.Pages -> AddPage(repo) { adding = null }
		else -> Unit
	}
	gift?.let { GiftDialog(repo, it.takeIf { w -> w.id.isNotEmpty() }) { gift = null } }
	acting?.let { WatchActions(repo, shell, it) { acting = null } }
}

/** `.li` of a price: target, price and how it moved */
@Composable
private fun PriceRow(w: Watch, onClick: () -> Unit) {
	ListRow(
		"tag_outline", w.name, iconColor = Theme.colors.blue, onClick = onClick,
		subtitle = { Sub(w.target?.let { tr("Target %s", Say.money(it, w.currency)) } ?: w.error.ifEmpty { w.url.removePrefix("https://").substringBefore('/') }) },
	) {
		Column(horizontalAlignment = Alignment.End) {
			w.price?.let { Text(Say.money(it, w.currency), color = Theme.colors.fg, style = Theme.text(15f, 700)) }
			w.change?.let { Text(Say.change(it, w.currency), color = if (it < 0) Theme.colors.green else Theme.colors.muted, style = Theme.text(11.5f, 600)) }
		}
	}
}

/** `.ask`: a tracking number on the clipboard that is not tracked yet */
@Composable
private fun ClipboardOffer(repo: Repo, shell: Shell, watches: List<Watch>, onTrack: (String) -> Unit) {
	var found by remember { mutableStateOf<Pair<String, String>?>(null) }
	var dismissed by rememberSaveable { mutableStateOf("") }
	LaunchedEffect(watches) {
		delay(300) // the clipboard opens only with the focus
		val number = Parcels.numberIn(shell.clipboardText()) ?: return@LaunchedEffect
		if (number == dismissed || watches.any { it.parcel && it.number == number }) {
			found = null
			return@LaunchedEffect
		}
		val carrier = repo.detect(number)?.get("name")?.str.orEmpty()
		found = number to carrier
	}
	val (number, carrier) = found ?: return
	Row(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(start = 14.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph("content_paste", 24f, Theme.colors.primary)
		Column(Modifier.weight(1f).clickable { dismissed = number; found = null }) {
			Text(number, color = Theme.colors.fg, style = Theme.text(14.5f, 700), maxLines = 1)
			Text(listOf(carrier, tr("from the clipboard")).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.fg, style = Theme.text(13.5f))
		}
		Btn(tr("Track"), {
			dismissed = number
			found = null
			onTrack(number)
		}, height = 36.dp, size = 13f, padding = 14.dp)
	}
}

@Composable
private fun AddParcel(repo: Repo, initial: String, onDismiss: () -> Unit) {
	var number by remember { mutableStateOf(initial) }
	var label by remember { mutableStateOf("") }
	var carrier by remember { mutableStateOf("") }
	val scope = rememberCoroutineScope()
	LaunchedEffect(number) {
		val clean = Parcels.clean(number)
		if (!Parcels.looksLike(clean)) {
			carrier = ""
			return@LaunchedEffect
		}
		delay(400)
		carrier = repo.detect(clean)?.get("name")?.str.orEmpty()
	}
	Ask(tr("Parcel"), tr("Track"), {
		scope.launch {
			val fields = mapOf("kind" to JsonPrimitive("parcel"), "number" to JsonPrimitive(Parcels.clean(number)), "label" to JsonPrimitive(label.trim()))
			if (repo.addWatch(fields)) onDismiss()
		}
	}, onDismiss, enabled = Parcels.looksLike(Parcels.clean(number))) {
		Field(number, { number = it }, tr("Tracking number"), mono = true, background = Theme.colors.surface2)
		Field(label, { label = it }, tr("Name"), background = Theme.colors.surface2)
		if (carrier.isNotEmpty()) Text(carrier, Modifier.padding(start = 16.dp), color = Theme.colors.muted, style = Theme.text(13f))
	}
}

@Composable
private fun AddPrice(repo: Repo, onDismiss: () -> Unit) {
	var url by remember { mutableStateOf("") }
	var target by remember { mutableStateOf("") }
	val scope = rememberCoroutineScope()
	Ask(tr("Price"), tr("Watch"), {
		scope.launch {
			val fields = buildMap<String, JsonElement> {
				put("kind", JsonPrimitive("product"))
				put("url", JsonPrimitive(url.trim()))
				target.replace(',', '.').toDoubleOrNull()?.let { put("target", JsonPrimitive(it)) }
			}
			if (repo.addWatch(fields)) onDismiss()
		}
	}, onDismiss, enabled = url.trim().startsWith("http")) {
		Field(url, { url = it }, tr("Link"), keyboard = KeyboardType.Uri, background = Theme.colors.surface2)
		Field(target, { target = it }, tr("Target price"), keyboard = KeyboardType.Decimal, background = Theme.colors.surface2)
	}
}

@Composable
private fun AddPage(repo: Repo, onDismiss: () -> Unit) {
	var url by remember { mutableStateOf("") }
	var selector by remember { mutableStateOf("") }
	var title by remember { mutableStateOf("") }
	val scope = rememberCoroutineScope()
	Ask(tr("Page"), tr("Watch"), {
		scope.launch {
			val fields = mapOf(
				"kind" to JsonPrimitive("element"), "url" to JsonPrimitive(url.trim()), "selector" to JsonPrimitive(selector.trim()),
				"title" to JsonPrimitive(title.trim()), "when" to JsonPrimitive("change"),
			)
			if (repo.addWatch(fields)) onDismiss()
		}
	}, onDismiss, enabled = url.trim().startsWith("http") && selector.isNotBlank()) {
		Field(url, { url = it }, tr("Link"), keyboard = KeyboardType.Uri, background = Theme.colors.surface2)
		Field(selector, { selector = it }, tr("CSS selector"), mono = true, background = Theme.colors.surface2)
		Field(title, { title = it }, tr("Name"), background = Theme.colors.surface2)
	}
}

/** Open, check now or remove a price or page watch. */
@Composable
private fun WatchActions(repo: Repo, shell: Shell, w: Watch, onDismiss: () -> Unit) {
	val scope = rememberCoroutineScope()
	var removing by remember { mutableStateOf(false) }
	if (removing) {
		Ask(tr("Remove %s?", w.name), tr("Remove"), {
			scope.launch { repo.deleteWatch(w.id) }
			onDismiss()
		}, onDismiss)
		return
	}
	Ask(w.name, tr("Open"), {
		shell.open(w.url)
		onDismiss()
	}, onDismiss, dismiss = null) {
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Check"), {
				scope.launch { repo.checkWatch(w.id) }
				onDismiss()
			}, primary = false, height = 40.dp, size = 14f, padding = 16.dp, icon = "refresh")
			Btn(tr("Remove"), { removing = true }, primary = false, height = 40.dp, size = 14f, padding = 16.dp, icon = "delete_outline")
		}
	}
}

/** A gift idea: the link, what it is, for whom (a contact) and the price to wait for. */
@Composable
internal fun GiftDialog(repo: Repo, gift: Watch?, preset: Person? = null, onDismiss: () -> Unit) {
	// an existing price watch taken over as the gift: saving changes that one
	var from by remember { mutableStateOf(gift) }
	var url by remember { mutableStateOf(gift?.url.orEmpty()) }
	var title by remember { mutableStateOf(gift?.title.orEmpty()) }
	var watch by remember { mutableStateOf(gift == null || (gift.url.isNotEmpty() && !gift.paused)) }
	var target by remember { mutableStateOf(gift?.target?.let(::plainMoney).orEmpty()) }
	var price by remember { mutableStateOf(gift?.price?.let(::plainMoney).orEmpty()) }
	var person by remember { mutableStateOf(gift?.person ?: preset) }
	var birthday by remember { mutableStateOf(gift?.person?.takeIf { it.contact.isEmpty() }?.birthday.orEmpty()) }
	var picking by remember { mutableStateOf(false) }
	var choosing by remember { mutableStateOf(false) }
	var removing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	if (picking) {
		ContactPicker(repo, { picked ->
			person = picked
			birthday = if (picked.contact.isEmpty()) birthday else ""
			picking = false
		}) { picking = false }
		return
	}
	if (choosing) {
		PriceWatchPicker(repo, { w ->
			from = w
			url = w.url
			title = w.title
			watch = !w.paused
			target = w.target?.let(::plainMoney).orEmpty()
			price = w.price?.let(::plainMoney).orEmpty()
			choosing = false
		}) { choosing = false }
		return
	}
	if (removing && gift != null) {
		Ask(tr("Remove %s?", gift.name), tr("Remove"), {
			scope.launch { repo.deleteWatch(gift.id) }
			onDismiss()
		}, { removing = false })
		return
	}
	val linked = url.trim().startsWith("http")
	val watched = linked && watch
	Ask(tr("Gift idea"), tr("Save"), {
		scope.launch {
			val fields = buildMap<String, JsonElement> {
				put("url", JsonPrimitive(if (linked) url.trim() else ""))
				put("title", JsonPrimitive(title.trim()))
				put("paused", JsonPrimitive(!watched))
				put("target", (if (watched) moneyOf(target) else null)?.let { JsonPrimitive(it) } ?: JsonNull)
				if (!watched) put("price", moneyOf(price)?.let { JsonPrimitive(it) } ?: JsonNull)
			}
			val who = person?.let { p -> if (p.contact.isEmpty()) p.copy(birthday = Birthday.parse(birthday)?.let { b -> "%02d-%02d".format(b.month, b.day) }.orEmpty()) else p }
			if (repo.saveGift(from?.id, fields, who)) onDismiss()
		}
	}, onDismiss, enabled = person != null && (linked || title.isNotBlank()), dismiss = if (gift != null) tr("Remove") else tr("Cancel"), onDismissButton = if (gift != null) ({ removing = true }) else null) {
		Field(title, { title = it }, tr("Name"), background = Theme.colors.surface2)
		Row(
			Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { picking = true }.padding(horizontal = 16.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("account_outline", 20f, Theme.colors.muted)
			Text(person?.name ?: tr("For"), Modifier.weight(1f), color = if (person == null) Theme.colors.muted else Theme.colors.fg, style = Theme.text(15f), maxLines = 1)
			if (person != null) Box(Modifier.size(28.dp).clip(CircleShape).clickable { person = null }, contentAlignment = Alignment.Center) {
				Glyph("close", 16f, Theme.colors.muted)
			}
		}
		if (person != null && person?.contact.isNullOrEmpty()) Field(birthday, { birthday = it }, tr("Birthday (MM-DD)"), keyboard = KeyboardType.Number, background = Theme.colors.surface2)
		if (gift == null) Row(
			Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { choosing = true }.padding(horizontal = 16.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("tag_outline", 20f, Theme.colors.muted)
			Text(if (from != null) from!!.name else tr("Price watch"), Modifier.weight(1f), color = if (from == null) Theme.colors.muted else Theme.colors.fg, style = Theme.text(15f), maxLines = 1)
			if (from != null) Box(Modifier.size(28.dp).clip(CircleShape).clickable { from = null }, contentAlignment = Alignment.Center) {
				Glyph("close", 16f, Theme.colors.muted)
			}
		}
		Field(url, { url = it }, tr("Link"), keyboard = KeyboardType.Uri, background = Theme.colors.surface2)
		if (linked) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
			Text(tr("Watch price"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
			Switch(watch, { watch = it }, colors = SwitchDefaults.colors(checkedTrackColor = Theme.colors.primary, checkedThumbColor = Theme.colors.onPrimary))
		}
		if (watched) Field(target, { target = it }, tr("Target price"), keyboard = KeyboardType.Decimal, background = Theme.colors.surface2)
		else Field(price, { price = it }, tr("Price"), keyboard = KeyboardType.Decimal, background = Theme.colors.surface2)
	}
}

private fun plainMoney(value: Double): String = Say.money(value, "").removeSuffix(" €").trim()

private fun moneyOf(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

/** The price watches (no person yet first), to take one over as a gift idea. */
@Composable
private fun PriceWatchPicker(repo: Repo, onPick: (Watch) -> Unit, onDismiss: () -> Unit) {
	val watches by repo.watches.collectAsState()
	val shown = watches.filter { it.kind == "product" && it.url.isNotEmpty() }.sortedBy { it.person != null }
	Ask(tr("Price watch"), tr("Cancel"), onDismiss, onDismiss, dismiss = null) {
		LazyColumn(Modifier.heightIn(max = 360.dp)) {
			items(shown, key = { it.id }) { w ->
				ListRow(
					"tag_outline", w.name, onClick = { onPick(w) },
					padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp),
					subtitle = { Sub(listOfNotNull(w.price?.let { Say.money(it, w.currency) }, w.person?.name).joinToString(" · ").ifEmpty { w.url.removePrefix("https://").substringBefore('/') }) },
				)
			}
		}
	}
}

/** The address book, searchable; a name that is not in it can be used as it is. */
@Composable
private fun ContactPicker(repo: Repo, onPick: (Person) -> Unit, onDismiss: () -> Unit) {
	val contacts by repo.contacts.collectAsState()
	var query by remember { mutableStateOf("") }
	LaunchedEffect(Unit) { if (contacts.isEmpty()) repo.refreshContacts() }
	val today = LocalDate.now()
	val words = query.trim().lowercase()
	val shown = contacts.filter { words.isEmpty() || it.name.lowercase().contains(words) || it.org.lowercase().contains(words) }
	Ask(tr("For"), tr("Cancel"), onDismiss, onDismiss, dismiss = null) {
		Field(query, { query = it }, tr("Search"), icon = "magnify", background = Theme.colors.surface2)
		LazyColumn(Modifier.heightIn(max = 360.dp)) {
			if (words.isNotEmpty() && shown.none { it.name.equals(query.trim(), ignoreCase = true) }) item {
				ListRow("account_outline", query.trim(), onClick = { onPick(Person("", query.trim(), "", false)) }, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp))
			}
			items(shown, key = { it.uid }) { contact -> ContactRow(contact, today) { onPick(Person(contact.uid, contact.name, contact.birthday, false)) } }
		}
	}
}

@Composable
private fun ContactRow(contact: Contact, today: LocalDate, onClick: () -> Unit) {
	val birthday = Birthday.parse(contact.birthday)
	val sub = birthday?.let { Say.short(it.next(today)) } ?: contact.org.takeIf { it.isNotEmpty() }
	ListRow(
		if (birthday != null) "cake_variant_outline" else "account_outline", contact.name,
		iconColor = if (birthday != null) Theme.colors.pink else Theme.colors.fg, onClick = onClick,
		padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp),
		subtitle = if (sub != null) ({ Sub(sub) }) else null,
	)
}

