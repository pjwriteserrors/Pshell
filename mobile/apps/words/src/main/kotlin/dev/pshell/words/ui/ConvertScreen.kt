package dev.pshell.words.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.words.App
import dev.pshell.words.data.Convert
import dev.pshell.words.data.ConvertView

private val examples = listOf("10 km mi", "72 f c", "1/2 cup ml", "3 h in min", "255 in hex")

/** Mockup docs/mockups/old-app-rest.html, Words › Convert: units offline, money at the PC's rates kept here. */
@Composable
fun ConvertScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val rates by repo.rates.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	val keyboard = LocalSoftwareKeyboardController.current
	val query = nav.convert
	val result = remember(query, rates) { Convert.convert(query, rates?.rates) }
	val money = result.money
	// money asks a PC for today's table, as the PC does while its converter is open
	LaunchedEffect(money, pcs.count { it.linked }) { if (money) repo.refreshRates() }
	Body {
		dev.pshell.lib.ui.LargeTitle("Convert", Modifier.padding(bottom = 10.dp))
		// `.cv-in`
		Row(
			Modifier.padding(bottom = 14.dp).fillMaxWidth().height(54.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2).padding(start = 16.dp, end = 10.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("swap_horizontal", 21f, Theme.colors.muted)
			Box(Modifier.weight(1f)) {
				if (query.isEmpty()) Text("100 usd eur", color = Theme.colors.faint, style = Theme.text(17f), maxLines = 1)
				BasicTextField(
					query, { nav.convert = it }, Modifier.fillMaxWidth(), singleLine = true,
					textStyle = Theme.text(17f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
					keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
				)
			}
			if (query.isNotEmpty()) Box(Modifier.size(32.dp).clip(CircleShape).clickable { nav.convert = "" }, contentAlignment = Alignment.Center) {
				Glyph("close", 18f, Theme.colors.muted)
			}
		}
		when {
			result.ok -> Answer(result, if (money) rates?.let(ConvertView::rateLine).orEmpty() else result.note, shell)
			money -> Hero("", "", if (pcs.any { it.linked }) "Asking for rates" else "No rates yet")
			result.message.isNotEmpty() -> Hero("", "", result.message)
		}
		dev.pshell.lib.ui.Section("Try")
		Opt {
			for (example in examples) Pill(example) { nav.convert = example }
		}
	}
}

@Composable
private fun Answer(result: Convert.Result, meta: String, shell: Shell) {
	val first = result.rows.first()
	// two value cards: what was typed, and the answer (tap copies it)
	ValueCard("From", ConvertView.from(result), false) {}
	Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
		Box(Modifier.size(36.dp).clip(CircleShape).background(Theme.colors.surface3), contentAlignment = Alignment.Center) { Glyph("arrow_down", 18f, Theme.colors.fg) }
	}
	ValueCard("To", ConvertView.shown(first), true) { shell.copy(first.plain) }
	if (meta.isNotEmpty()) Text(meta, Modifier.padding(start = 4.dp, top = 8.dp, bottom = 12.dp), color = Theme.colors.faint, style = Theme.text(12f))
	else Box(Modifier.height(12.dp))
	val others = result.rows.drop(1).take(3)
	if (others.isEmpty()) return
	Card(tight = true) {
		Column {
			others.forEachIndexed { index, row ->
				if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Theme.colors.line)
				// `.cv-row`
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { shell.copy(row.plain) }.padding(horizontal = 12.dp, vertical = 11.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Text(row.symbol, Modifier.width(56.dp), color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1)
					val value = if (result.money) ConvertView.shown(row) else ConvertView.shown(row.copy(symbol = ""))
					Text(value, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
					Glyph("content_copy", 18f, Theme.colors.faint)
				}
			}
		}
	}
}

/** `.cv-hero` */
@Composable
private fun Hero(from: String, to: String, meta: String) {
	Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
		if (from.isNotEmpty()) Text(from, color = Theme.colors.muted, style = Theme.text(14f), textAlign = TextAlign.Center)
		if (to.isNotEmpty()) Text(to, Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(40f, 600), textAlign = TextAlign.Center, maxLines = 2)
		if (meta.isNotEmpty()) Text(meta, Modifier.padding(top = 6.dp), color = Theme.colors.faint, style = Theme.text(12f), textAlign = TextAlign.Center)
	}
}

/** a value of the converter: a small label, the value big; the answer is tinted */
@Composable
private fun ValueCard(label: String, value: String, answer: Boolean, onClick: () -> Unit) {
	val c = Theme.colors
	Column(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(if (answer) c.primary.copy(alpha = 0.16f) else c.surface).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 16.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(label, Modifier.weight(1f), color = if (answer) c.primary else c.muted, style = Theme.text(12.5f, 600))
			if (answer) Glyph("content_copy", 16f, c.primary)
		}
		Text(value, Modifier.padding(top = 4.dp), color = c.fg, style = Theme.text(if (answer) 34f else 22f, if (answer) 750 else 600, (-0.6).sp), maxLines = 2)
	}
}
