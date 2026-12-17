package dev.pshell.calendar.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Birthday
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.ContactForm
import dev.pshell.calendar.data.People
import dev.pshell.calendar.data.Person
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Watch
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
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

// docs/mockups/calendar-people.html: People, Contact, New/edit contact, Birthday.

/** `.av`: the initials on the contact's own colour, with `.cake` on their birthday */
@Composable
fun Avatar(contact: Contact, size: Dp = 56.dp, font: Float = 18f, cake: Boolean = false) {
	val colors = listOf(Theme.colors.pink, Theme.colors.blue, Theme.colors.green, Theme.colors.amber, Theme.colors.cyan, Theme.colors.primary)
	Box(Modifier.size(size)) {
		Box(Modifier.fillMaxSize().clip(CircleShape).background(colors[People.colorIndex(contact.uid, colors.size)]), contentAlignment = Alignment.Center) {
			Text(People.initials(contact), color = Theme.colors.onPrimary, style = Theme.text(font, 700), maxLines = 1)
		}
		if (cake) Box(
			Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(22.dp).clip(CircleShape).background(Theme.colors.bg).padding(2.dp)
				.clip(CircleShape).background(Theme.colors.pink),
			contentAlignment = Alignment.Center,
		) { Glyph("cake_variant_outline", 12f, Theme.colors.bg) }
	}
}

/** Mockup screen 1: search, the next birthdays, A–Z. */
@Composable
fun PeopleScreen(app: App, nav: Nav) {
	val repo = app.repo
	val contacts by repo.contacts.collectAsState()
	var query by rememberSaveable { mutableStateOf("") }
	val minute = rememberMinute()
	val today = remember(minute) { LocalDate.now() }
	val shown = remember(contacts, query) { People.groups(People.search(contacts, query)) }
	val upcoming = remember(contacts, today) { People.upcoming(contacts, today) }

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { repo.refreshAll() }, bottom = 90) {
			dev.pshell.lib.ui.PageHeader(tr("People"), Modifier.padding(bottom = 10.dp))
			Field(query, { query = it }, tr("Search"), Modifier.padding(bottom = 14.dp), icon = "magnify")
			if (query.isBlank() && upcoming.isNotEmpty()) {
				Text(tr("Birthdays"), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12f, 600, 0.3.sp))
				Row(Modifier.padding(bottom = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					for ((contact, next) in upcoming) {
						val birthday = Birthday.parse(contact.birthday) ?: continue
						Column(Modifier.width(76.dp).clip(RoundedCornerShape(16.dp)).clickable { nav.push(Page.Contact(contact.uid)) }, horizontalAlignment = Alignment.CenterHorizontally) {
							Avatar(contact, cake = next == today)
							Text(contact.given.ifBlank { contact.name }, Modifier.padding(top = 7.dp), color = Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(
								People.stripLine(birthday, today), color = if (next == today) Theme.colors.pink else Theme.colors.muted,
								style = Theme.text(11.5f, if (next == today) 600 else 400), maxLines = 1,
							)
						}
					}
				}
			}
			if (shown.isNotEmpty()) Card(tight = true) {
				for ((letter, list) in shown) {
					Text(letter, Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp), color = Theme.colors.primary, style = Theme.text(12f, 700))
					for (contact in list) PersonRow(contact, today) { nav.push(Page.Contact(contact.uid)) }
				}
			}
		}
		Fab("plus", tr("Add")) { nav.push(Page.ContactEdit(null)) }
	}
}

@Composable
private fun PersonRow(contact: Contact, today: LocalDate, onClick: () -> Unit) {
	val birthday = Birthday.parse(contact.birthday)
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Avatar(contact, 42.dp, 15f)
		Column(Modifier.weight(1f)) {
			Text(contact.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			val line = birthday?.let { Say.short(it.next(today)) } ?: contact.org
			if (line.isNotEmpty() || contact.giftCount > 0) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				if (line.isNotEmpty()) Sub(line + if (contact.giftCount > 0) " ·" else "")
				if (contact.giftCount > 0) GiftBadge(contact.giftCount)
			}
		}
	}
}

/** `.gifts-badge` */
@Composable
private fun GiftBadge(count: Int) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		Glyph("gift_outline", 13f, Theme.colors.pink)
		Text("$count", color = Theme.colors.pink, style = Theme.text(11.5f))
	}
}

/** Mockup screen 2: a contact with its birthday, gift ideas, ways to reach and what is coming up together. */
@Composable
fun ContactScreen(app: App, shell: Shell, nav: Nav, uid: String) {
	val repo = app.repo
	val contacts by repo.contacts.collectAsState()
	val watches by repo.watches.collectAsState()
	val changes by repo.changes.collectAsState()
	val scope = rememberCoroutineScope()
	val fetched by produceState<Pair<Contact, List<Watch>>?>(null, uid, contacts) { value = repo.contact(uid) }
	val contact = contacts.firstOrNull { it.uid == uid } ?: fetched?.first
	var menu by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	var gift by remember { mutableStateOf<Watch?>(null) }
	val today = LocalDate.now()
	if (contact == null) {
		Body(onRefresh = { repo.refreshAll() }) { BackHead({ nav.pop() }) }
		return
	}
	val gifts = watches.filter { it.gift && it.person?.contact == uid }.ifEmpty { fetched?.second.orEmpty() }
	val together = remember(changes, contact) { People.together(contact, repo.eventsIn(today, today.plusDays(120)), today).take(6) }

	Body(onRefresh = { repo.refreshAll() }) {
		Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			dev.pshell.lib.ui.HeaderIcon("arrow_left", { nav.pop() }, ghost = true)
			Spacer(Modifier.weight(1f))
			IconBtn("pencil_outline") { nav.push(Page.ContactEdit(uid)) }
			Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					DropdownMenuItem({ Text(tr("Delete"), color = Theme.colors.red) }, {
						menu = false
						deleting = true
					})
				}
			}
		}
		Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Avatar(contact, 84.dp, 30f)
			Text(contact.name, Modifier.padding(top = 12.dp), color = Theme.colors.fg, style = Theme.text(24f, 700, (-0.4).sp), textAlign = TextAlign.Center)
			if (contact.org.isNotBlank()) Text(contact.org, Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center)
		}
		val phone = contact.phones.firstOrNull()
		val mail = contact.emails.firstOrNull()
		if (phone != null || mail != null) Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
			if (phone != null) Quick("phone_outline", tr("Call")) { shell.open("tel:" + phone.filter { it.isDigit() || it == '+' }) }
			if (phone != null) Quick("message_text_outline", tr("Message")) { shell.open("sms:" + phone.filter { it.isDigit() || it == '+' }) }
			if (mail != null) Quick("email_outline", tr("Mail")) { shell.open("mailto:$mail") }
		}
		Birthday.parse(contact.birthday)?.let { birthday ->
			val days = People.days(birthday, today)
			Row(
				Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.pink.copy(alpha = 0.12f)).padding(horizontal = 16.dp, vertical = 14.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				Glyph("cake_variant_outline", 28f, Theme.colors.pink)
				Column(Modifier.weight(1f)) {
					Text(People.date(birthday), color = Theme.colors.fg, style = Theme.text(15f, 600))
					val turns = People.turns(birthday, today)
					if (turns.isNotEmpty()) Text(turns, color = Theme.colors.muted, style = Theme.text(12.5f))
				}
				Column(horizontalAlignment = Alignment.End) {
					Text(
						when (days) {
							0L -> tr("Today")
							1L -> tr("Tomorrow")
							else -> "$days"
						}, color = Theme.colors.pink, style = Theme.text(22f, 700, (-0.5).sp),
					)
					if (days > 1) Text(tr("days"), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
			}
		}

		Label(tr("Gift ideas"))
		Card(tight = true) {
			for (w in gifts) ListRow("gift_outline", w.name, iconColor = Theme.colors.pink, onClick = { gift = w },
				subtitle = { Sub(listOfNotNull(w.url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/').takeIf { it.isNotEmpty() }, tr("watched").takeIf { w.price != null }).joinToString(" · ").ifEmpty { tr("Note") }) },
			) {
				w.price?.let { Text(Say.money(it, w.currency), color = Theme.colors.fg, style = Theme.text(14f, 700)) }
			}
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { gift = Watch("", "product", "", "", "", false, "", "", null) }.padding(10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Glyph("plus", 20f, Theme.colors.primary)
				Text(tr("Gift idea"), color = Theme.colors.primary, style = Theme.text(14f, 600))
			}
		}

		if (contact.phones.isNotEmpty() || contact.emails.isNotEmpty() || contact.address.isNotBlank() || contact.note.isNotBlank()) Card(tight = true) {
			contact.phones.forEachIndexed { i, number -> Kv("phone_outline", number, People.phoneLabel(contact.phoneType(i)), onClick = { shell.open("tel:" + number.filter { it.isDigit() || it == '+' }) }) }
			for (address in contact.emails) Kv("email_outline", address, onClick = { shell.open("mailto:$address") })
			if (contact.address.isNotBlank()) Kv("map_marker_outline", contact.address, onClick = { shell.open("geo:0,0?q=" + android.net.Uri.encode(contact.address)) })
			if (contact.note.isNotBlank()) Kv("note_text_outline", contact.note)
		}

		if (together.isNotEmpty()) {
			Label(tr("Together"))
			Card(tight = true) {
				for (event in together) Kv("calendar_month", event.title, if (event.allDay) Say.day(event.firstDay) else Say.day(event.firstDay) + " · " + Say.time(event.start), onClick = { nav.push(Page.Details(event)) })
			}
		}
	}
	gift?.let { w ->
		GiftDialog(repo, w.takeIf { it.id.isNotEmpty() }, preset = Person(contact.uid, contact.name, contact.birthday, false)) { gift = null }
	}
	if (deleting) Ask(tr("Delete %s?", contact.name), tr("Delete"), {
		deleting = false
		scope.launch { if (repo.deleteContact(contact)) nav.pop() }
	}, { deleting = false })
}

/** `.quick3` */
@Composable
private fun Quick(icon: String, label: String, onClick: () -> Unit) {
	Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Box(Modifier.size(64.dp, 44.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 20f) }
		Text(label, color = Theme.colors.muted, style = Theme.text(11.5f))
	}
}

/** Mockup screens 3 and 4: a new contact, or one edited (only what changed goes to core). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContactEditScreen(app: App, nav: Nav, uid: String?) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val original = remember(uid) { uid?.let { id -> repo.contacts.value.firstOrNull { it.uid == id } } }
	val start = remember(original) { original?.let(ContactForm::of) ?: ContactForm(phones = listOf("" to "mobile"), emails = listOf("")) }
	var given by remember { mutableStateOf(start.given) }
	var family by remember { mutableStateOf(start.family) }
	var birthday by remember { mutableStateOf(start.birthday) }
	var phones by remember { mutableStateOf(start.phones.ifEmpty { listOf("" to "mobile") }) }
	var emails by remember { mutableStateOf(start.emails.ifEmpty { listOf("") }) }
	var org by remember { mutableStateOf(start.org) }
	var address by remember { mutableStateOf(start.address) }
	var note by remember { mutableStateOf(start.note) }
	var withAddress by remember { mutableStateOf(start.address.isNotBlank()) }
	var withNote by remember { mutableStateOf(start.note.isNotBlank()) }
	var picking by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	var busy by remember { mutableStateOf(false) }
	val form = ContactForm(given, family, birthday, phones, emails, org, address, note)

	val save = save@{
		if (!form.valid || busy) return@save
		busy = true
		scope.launch {
			if (original == null) {
				val made = repo.createContact(form)
				if (made != null) {
					nav.pop()
					nav.push(Page.Contact(made))
				}
			} else if (repo.changeContact(original, form)) nav.pop()
			busy = false
		}
	}

	Column(Modifier.fillMaxSize()) {
		Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
			Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				IconBtn("close") { nav.pop() }
				Text(if (original == null) tr("New contact") else tr("Edit contact"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(18f, 700), maxLines = 1)
				Btn(tr("Save"), { save() }, height = 38.dp, size = 14f, padding = 18.dp, enabled = form.valid && !busy)
			}
		}
		Box(Modifier.weight(1f)) {
			Body(onRefresh = {}) {
				Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
					Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Fld(tr("First name"), given, { given = it }, Modifier.weight(1f))
						Fld(tr("Last name"), family, { family = it }, Modifier.weight(1f))
					}
					val day = Birthday.parse(birthday)
					Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).clickable { picking = true }.padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 10.dp)) {
						Column {
							Text(tr("Birthday"), Modifier.padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
							Row(verticalAlignment = Alignment.CenterVertically) {
								Text(day?.let(People::date) ?: tr("Birthday"), Modifier.weight(1f), color = if (day == null) Theme.colors.faint else Theme.colors.fg, style = Theme.text(15f))
								Glyph("cake_variant_outline", 18f, Theme.colors.pink)
							}
						}
					}
					phones.forEachIndexed { i, (number, type) ->
						Fld(tr("Phone"), number, { v -> phones = phones.toMutableList().also { it[i] = v to type } }, keyboard = KeyboardType.Phone)
					}
					emails.forEachIndexed { i, mail ->
						Fld(tr("Email"), mail, { v -> emails = emails.toMutableList().also { it[i] = v } }, keyboard = KeyboardType.Email)
					}
					Fld(tr("Company"), org, { org = it })
					if (withAddress) Fld(tr("Address"), address, { address = it }, single = false)
					if (withNote) Fld(tr("Note"), note, { note = it }, single = false)
					FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
						if (!withAddress) AddChip(tr("Address")) { withAddress = true }
						if (!withNote) AddChip(tr("Note")) { withNote = true }
						AddChip(tr("Phone")) { phones = phones + ("" to "mobile") }
						AddChip(tr("Email")) { emails = emails + "" }
					}
					if (original != null) Btn(tr("Delete"), { deleting = true }, Modifier.padding(top = 10.dp), primary = false, icon = "delete_outline", height = 40.dp, size = 14f, padding = 16.dp)
				}
			}
		}
	}
	if (picking) BirthdaySheet(birthday, { birthday = it; picking = false }) { picking = false }
	if (deleting && original != null) Ask(tr("Delete %s?", original.name), tr("Delete"), {
		deleting = false
		scope.launch {
			if (repo.deleteContact(original)) {
				nav.pop()
				if (nav.pages.lastOrNull() == Page.Contact(original.uid)) nav.pop()
			}
		}
	}, { deleting = false })
}

/** `.chip` with a plus */
@Composable
private fun AddChip(text: String, onClick: () -> Unit) {
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Glyph("plus", 15f)
		Text(text, color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1)
	}
}

/** `.fld`: a label over the value */
@Composable
private fun Fld(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text, single: Boolean = true) {
	var focused by remember { mutableStateOf(false) }
	Column(
		modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2)
			.then(if (focused) Modifier.border(2.dp, Theme.colors.primary, RoundedCornerShape(16.dp)) else Modifier)
			.padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 10.dp),
	) {
		Text(label, Modifier.padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
		Box {
			if (value.isEmpty()) Text(label, color = Theme.colors.faint, style = Theme.text(15f))
			BasicTextField(
				value, onChange, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }, singleLine = single, minLines = if (single) 1 else 2,
				textStyle = Theme.text(15f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = if (keyboard == KeyboardType.Text) androidx.compose.ui.text.input.KeyboardCapitalization.Words else androidx.compose.ui.text.input.KeyboardCapitalization.None),
			)
		}
	}
}

/** Mockup screen 4: day, month and year on wheels, "Year unknown", when it comes next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BirthdaySheet(value: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
	val today = LocalDate.now()
	val initial = Birthday.parse(value)
	val years = remember { (1900..today.year).toList() }
	var day by remember { mutableIntStateOf(initial?.day ?: today.dayOfMonth) }
	var month by remember { mutableIntStateOf(initial?.month ?: today.monthValue) }
	var year by remember { mutableIntStateOf(initial?.year ?: 1990) }
	var unknown by remember { mutableStateOf(initial != null && initial.year == null) }
	val length = YearMonth.of(if (unknown) 2000 else year, month).lengthOfMonth()
	val picked = Birthday(month, day.coerceAtMost(length), if (unknown) null else year)
	ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), dragHandle = {
			Box(Modifier.padding(top = 12.dp, bottom = 18.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.line))
		}) {
		Column(Modifier.padding(start = 22.dp, end = 22.dp, bottom = 30.dp).navigationBarsPadding()) {
			Text(tr("Birthday"), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp))
			Box(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 14.dp).height(220.dp)) {
				Box(Modifier.align(Alignment.Center).fillMaxWidth().height(44.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2))
				Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Wheel((1..31).map { "$it" }, day - 1, { day = it + 1 }, Modifier.weight(1f))
					Wheel(Month.entries.map { it.getDisplayName(TextStyle.FULL, Lang.locale) }, month - 1, { month = it + 1 }, Modifier.weight(1.6f))
					Wheel(years.map { "$it" }, years.indexOf(year).coerceAtLeast(0), { year = years[it] }, Modifier.weight(1.2f), enabled = !unknown)
				}
			}
			Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { unknown = !unknown }.padding(horizontal = 4.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
				Text(tr("Year unknown"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
				Switch(unknown, { unknown = it }, colors = SwitchDefaults.colors(checkedTrackColor = Theme.colors.primary, checkedThumbColor = Theme.colors.onPrimary))
			}
			Text(
				buildAnnotatedString {
					append(tr("Next:") + " ")
					withStyle(SpanStyle(color = Theme.colors.pink, fontWeight = FontWeight(700))) { append(People.nextLine(picked, today)) }
				},
				Modifier.fillMaxWidth().padding(bottom = 16.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center,
			)
			Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Btn(tr("Remove"), { onDone("") }, Modifier.weight(1f), primary = false, height = 52.dp, size = 15f)
				Btn(tr("Done"), { onDone(picked.api()) }, Modifier.weight(1f), icon = "check", height = 52.dp, size = 15f)
			}
		}
	}
}

/** `.wheel`: five rows, the middle one picked */
@Composable
private fun Wheel(items: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
	val state = rememberLazyListState(selected.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
	val fling = rememberSnapFlingBehavior(state, SnapPosition.Center)
	val center by remember {
		derivedStateOf {
			val info = state.layoutInfo
			val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
			info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index ?: selected
		}
	}
	LaunchedEffect(center, state.isScrollInProgress) { if (!state.isScrollInProgress && center != selected) onSelect(center) }
	LazyColumn(
		modifier.height(220.dp).alpha(if (enabled) 1f else 0.35f), state, contentPadding = PaddingValues(vertical = 88.dp),
		flingBehavior = fling, userScrollEnabled = enabled, horizontalAlignment = Alignment.CenterHorizontally,
	) {
		itemsIndexed(items) { i, text ->
			Box(Modifier.height(44.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
				Text(text, color = if (i == center) Theme.colors.fg else Theme.colors.faint, style = if (i == center) Theme.text(18f, 600) else Theme.text(15f), maxLines = 1)
			}
		}
	}
}
