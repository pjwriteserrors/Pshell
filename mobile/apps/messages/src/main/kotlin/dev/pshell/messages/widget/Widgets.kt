package dev.pshell.messages.widget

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

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
private fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.92f
		this.color = color.toArgb()
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	Canvas(bitmap).drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

/** `.wt`: the widget's small title with its icon */
@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

class UnreadWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val by = Threads.unreadBy(snapshot.chats, emptyMap(), 0L)
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context))),
			) {
				Title(context, palette, "email_outline", "Unread")
				Spacer(GlanceModifier.height(4.dp))
				Text("${by.values.sum()}", style = style(palette.fg, 26f, true), maxLines = 1)
				Text(snapshot.accounts.mapNotNull { account -> by[account.id]?.let { "$it ${account.title}" } }.joinToString(" · "), style = style(palette.muted, 12f), maxLines = 2)
			}
		}
	}
}

class RecentWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val customers = app.repo.customers.collectAsState().value
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(14.dp)
					.clickable(actionStartActivity(Widgets.open(context))),
			) {
				Title(context, palette, "email_open_outline", "Recent")
				Spacer(GlanceModifier.height(6.dp))
				for (chat in snapshot.chats.take(3)) {
					val customer = dev.pshell.messages.ui.customerOf(chat, customers)
					Column(GlanceModifier.clickable(actionStartActivity(Widgets.open(context, chat.id)))) {
						Text(customer?.name ?: chat.title, style = style(palette.fg, 13f, true), maxLines = 1)
						Text(chat.preview.ifEmpty { chat.subject }, style = style(palette.muted, 13f), maxLines = 1)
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
