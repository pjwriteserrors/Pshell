package dev.pshell.mind.widget

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import dev.pshell.mind.App
import dev.pshell.mind.MainActivity
import java.time.LocalTime

/**
 * The check-in widget (docs/mockups/redesign/mind-widgets.html): only ways
 * in, never a mood, an entry or a streak; everything opens behind the lock.
 */
class CheckInGlance : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Mind)
			val checkIn = actionStartActivity(open(context, null))
			val hour = LocalTime.now().hour
			val greeting = when (hour) {
				in 5..11 -> tr("Good morning")
				in 12..17 -> tr("Good afternoon")
				else -> tr("Good evening")
			}
			val palette = colors.palette
			val day = when (hour) { in 5..11 -> tr("Morning"); in 12..17 -> tr("Afternoon"); else -> tr("Evening") }
			val pill = @Composable { modifier: GlanceModifier -> Pill(colors, checkIn, modifier) }
			when (val size = WSize.current) {
				WSize.S11 -> Panel(colors.accent, checkIn, shape = WShape.Cookie, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("emoticon_outline", 30.dp, colors.onAccent) }
				}
				WSize.S21 -> ActionTile("emoticon_outline", tr("Check in"), colors.accent, colors.onAccent, checkIn)
				WSize.S31 -> Panel(palette.surface, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Row(GlanceModifier.defaultWeight().fillMaxHeight().clickable(checkIn), verticalAlignment = Alignment.CenterVertically) {
							CookieButton("emoticon_outline", colors.accent, colors.onAccent, 46.dp)
							Spacer(GlanceModifier.width(10.dp))
							Column {
								WText(tr("Check in"), colors.fg, 15f, bold = true)
								WText(day, colors.muted, 12f)
							}
						}
						if (size == WSize.S31) RoundButton(WRITES[0].first, palette.surface2, colors.fg, 40.dp, actionStartActivity(open(context, WRITES[0].second)))
					}
				}
				WSize.S41 -> Panel(palette.surface, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(6.dp))
						WText(greeting, colors.fg, 15f, bold = true, modifier = GlanceModifier.defaultWeight())
						RoundButton(WRITES[0].first, palette.surface2, colors.fg, 42.dp, actionStartActivity(open(context, WRITES[0].second)))
						Spacer(GlanceModifier.width(8.dp))
						pill(GlanceModifier)
					}
				}
				else -> {
					val ink = size != WSize.S22
					val fill = if (ink) colors.fill(WLook.Ink) else palette.surface
					val fg = if (ink) colors.content(WLook.Ink) else colors.fg
					val ways = when (size) { WSize.S22 -> 2; WSize.S32 -> 3; else -> 4 }
					Panel(fill) {
						if (size == WSize.S22) WText(greeting, fg, 13f, bold = true)
						else Head(greeting, fg, "weather_night".takeIf { LocalTime.now().hour !in 6..18 } ?: "white_balance_sunny", colors.accent)
						Fill()
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							for ((icon, write) in WRITES.take(ways)) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
								RoundButton(icon, fg.copy(alpha = 0.12f), fg, if (size.wide) 50.dp else 44.dp, actionStartActivity(open(context, write)))
							}
						}
						Fill()
						Pill(colors, checkIn, GlanceModifier.fillMaxWidth(), icon = size != WSize.S22)
					}
				}
			}
		}
	}

	@Composable
	private fun Pill(colors: WColors, action: Action, modifier: GlanceModifier = GlanceModifier, icon: Boolean = true) {
		Row(
			modifier.height(46.dp).background(colors.provider(colors.accent)).cornerRadius(23.dp).padding(horizontal = if (icon) 16.dp else 10.dp).clickable(action),
			verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally,
		) {
			if (icon) {
				WGlyph("emoticon_outline", 20.dp, colors.onAccent)
				Spacer(GlanceModifier.width(8.dp))
			}
			WText(tr("Check in"), colors.onAccent, 14.5f, bold = true)
		}
	}

	companion object {
		/** the kinds of writing the wide sizes offer (each opens behind the lock) */
		private val WRITES = listOf("pencil_outline" to "journal", "microphone_outline" to "voice", "flower_outline" to "gratitude", "brain" to "thought")

		fun open(context: Context, write: String?): Intent =
			Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply {
				if (write == null) putExtra(MainActivity.EXTRA_CHECKIN, true) else putExtra(MainActivity.EXTRA_WRITE, write)
				setIdentifier(write ?: "checkin")
			}
	}
}
