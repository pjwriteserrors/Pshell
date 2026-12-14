package dev.pshell.messages.widget

import androidx.glance.LocalContext
import androidx.glance.layout.Box
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WNumber
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import androidx.glance.layout.fillMaxWidth
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.messages.App
import dev.pshell.messages.MainActivity
import dev.pshell.messages.data.Threads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen widgets (mockup screen 9): Unread, Recent. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { UnreadWidget().updateAll(app) }
			runCatching { RecentWidget().updateAll(app) }
		}
	}

	fun open(context: Context, chat: String? = null): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.also { if (chat != null) it.putExtra(MainActivity.EXTRA_CHAT, chat) }
}

private fun initials(name: String) = name.split(' ', '.', '@').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/** a round avatar with initials in a colour picked from the name */
@Composable
private fun Avatar(c: WColors, name: String, size: Dp) {
	val context = LocalContext.current
	val colors = listOf(c.accent, c.blue, c.pink, c.amber, c.cyan, c.green)
	val color = colors[Math.floorMod(name.hashCode(), colors.size)]
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, color.copy(alpha = 0.28f))), null, GlanceModifier.size(size))
		WText(initials(name), color, size.value * 0.36f, bold = true)
	}
}

/** Unread: 1×1 · 2×1 · 2×2 · 4×1 (the count split by identity) */
class UnreadWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Messages)
			val snapshot = app.repo.snapshot.collectAsState().value
			val by = Threads.unreadBy(snapshot.chats, emptyMap(), 0L)
			val total = by.values.sum()
			val open = actionStartActivity(Widgets.open(context))
			val accounts = snapshot.accounts.mapNotNull { account -> by[account.id]?.takeIf { it > 0 }?.let { account.title to it } }
			when (WSize.current) {
				WSize.S11 -> WSurface(c, if (total > 0) WLook.Solid else WLook.Card, WShape.Round, onClick = open, padding = 2.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						val look = if (total > 0) WLook.Solid else WLook.Card
						WGlyph("email_outline", 18.dp, c.content(look))
						WNumber("$total", 24f, c.content(look))
					}
				}
				WSize.S21 -> WSurface(c, WLook.Tone, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
						WNumber("$total", 30f, c.fg)
						Spacer(GlanceModifier.width(8.dp))
						WText("unread", c.muted, 13f, modifier = GlanceModifier.defaultWeight())
						WGlyph("email_outline", 24.dp, c.accent)
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
						WNumber("$total", 32f, c.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText("Unread", c.fg, 14f, bold = true)
							WText(accounts.joinToString(" · ") { "${it.second} ${it.first}" }.ifEmpty { "All read" }, c.muted, 12f)
						}
					}
				}
				else -> WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
					val ink = c.content(WLook.Ink)
					WLabel("Unread", c.secondary(WLook.Ink), "email_outline")
					Spacer(GlanceModifier.defaultWeight())
					WNumber("$total", 48f, ink)
					val top = accounts.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
					for ((name, count) in accounts.take(3)) Row(GlanceModifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
						WText(name, c.secondary(WLook.Ink), 11.5f, modifier = GlanceModifier.defaultWeight())
						Image(ImageProvider(Pics.bar(context, count / top.toFloat(), 50.dp, 5.dp, c.accent, c.track)), null, GlanceModifier.size(50.dp, 5.dp))
						WText(" $count", ink, 11.5f, bold = true)
					}
				}
			}
		}
	}
}

/** Recent: 2×1 (avatars) · 2×2 · 4×2 · 4×4 (a small inbox) */
class RecentWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Messages)
			val snapshot = app.repo.snapshot.collectAsState().value
			val customers = app.repo.customers.collectAsState().value
			val chats = snapshot.chats
			val open = actionStartActivity(Widgets.open(context))
			fun nameOf(chat: dev.pshell.messages.data.Chat) = dev.pshell.messages.ui.customerOf(chat, customers)?.name ?: chat.title
			val size = WSize.current
			if (size == WSize.S21) {
				WSurface(c, WLook.Card, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						for (chat in chats.take(3)) {
							Box(GlanceModifier.clickable(actionStartActivity(Widgets.open(context, chat.id)))) { Avatar(c, nameOf(chat), 44.dp) }
							Spacer(GlanceModifier.width(4.dp))
						}
					}
				}
				return@provideContent
			}
			val count = when (size) { WSize.S22 -> 2; WSize.S42 -> 3; else -> 6 }
			WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					WLabel("Recent", c.muted, "email_open_outline")
					Spacer(GlanceModifier.defaultWeight())
					if (size != WSize.S22) WGlyph("pencil_outline", 18.dp, c.accent, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "compose"))))
				}
				Spacer(GlanceModifier.height(6.dp))
				if (chats.isEmpty()) WText("No mail", c.muted, 13f)
				for (chat in chats.take(count)) Row(
					GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(actionStartActivity(Widgets.open(context, chat.id))),
					verticalAlignment = Alignment.CenterVertically,
				) {
					if (size != WSize.S22) {
						Avatar(c, nameOf(chat), 34.dp)
						Spacer(GlanceModifier.width(10.dp))
					}
					Column(GlanceModifier.defaultWeight()) {
						WText(nameOf(chat), c.fg, 13f, bold = chat.unread > 0)
						WText(chat.preview.ifEmpty { chat.subject }, c.muted, 12.5f)
					}
					if (chat.unread > 0) {
						Spacer(GlanceModifier.width(6.dp))
						Image(ImageProvider(Pics.shape(context, WShape.Round, 8.dp, c.accent)), null, GlanceModifier.size(8.dp))
					}
				}
			}
		}
	}
}

class UnreadWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = UnreadWidget()
}

class RecentWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = RecentWidget()
}
