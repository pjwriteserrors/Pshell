package dev.pshell.games.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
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
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.games.App
import dev.pshell.games.MainActivity
import dev.pshell.games.data.Format
import dev.pshell.games.data.Game
import dev.pshell.games.data.Stats
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.time.ZoneId

/** The home screen widgets (mockup screen 8): this week, continue playing, free now, on sale. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { prepareCover(app) }
			for (widget in listOf(WeekWidget(), ContinueWidget(), FreeWidget(), SaleWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, key: String, configure: Intent.() -> Unit = {}): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-games://$key"))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)

	fun coverFile(context: Context) = File(context.filesDir, "widget/continue.jpg")

	/** The cover of the game to go on with, kept small for the widget. */
	private fun prepareCover(app: App) {
		val game = Stats.continuing(app.repo.library.value.games) ?: return
		val prefs = app.repo.prefs
		val file = coverFile(app)
		if (prefs.getString("widget-cover", "") == game.key && file.exists()) return
		// the PC's own cover when it is here, else the first of the cover's ways that answers
		val own = app.repo.artFile(game, "cover").takeIf { it.exists() }
		val bytes = (listOfNotNull(own) + app.repo.covers(game)).firstNotNullOfOrNull { model ->
			when (model) {
				is File -> runCatching { model.readBytes() }.getOrNull()
				is ByteArray -> model
				is String -> runCatching { app.http.newCall(Request.Builder().url(model).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null } }.getOrNull()
				else -> null
			}
		}
		file.parentFile?.mkdirs()
		if (bytes == null) {
			file.delete()
		} else {
			val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = if (bytes.size > 60_000) 2 else 1 }) ?: return
			file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
		}
		prefs.edit().putString("widget-cover", game.key).apply()
	}
}

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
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

/** `.w` play: a white disc with the play glyph. */
private fun playDisc(context: Context, size: Dp): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	canvas.drawCircle(pixels / 2f, pixels / 2f, pixels / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(230, 255, 255, 255) })
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.56f
		color = android.graphics.Color.BLACK
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	canvas.drawText(Icons["play"], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

/** The week's bars as one picture (the widget's chart). */
private fun bars(context: Context, days: List<Long>, today: Int, width: Dp, height: Dp, color: Color, todayColor: Color): ImageProvider {
	val density = context.resources.displayMetrics.density
	val w = (width.value * density).toInt().coerceAtLeast(16)
	val h = (height.value * density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val gap = 4 * density
	val bar = (w - gap * (days.size - 1)) / days.size
	val top = days.maxOrNull()?.coerceAtLeast(1) ?: 1
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	days.forEachIndexed { index, seconds ->
		val fill = (seconds.toFloat() / top).coerceIn(0.02f, 1f)
		paint.color = (if (index == today) todayColor else color).toArgb()
		val left = index * (bar + gap)
		canvas.drawRoundRect(RectF(left, h * (1 - fill), left + bar, h.toFloat()), 3 * density, 3 * density, paint)
	}
	return ImageProvider(bitmap)
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

@Composable
private fun Surface(palette: Palette, modifier: GlanceModifier = GlanceModifier, padding: Dp = 14.dp, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(padding)) { content() }
}

@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

// ── this week, 2×2 ─────────────────────────────────────────────────────────
class WeekWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val library = app.repo.library.collectAsState().value
			val week = Stats.week(library.games, System.currentTimeMillis() / 1000, ZoneId.systemDefault())
			val open = actionStartActivity(Widgets.open(context, "stats") { putExtra(MainActivity.EXTRA_TAB, "stats") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "chart_bar", "This week")
					Text(Format.duration(week.total), style = style(palette.fg, 26f, bold = true), maxLines = 1)
					Spacer(GlanceModifier.defaultWeight())
					Image(bars(context, week.days, week.today, 130.dp, 44.dp, palette.primary, palette.amber), null, GlanceModifier.fillMaxWidth().height(44.dp), contentScale = ContentScale.FillBounds)
				}
			}
		}
	}
}

// ── continue playing, 2×2 ──────────────────────────────────────────────────
class ContinueWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val library = app.repo.library.collectAsState().value
			val game: Game? = Stats.continuing(library.games)
			val open = actionStartActivity(Widgets.open(context, "play/${game?.key}") {
				putExtra(MainActivity.EXTRA_GAME, game?.key ?: "")
				putExtra(MainActivity.EXTRA_PLAY, true)
			})
			val file = Widgets.coverFile(context)
			val cover = if (game != null && app.repo.prefs.getString("widget-cover", "") == game.key && file.exists())
				runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null
			Surface(palette, GlanceModifier.clickable(open), padding = 0.dp) {
				Box(GlanceModifier.fillMaxSize()) {
					if (cover != null) Image(ImageProvider(cover), game?.name, GlanceModifier.fillMaxSize().cornerRadius(26.dp), contentScale = ContentScale.Crop)
					Box(GlanceModifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.TopEnd) {
						Image(playDisc(context, 36.dp), "Play", GlanceModifier.size(36.dp))
					}
					Box(GlanceModifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), contentAlignment = Alignment.BottomStart) {
						Column {
							Text("Continue", style = style(if (cover != null) Color.White else palette.muted, 11.5f), maxLines = 1)
							Text(game?.name ?: "–", style = style(if (cover != null) Color.White else palette.fg, 15f, bold = true), maxLines = 2)
						}
					}
				}
			}
		}
	}
}

// ── free now, 2×1 ──────────────────────────────────────────────────────────
class FreeWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val free = app.repo.free.collectAsState().value
			val open = actionStartActivity(Widgets.open(context, "free") { putExtra(MainActivity.EXTRA_TAB, "free") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "gift_outline", "Free now")
					Spacer(GlanceModifier.height(6.dp))
					Text(free.joinToString(" · ") { it.title }.ifEmpty { "–" }, style = style(palette.fg, 13.5f, bold = true), maxLines = 2)
				}
			}
		}
	}
}

// ── on sale, 2×1 ───────────────────────────────────────────────────────────
class SaleWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val wishes = app.repo.wishes.collectAsState().value
			val best = wishes.filter { it.onSale }.sortedByDescending { it.discount }
			val open = actionStartActivity(Widgets.open(context, "wishlist") { putExtra(MainActivity.EXTRA_TAB, "wishlist") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "heart_outline", "On sale")
					Spacer(GlanceModifier.height(6.dp))
					val first = best.firstOrNull()
					if (first == null) Text("–", style = style(palette.fg, 13.5f, bold = true), maxLines = 1)
					else Row(verticalAlignment = Alignment.CenterVertically) {
						Text(first.title, style = style(palette.fg, 13.5f, bold = true), maxLines = 1)
						Spacer(GlanceModifier.width(6.dp))
						Text("−${first.discount} %", style = style(palette.green, 13.5f, bold = true), maxLines = 1)
					}
					if (best.size > 1) Text("${best.size - 1} more", style = style(palette.muted, 11.5f), maxLines = 1)
				}
			}
		}
	}
}

class WeekWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WeekWidget()
}

class ContinueWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ContinueWidget()
}

class FreeWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = FreeWidget()
}

class SaleWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = SaleWidget()
}
