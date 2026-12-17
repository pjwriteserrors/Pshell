package dev.pshell.words.widget

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxHeight
import androidx.glance.unit.ColorProvider
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import dev.pshell.words.App
import dev.pshell.words.MainActivity
import dev.pshell.words.data.HistoryItem
import dev.pshell.words.data.Languages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The home screen widgets (docs/mockups/redesign/words-widgets.html): look
 * up and translate, one layout per size – a button, a pill, a search bar
 * with the microphone, and from 2×2 the last word or translation.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(DictionaryWidget(), TranslateWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, focus: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_FOCUS, focus).setIdentifier(focus)

	fun word(context: Context, item: HistoryItem): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_WORD, item.word).putExtra(MainActivity.EXTRA_LANG, item.lang.ifEmpty { "auto" }).setIdentifier("word:${item.word}")

	fun text(context: Context, item: HistoryItem): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TEXT, item.text).setIdentifier("text:${item.id}")
}

private val SIZES = arrayOf(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

/** the one-line sizes: the search pill (5×1), a shorter row (2×1, 3×1), the cookie (1×1) */
@Composable
private fun Line(context: Context, c: WColors, icon: String, label: String, prompt: String, focus: String, chip: String?) {
	val open = actionStartActivity(Widgets.open(context, focus))
	val voice = actionStartActivity(Widgets.open(context, "$focus-voice"))
	val palette = c.palette
	when (val size = WSize.current) {
		WSize.S11 -> Panel(c.accent, open, shape = WShape.Cookie, padding = 0.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(icon, 30.dp, c.onAccent) }
		}
		WSize.S21 -> ActionTile(icon, label, c.accent, c.onAccent, open)
		else -> Panel(palette.surface, shape = WShape.Pill, padding = 0.dp) {
			Row(GlanceModifier.fillMaxSize().padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
				Row(GlanceModifier.defaultWeight().fillMaxHeight().clickable(open), verticalAlignment = Alignment.CenterVertically) {
					WGlyph(icon, 24.dp, c.accent)
					Spacer(GlanceModifier.width(12.dp))
					WText(if (size == WSize.S41) prompt else label, c.fg, if (size == WSize.S41) 16f else 15f, modifier = GlanceModifier.defaultWeight())
					if (chip != null && size == WSize.S41) {
						Chip(chip, c.accent.copy(alpha = 0.16f), c.accent)
						Spacer(GlanceModifier.width(10.dp))
					}
				}
				RoundButton("microphone", c.accent, c.onAccent, if (size == WSize.S41) 48.dp else 42.dp, voice)
			}
		}
	}
}

/** the foot of a 2×2: search and voice as two round buttons (a search line would not fit) */
@Composable
private fun SearchButtons(context: Context, c: WColors, icon: String, focus: String) {
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		RoundButton(icon, c.palette.surface2, c.fg, 40.dp, actionStartActivity(Widgets.open(context, focus)))
		Spacer(GlanceModifier.defaultWeight())
		RoundButton("microphone", c.accent, c.onAccent, 40.dp, actionStartActivity(Widgets.open(context, "$focus-voice")))
	}
}

/** the search line at the foot of the larger sizes */
@Composable
private fun SearchLine(context: Context, c: WColors, icon: String, text: String, focus: String) {
	Row(
		GlanceModifier.fillMaxWidth().height(46.dp).background(ColorProvider(c.palette.surface2.copy(alpha = c.palette.widgetAlpha))).cornerRadius(23.dp).padding(start = 14.dp, end = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(GlanceModifier.defaultWeight().fillMaxHeight().clickable(actionStartActivity(Widgets.open(context, focus))), verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 18.dp, c.accent)
			Spacer(GlanceModifier.width(8.dp))
			WText(text, c.muted, 13.5f)
		}
		RoundButton("microphone", c.accent, c.onAccent, 38.dp, actionStartActivity(Widgets.open(context, "$focus-voice")))
	}
}

class DictionaryWidget : GlanceAppWidget() {
	override val sizeMode = responsive(*SIZES)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val c = WColors(app.palette.collectAsState().value, AppAccent.Words)
			val last = app.repo.words.collectAsState().value.firstOrNull()
			val size = WSize.current
			if (size.rows == 1 || size == WSize.S11) {
				Line(context, c, "book_open_variant", tr("Look up"), tr("Look up a word"), "dictionary", null)
				return@provideContent
			}
			Panel(c.palette.surface) {
				Head(if (size == WSize.S22) tr("Last word") else if (last != null) tr("Last looked up") else tr("Dictionary"), c.muted, "book_open_variant", c.accent)
				Fill()
				if (last != null) Column(GlanceModifier.fillMaxWidth().clickable(actionStartActivity(Widgets.word(context, last)))) {
					SerifWord(last.word, if (size.wide) 34f else 26f, c.fg, inner(14.dp))
					if (last.gloss.isNotEmpty()) {
						Spacer(GlanceModifier.height(2.dp))
						WText(last.gloss, c.muted, 12.5f, maxLines = if (size.tall) 4 else 2)
					}
				} else WText(tr("Look up a word"), c.fg, 16f, bold = true)
				Fill()
				if (size == WSize.S22) SearchButtons(context, c, "magnify", "dictionary") else SearchLine(context, c, "magnify", tr("Look up"), "dictionary")
			}
		}
	}
}

class TranslateWidget : GlanceAppWidget() {
	override val sizeMode = responsive(*SIZES)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val c = WColors(app.palette.collectAsState().value, AppAccent.Words)
			val direction = app.repo.lastDirection.collectAsState().value
			val last = app.repo.translations.collectAsState().value.firstOrNull()
			val size = WSize.current
			if (size.rows == 1 || size == WSize.S11) {
				Line(context, c, "translate", tr("Translate"), tr("Translate"), "translate", direction)
				return@provideContent
			}
			Panel(c.palette.surface) {
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					if (size == WSize.S22) WGlyph("translate", 18.dp, c.accent) else Head(tr("Translate"), c.muted, "translate", c.accent)
					Spacer(GlanceModifier.defaultWeight())
					Chip(direction, c.accentSoft.copy(alpha = 0.28f), c.accent, actionStartActivity(Widgets.open(context, "translate")))
				}
				Fill()
				if (last != null) Column(GlanceModifier.fillMaxWidth().clickable(actionStartActivity(Widgets.text(context, last)))) {
					if (size.wide) WText(last.text, c.muted, 12.5f, maxLines = 1)
					WText(last.result, c.fg, if (size.wide) 20f else 16f, bold = true, maxLines = if (size.tall) 4 else if (size.wide) 2 else 3)
				} else WText(tr("Type or speak"), c.fg, 16f, bold = true)
				Fill()
				if (size == WSize.S22) SearchButtons(context, c, "translate", "translate") else SearchLine(context, c, "translate", tr("Translate"), "translate")
			}
		}
	}
}

class DictionaryWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = DictionaryWidget()
}

class TranslateWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TranslateWidget()
}
