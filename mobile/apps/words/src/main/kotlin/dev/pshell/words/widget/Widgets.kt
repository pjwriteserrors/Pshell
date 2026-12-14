package dev.pshell.words.widget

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

private val SIZES = arrayOf(WSize.S11, WSize.S21, WSize.S41, WSize.S22, WSize.S42)

/** `.w` search bar: icon, words, an end chip, the microphone */
@Composable
private fun Bar(context: Context, colors: WColors, icon: String, text: String, focus: String, end: String?, look: WLook = WLook.Glass) {
	WSurface(colors, look, WShape.Pill, padding = 0.dp) {
		Row(GlanceModifier.fillMaxSize().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
			Row(GlanceModifier.defaultWeight().fillMaxSize().clickable(actionStartActivity(Widgets.open(context, focus))), verticalAlignment = Alignment.CenterVertically) {
				WGlyph(icon, 22.dp, colors.accent)
				Spacer(GlanceModifier.width(12.dp))
				WText(text, colors.muted, 15f, modifier = GlanceModifier.defaultWeight())
				if (end != null) WText(end, colors.fg, 12.5f, bold = true)
			}
			Spacer(GlanceModifier.width(8.dp))
			Box(GlanceModifier.size(40.dp).clickable(actionStartActivity(Widgets.open(context, "$focus-voice"))), contentAlignment = Alignment.Center) {
				WGlyph("microphone_outline", 22.dp, colors.fg)
			}
		}
	}
}

/** the search line at the foot of a larger widget */
@Composable
private fun InnerBar(context: Context, colors: WColors, icon: String, text: String, focus: String) {
	Row(
		GlanceModifier.fillMaxWidth().height(44.dp).background(colors.provider(colors.palette.surface2)).cornerRadius(22.dp).padding(start = 14.dp, end = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(GlanceModifier.defaultWeight().clickable(actionStartActivity(Widgets.open(context, focus))), verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 18.dp, colors.accent)
			Spacer(GlanceModifier.width(8.dp))
			WText(text, colors.muted, 13.5f)
		}
		Box(GlanceModifier.size(36.dp).clickable(actionStartActivity(Widgets.open(context, "$focus-voice"))), contentAlignment = Alignment.Center) {
			WGlyph("microphone_outline", 18.dp, colors.fg)
		}
	}
}

@Composable
private fun Small(context: Context, colors: WColors, icon: String, label: String, focus: String) {
	when (WSize.current) {
		WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = actionStartActivity(Widgets.open(context, focus)), padding = 0.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(icon, 30.dp, colors.onAccent) }
		}
		else -> WSurface(colors, WLook.Solid, WShape.Pill, onClick = actionStartActivity(Widgets.open(context, focus)), padding = 0.dp) {
			Row(GlanceModifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
				WGlyph(icon, 24.dp, colors.onAccent)
				Spacer(GlanceModifier.width(10.dp))
				WText(label, colors.onAccent, 16f, bold = true)
			}
		}
	}
}

class DictionaryWidget : GlanceAppWidget() {
	override val sizeMode = responsive(*SIZES)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Words)
			val last = app.repo.words.collectAsState().value.firstOrNull()
			val size = WSize.current
			when {
				size == WSize.S11 || size == WSize.S21 -> Small(context, colors, "book_open_variant", "Look up", "dictionary")
				size.rows == 1 || last == null -> Bar(context, colors, "book_open_variant", "Look up a word", "dictionary", null)
				else -> WSurface(colors, if (size.wide) WLook.Ink else WLook.Card) {
					Column(GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity(Widgets.word(context, last)))) {
						WLabel("Last looked up", colors.secondary(if (size.wide) WLook.Ink else WLook.Card), "book_open_variant")
						Spacer(GlanceModifier.height(6.dp))
						WText(last.word, colors.content(if (size.wide) WLook.Ink else WLook.Card), if (size.wide) 26f else 21f, bold = true)
						if (last.gloss.isNotEmpty()) WText(last.gloss, colors.secondary(if (size.wide) WLook.Ink else WLook.Card), 13f, maxLines = if (size.wide) 2 else 3)
					}
					InnerBar(context, colors, "magnify", "Look up", "dictionary")
				}
			}
		}
	}
}

class TranslateWidget : GlanceAppWidget() {
	override val sizeMode = responsive(*SIZES)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Words)
			val direction = app.repo.lastDirection.collectAsState().value
			val last = app.repo.translations.collectAsState().value.firstOrNull()
			val size = WSize.current
			when {
				size == WSize.S11 || size == WSize.S21 -> Small(context, colors, "translate", "Translate", "translate")
				size.rows == 1 || last == null -> Bar(context, colors, "translate", "Translate", "translate", direction)
				else -> {
					val look = if (size.wide) WLook.Tone else WLook.Card
					WSurface(colors, look) {
						Column(GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity(Widgets.text(context, last)))) {
							val way = if (last.source.isEmpty()) Languages.label(last.target) else "${Languages.label(last.source)} → ${Languages.label(last.target)}"
							WLabel(way, colors.secondary(look), "translate")
							Spacer(GlanceModifier.height(6.dp))
							WText(last.text, colors.secondary(look), 13f, maxLines = 1)
							WText(last.result, colors.content(look), if (size.wide) 20f else 17f, bold = true, maxLines = if (size.wide) 2 else 3)
						}
						InnerBar(context, colors, "translate", direction, "translate")
					}
				}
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
