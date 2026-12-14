package dev.pshell.mind.widget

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
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Mind)
			val checkIn = actionStartActivity(open(context, null))
			val hour = LocalTime.now().hour
			val greeting = when (hour) {
				in 5..11 -> "Good morning"
				in 12..17 -> "Good afternoon"
				else -> "Good evening"
			}
			when (val size = WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = checkIn, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("emoticon_outline", 30.dp, colors.onAccent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Solid, WShape.Pill, onClick = checkIn, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("emoticon_outline", 24.dp, colors.onAccent)
						Spacer(GlanceModifier.width(10.dp))
						WText("Check in", colors.onAccent, 16f, bold = true)
					}
				}
				WSize.S41 -> WSurface(colors, WLook.Ink, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(8.dp))
						WText(greeting, colors.content(WLook.Ink), 15f, bold = true, modifier = GlanceModifier.defaultWeight())
						for ((icon, write) in WRITES.take(2)) {
							Round(colors, icon, actionStartActivity(open(context, write)), WLook.Ink)
							Spacer(GlanceModifier.width(8.dp))
						}
						Pill(colors, checkIn)
					}
				}
				else -> {
					val look = if (size == WSize.S22) WLook.Tone else WLook.Ink
					WSurface(colors, look) {
						WText(greeting, colors.content(look), if (size.wide) 22f else 18f, bold = true)
						Spacer(GlanceModifier.defaultWeight())
						if (size.wide) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							for ((icon, write) in WRITES) {
								Round(colors, icon, actionStartActivity(open(context, write)), look)
								Spacer(GlanceModifier.width(8.dp))
							}
							Spacer(GlanceModifier.defaultWeight())
						}
						Spacer(GlanceModifier.height(10.dp))
						Pill(colors, checkIn, GlanceModifier.fillMaxWidth())
					}
				}
			}
		}
	}

	@Composable
	private fun Round(colors: WColors, icon: String, action: Action, look: WLook) {
		Box(
			GlanceModifier.size(44.dp).background(colors.provider(colors.content(look).copy(alpha = 0.12f))).cornerRadius(22.dp).clickable(action),
			contentAlignment = Alignment.Center,
		) { WGlyph(icon, 20.dp, colors.content(look)) }
	}

	@Composable
	private fun Pill(colors: WColors, action: Action, modifier: GlanceModifier = GlanceModifier) {
		Row(
			modifier.height(44.dp).background(colors.provider(colors.accent)).cornerRadius(22.dp).padding(horizontal = 16.dp).clickable(action),
			verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally,
		) {
			WGlyph("emoticon_outline", 20.dp, colors.onAccent)
			Spacer(GlanceModifier.width(8.dp))
			WText("Check in", colors.onAccent, 14.5f, bold = true)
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
