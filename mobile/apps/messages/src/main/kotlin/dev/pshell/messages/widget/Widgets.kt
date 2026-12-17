package dev.pshell.messages.widget

import androidx.glance.LocalContext
import androidx.glance.layout.Box
import androidx.glance.layout.fillMaxHeight
import androidx.glance.LocalSize
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.tr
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

@Composable
private fun androidx.glance.layout.ColumnScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
private fun androidx.glance.layout.RowScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
private fun Gap(size: Dp) = Spacer(GlanceModifier.size(size))

/** a round button */
@Composable
private fun Btn(icon: String, size: Dp, fill: Color, ink: Color, action: androidx.glance.action.Action) {
	Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, ink)
	}
}

/** the identities' colours, in the order the app shows them */
private fun idColors(c: WColors) = listOf(c.accent, c.amber, c.green, c.pink, c.cyan, c.blue)

/** `.stack`: unread split by identity as one bar */
private fun stack(context: Context, parts: List<Int>, colors: List<Color>, width: Dp, height: Dp, track: Color): Bitmap {
	val density = context.resources.displayMetrics.density
	val w = (width.value * density).toInt().coerceAtLeast(4)
	val h = (height.value * density).toInt().coerceAtLeast(2)
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	val total = parts.sum()
	if (total <= 0) {
		paint.color = track.toArgb()
		canvas.drawRoundRect(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, paint)
		return bitmap
	}
	val gap = 2 * density
	var x = 0f
	val usable = w - gap * (parts.size - 1)
	parts.forEachIndexed { index, count ->
		val part = usable * count / total
		paint.color = colors[index % colors.size].toArgb()
		canvas.drawRoundRect(android.graphics.RectF(x, 0f, x + part, h.toFloat()), h / 2f, h / 2f, paint)
		x += part + gap
	}
	return bitmap
}

/** "10:42" today, else the weekday */
private fun stamp(seconds: Long) = dev.pshell.messages.data.Threads.short(seconds, java.time.ZoneId.systemDefault(), java.time.Instant.now())

/** Unread: the count leads; bigger sizes split it by identity (docs/mockups/redesign/messages-widgets.html) */
class UnreadWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Messages)
			val snapshot = app.repo.snapshot.collectAsState().value
			val by = Threads.unreadBy(snapshot.chats, emptyMap(), 0L)
			val total = by.values.sum()
			val open = actionStartActivity(Widgets.open(context))
			val compose = actionStartActivity(Widgets.open(context, "compose"))
			val accounts = snapshot.accounts.mapNotNull { account -> by[account.id]?.takeIf { it > 0 }?.let { account.title to it } }
			val colors = idColors(c)
			val size = LocalSize.current
			@Composable
			fun Stack(width: Dp) = Image(ImageProvider(stack(context, accounts.map { it.second }, colors, width, 8.dp, c.track)), null, GlanceModifier.fillMaxWidth().height(8.dp))
			@Composable
			fun Rows(ink: Color, sub: Color, count: Int) {
				for ((index, account) in accounts.take(count).withIndex()) Row(GlanceModifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
					Image(ImageProvider(Pics.shape(context, WShape.Round, 8.dp, colors[index % colors.size])), null, GlanceModifier.size(8.dp))
					Gap(8.dp)
					WText(account.first, sub, 12f, modifier = GlanceModifier.defaultWeight())
					WText("${account.second}", ink, 12f, bold = true)
				}
			}
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(c, if (total > 0) WLook.Solid else WLook.Card, onClick = open, padding = 4.dp) {
					val look = if (total > 0) WLook.Solid else WLook.Card
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph("email_outline", 20.dp, if (total > 0) c.onAccent else c.accent)
						Gap(3.dp)
						WNumber("$total", 20f, c.content(look))
					}
				}
				WSize.S21 -> WSurface(c, WLook.Tone, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber("$total", 28f, c.fg)
						Gap(10.dp)
						WText(tr("unread"), c.fg, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
						WGlyph("email_outline", 22.dp, c.accent)
					}
				}
				WSize.S31 -> WSurface(c, WLook.Tone, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber("$total", 28f, c.fg)
						Gap(12.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("unread"), c.fg, 14f, bold = true)
							Gap(4.dp)
							Stack(size.width - 100.dp)
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
						WNumber("$total", 28f, c.accent)
						Gap(12.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Unread"), c.fg, 14f, bold = true)
							WText(accounts.joinToString(" · ") { "${it.second} ${it.first}" }.ifEmpty { tr("All read") }, c.muted, 11.5f)
						}
						Btn("pencil_outline", 34.dp, c.accent, c.onAccent, compose)
					}
				}
				WSize.S22 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					WLabel(tr("Unread"), c.secondary(WLook.Ink), "email_outline")
					Fill()
					WNumber("$total", 54f, c.content(WLook.Ink))
					Gap(8.dp)
					Stack(size.width - 28.dp)
				}
				WSize.S32 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(tr("Unread"), c.secondary(WLook.Ink), "email_outline")
						Fill()
						WNumber("$total", 28f, c.content(WLook.Ink))
					}
					Fill()
					Stack(size.width - 28.dp)
					Rows(c.content(WLook.Ink), c.secondary(WLook.Ink), 3)
				}
				else -> WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
					Row(GlanceModifier.fillMaxSize()) {
						Column(GlanceModifier.width(96.dp).fillMaxHeight()) {
							WLabel(tr("Unread"), c.secondary(WLook.Ink), "email_outline")
							Fill()
							WNumber("$total", 54f, c.content(WLook.Ink))
						}
						Gap(16.dp)
						Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
							Fill()
							Stack(size.width - 144.dp)
							Rows(c.content(WLook.Ink), c.secondary(WLook.Ink), if (WSize.current == WSize.S42) 3 else 6)
						}
					}
				}
			}
		}
	}
}

/** Recent: the latest chats; tap opens one, the pencil writes a new one */
class RecentWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Messages)
			val snapshot = app.repo.snapshot.collectAsState().value
			val customers = app.repo.customers.collectAsState().value
			val chats = snapshot.chats
			val unread = chats.count { it.unread > 0 }
			val open = actionStartActivity(Widgets.open(context))
			val compose = actionStartActivity(Widgets.open(context, "compose"))
			fun nameOf(chat: dev.pshell.messages.data.Chat) = dev.pshell.messages.ui.customerOf(chat, customers)?.name ?: chat.title
			@Composable
			fun ChatRow(chat: dev.pshell.messages.data.Chat, avatar: Dp?, time: Boolean) {
				Row(
					GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(actionStartActivity(Widgets.open(context, chat.id))),
					verticalAlignment = Alignment.CenterVertically,
				) {
					if (avatar != null) {
						Avatar(c, nameOf(chat), avatar)
						Gap(10.dp)
					}
					Column(GlanceModifier.defaultWeight()) {
						WText(nameOf(chat), c.fg, 13f, bold = chat.unread > 0)
						WText(chat.preview.ifEmpty { chat.subject }, c.muted, 11.5f)
					}
					if (time) {
						Gap(6.dp)
						WText(stamp(chat.date), c.muted, 11f)
					}
					if (chat.unread > 0) {
						Gap(6.dp)
						Image(ImageProvider(Pics.shape(context, WShape.Round, 8.dp, c.accent)), null, GlanceModifier.size(8.dp))
					}
				}
			}
			val first = chats.firstOrNull()
			when (val size = WSize.current) {
				WSize.S11, WSize.S12, WSize.S21 -> WSurface(c, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
						for (chat in chats.take(if (size == WSize.S21) 2 else 1)) {
							Box(GlanceModifier.clickable(actionStartActivity(Widgets.open(context, chat.id)))) { Avatar(c, nameOf(chat), 34.dp) }
							Gap(4.dp)
						}
						Fill()
						if (unread > 0 && size == WSize.S21) Box(GlanceModifier.background(ColorProvider(c.accentSoft)).cornerRadius(10.dp).padding(horizontal = 8.dp, vertical = 2.dp)) {
							WText("$unread", c.accent, 12f, bold = true)
						}
					}
				}
				WSize.S31 -> WSurface(c, WLook.Card, onClick = first?.let { actionStartActivity(Widgets.open(context, it.id)) } ?: open, padding = 10.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (first == null) WText(tr("No mail"), c.muted, 13f) else ChatRow(first, 34.dp, false)
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) { if (first == null) WText(tr("No mail"), c.muted, 13f) else ChatRow(first, 34.dp, true) }
						Gap(8.dp)
						Btn("pencil_outline", 34.dp, c.accent, c.onAccent, compose)
					}
				}
				else -> {
					val count = when (size) { WSize.S22, WSize.S32 -> 2; WSize.S42 -> 3; else -> 6 }
					val avatar = when (size) { WSize.S22 -> null; WSize.S32, WSize.S42 -> 28.dp; else -> 34.dp }
					WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							if (size == WSize.S43 || size == WSize.S44) WText(tr("Recent"), c.fg, 17f, bold = true, modifier = GlanceModifier.defaultWeight())
							else WLabel(if (size == WSize.S42 && unread > 0) tr("Recent · %d unread", unread) else tr("Recent"), c.muted, "email_outline")
							if (size != WSize.S43 && size != WSize.S44) Fill()
							when (size) {
								WSize.S22 -> if (unread > 0) WText("$unread", c.accent, 12f, bold = true)
								WSize.S32 -> WGlyph("pencil_outline", 18.dp, c.accent, GlanceModifier.clickable(compose))
								else -> Btn("pencil_outline", 34.dp, c.accent, c.onAccent, compose)
							}
						}
						Fill()
						if (chats.isEmpty()) WText(tr("No mail"), c.muted, 13f)
						for (chat in chats.take(count)) ChatRow(chat, avatar, size == WSize.S42 || size == WSize.S43 || size == WSize.S44)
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
