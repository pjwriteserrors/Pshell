package dev.pshell.words.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingsGroup
import androidx.compose.runtime.collectAsState
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.words.App
import dev.pshell.words.data.Entry
import dev.pshell.words.data.Languages
import dev.pshell.words.data.Lookup
import dev.pshell.words.data.Sense

/** Mockup screen 2: an entry, like the launcher's >d. */
@Composable
fun EntryScreen(app: App, shell: Shell, nav: Nav, page: Page.Entry) {
	val repo = app.repo
	var attempt by remember(page) { mutableIntStateOf(0) }
	val lookup by produceState<Lookup?>(null, page, attempt) {
		value = null
		value = repo.lookup(page.word, page.lang, refresh = attempt > 0)
	}
	val entry = (lookup as? Lookup.Found)?.entry
	Body {
		BackHeader("", nav::pop)
		when (val state = lookup) {
			null -> Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Text(page.word, color = Theme.colors.muted, style = Theme.text(32f, 700, (-0.8).sp), maxLines = 2)
				CircularProgressIndicator(Modifier.size(20.dp), color = Theme.colors.primary, strokeWidth = 2.dp)
			}
			is Lookup.Found -> Found(app, shell, nav, state.entry)
			Lookup.None -> Column(Modifier.padding(horizontal = 2.dp)) {
				Text(page.word, color = Theme.colors.fg, style = Theme.text(32f, 700, (-0.8).sp))
				Text(tr("No entry"), Modifier.padding(top = 6.dp, bottom = 18.dp), color = Theme.colors.muted, style = Theme.text(14f))
				Btn(tr("Translate"), { nav.translate(page.word) }, icon = "translate", primary = false)
			}
			is Lookup.Failed -> Column(Modifier.padding(horizontal = 2.dp)) {
				Text(page.word, color = Theme.colors.fg, style = Theme.text(32f, 700, (-0.8).sp))
				Text(state.message, Modifier.padding(top = 6.dp, bottom = 18.dp), color = Theme.colors.muted, style = Theme.text(14f))
				Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					if (state.code == "netcore" || state.code == "signin") Btn(state.message, shell::openCore)
					else Btn(tr("Try again"), { attempt += 1 })
					Btn(tr("Translate"), { nav.translate(page.word) }, icon = "translate", primary = false)
				}
			}
		}
	}
}

@Composable
private fun Found(app: App, shell: Shell, nav: Nav, entry: Entry) {
	// `.word`: typeset like a dictionary – the language (tap: the other one), the headword in a serif
	val other = entry.langs.firstOrNull { it != entry.lang }
	Row(Modifier.padding(start = 2.dp, bottom = 6.dp)) {
		Pill(Languages.name(entry.lang), on = other != null, onClick = other?.let { { nav.pop(); nav.push(Page.Entry(entry.word, it)) } })
	}
	Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(entry.word, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(40f, 600, (-0.6).sp).copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, lineHeight = 44.sp))
		Box(
			Modifier.padding(bottom = 4.dp).size(52.dp).clip(dev.pshell.lib.ui.SquircleShape).background(Theme.colors.primary).clickable { app.speech.say(entry.word, entry.lang, entry.audio) },
			contentAlignment = Alignment.Center,
		) { Glyph("volume_high", 24f, Theme.colors.onPrimary) }
	}
	// `.meta`
	if (entry.meta.isNotEmpty()) Text(entry.meta, Modifier.padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 12.dp), color = Theme.colors.muted, style = Theme.text(13f))
	// `.pics`
	val pictures = entry.pictures.take(3)
	if (pictures.isNotEmpty()) Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for ((index, picture) in pictures.withIndex()) {
			AsyncImage(
				picture.url, picture.caption.ifEmpty { null },
				Modifier.weight(if (index == 0) 2f else 1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2),
				contentScale = ContentScale.Crop,
			)
		}
	}
	// `.sum`
	if (entry.summary.isNotEmpty()) Text(entry.summary, Modifier.padding(bottom = 12.dp), color = Theme.colors.fg, style = Theme.text(13.5f).copy(lineHeight = 20.sp))
	Card(modifier = Modifier) {
		for (sense in entry.senses) SenseRow(sense)
		if (entry.example.isNotEmpty()) Example(entry.example, entry.lang)
	}
	if (entry.synonyms.isNotEmpty()) {
		Label(tr("Synonyms"))
		Opt { for (word in entry.synonyms) Pill(word) { nav.lookUp(word, entry.lang) } }
	}
	if (entry.origin.isNotEmpty()) {
		Label(tr("Origin"))
		Text(entry.origin, Modifier.padding(bottom = 12.dp), color = Theme.colors.muted, style = Theme.text(13.5f).copy(lineHeight = 20.sp))
	}
	TranslateLink(app, nav, entry)
	// `.src`
	Row(
		Modifier.padding(top = 10.dp).clip(RoundedCornerShape(8.dp)).clickable { shell.open(entry.url) }.padding(vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Glyph("open_in_new", 13f, Theme.colors.faint)
		Text(entry.sources, color = Theme.colors.faint, style = Theme.text(11.5f))
	}
}

/** the way to Translate with the word filled in, its translation already shown */
@Composable
private fun TranslateLink(app: App, nav: Nav, entry: Entry) {
	val target by app.repo.target.collectAsState()
	val translation by produceState("", entry.word, entry.lang, target) {
		value = runCatching { app.repo.translator.translate(entry.word, entry.lang, target)?.text }.getOrNull().orEmpty()
	}
	SettingsGroup(Modifier.padding(top = 12.dp)) {
		SettingRow("translate", tr("Translate"), value = translation.takeIf { it.isNotBlank() && !it.equals(entry.word, ignoreCase = true) }, nav = true, onClick = { nav.translate(entry.word) })
	}
}

/** `.sense`: the number, its labels, the meaning */
@Composable
private fun SenseRow(sense: Sense) {
	Row(Modifier.fillMaxWidth().padding(start = if (sense.sub) 32.dp else 0.dp, top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Box(Modifier.padding(top = 1.dp).size(22.dp).clip(CircleShape).background(Theme.colors.surface3), contentAlignment = Alignment.Center) {
			Text(sense.n.ifEmpty { "•" }, color = Theme.colors.fg, style = Theme.text(if (sense.n.length > 2) 9f else 11f, 700), maxLines = 1)
		}
		Text(
			androidx.compose.ui.text.buildAnnotatedString {
				if (sense.tags.isNotEmpty()) {
					pushStyle(androidx.compose.ui.text.SpanStyle(color = Theme.colors.muted, fontSize = 11.sp))
					append(sense.tags.joinToString(", "))
					append("  ")
					pop()
				}
				append(sense.text)
			},
			Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f).copy(lineHeight = 20.sp),
		)
	}
}

/** `.ex`: the example, with a line of the primary colour before it */
@Composable
private fun Example(text: String, lang: String) {
	val quoted = if (lang == "de") "„$text“" else "“$text”"
	val line = Theme.colors.primary
	Text(
		quoted,
		Modifier.padding(top = 8.dp, bottom = 4.dp).fillMaxWidth().drawBehind {
			drawLine(line, Offset(1.5.dp.toPx(), 0f), Offset(1.5.dp.toPx(), size.height), 3.dp.toPx())
		}.padding(start = 13.dp, top = 2.dp, bottom = 2.dp),
		color = Theme.colors.muted, style = Theme.text(13.5f).copy(fontStyle = FontStyle.Italic, lineHeight = 19.sp),
	)
}

