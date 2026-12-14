package dev.pshell.games.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import dev.pshell.games.App
import dev.pshell.games.MainActivity
import dev.pshell.games.data.Format
import dev.pshell.games.data.FreeGame
import dev.pshell.games.data.Game
import dev.pshell.games.data.Stats
import dev.pshell.games.data.Wish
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


private fun app(context: Context) = context.applicationContext as App

/** a round button (play, monitor) drawn as a picture */
@Composable
private fun Round(context: Context, icon: String, background: Color, color: Color, size: androidx.compose.ui.unit.Dp, action: Action? = null) {
	Box(GlanceModifier.size(size).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, background)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, color)
	}
}

// ── continue: the last game in its cover, play starts the stream ──────────────────
class ContinueWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S12, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val library = app.repo.library.collectAsState().value
			val c = WColors(palette, AppAccent.Games)
			val game: Game? = Stats.continuing(library.games)
			val play = actionStartActivity(Widgets.open(context, "play/${game?.key}") {
				putExtra(MainActivity.EXTRA_GAME, game?.key ?: "")
				putExtra(MainActivity.EXTRA_PLAY, true)
			})
			val onPc = actionStartActivity(Widgets.open(context, "pc/${game?.key}") {
				putExtra(MainActivity.EXTRA_GAME, game?.key ?: "")
				putExtra(MainActivity.EXTRA_ON_PC, true)
			})
			val file = Widgets.coverFile(context)
			val cover: Bitmap? = if (game != null && app.repo.prefs.getString("widget-cover", "") == game.key && file.exists())
				runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null
			val look = if (cover != null) WLook.Art else WLook.Ink
			val fg = c.content(look)
			val now = System.currentTimeMillis() / 1000
			val name = game?.name ?: "Nothing played yet"
			val line = game?.let { "${Format.ago(it.last, now)} · ${Format.playtime(it.playtime)}" }.orEmpty()
			when (WSize.current) {
				WSize.S11 -> WSurface(c, look, WShape.Round, art = cover, onClick = play, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Round(context, "play", Color.White.copy(alpha = 0.92f), Color.Black, 36.dp) }
				}
				WSize.S12, WSize.S22 -> WSurface(c, look, art = cover, onClick = play) {
					Row(GlanceModifier.fillMaxWidth()) {
						Spacer(GlanceModifier.defaultWeight())
						Round(context, "play", Color.White.copy(alpha = 0.92f), Color.Black, 38.dp)
					}
					Spacer(GlanceModifier.defaultWeight())
					WText("Continue", fg.copy(alpha = 0.75f), 11.5f)
					WText(name, fg, 15f, bold = true, maxLines = 2)
				}
				WSize.S41, WSize.S31 -> WSurface(c, WLook.Card, onClick = play, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Cover(context, cover, 60.dp, 60.dp)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(name, c.fg, 14.5f, bold = true)
							WText(line, c.muted, 12f)
						}
						Round(context, "monitor", c.accentSoft, c.accent, 40.dp, onPc)
						Spacer(GlanceModifier.width(8.dp))
						Round(context, "play", c.accent, c.onAccent, 44.dp, play)
					}
				}
				else -> WSurface(c, look, art = cover, padding = 16.dp) {
					WLabel("Continue · ${game?.pc.orEmpty()}", fg.copy(alpha = 0.8f), "history")
					Spacer(GlanceModifier.defaultWeight())
					WText(name, fg, 19f, bold = true, maxLines = 2)
					WText(line, fg.copy(alpha = 0.75f), 12.5f)
					Spacer(GlanceModifier.height(10.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Pill(context, "Play here", "cast_connected", c.accent, c.onAccent, play)
						Spacer(GlanceModifier.width(8.dp))
						Pill(context, "On PC", "monitor", Color.White.copy(alpha = 0.18f), fg, onPc)
					}
				}
			}
		}
	}
}

@Composable
private fun Cover(context: Context, cover: Bitmap?, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
	if (cover != null) Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(width, height), Color.Black, WShape.Rounded, cover, false, Color.Black)), null, GlanceModifier.size(width, height), contentScale = ContentScale.FillBounds)
	else Box(GlanceModifier.size(width, height)) {}
}

@Composable
private fun Pill(context: Context, text: String, icon: String, background: Color, color: Color, action: Action) {
	Box(GlanceModifier.height(38.dp).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(124.dp, 38.dp), background, WShape.Pill, null, false, background)), null, GlanceModifier.size(124.dp, 38.dp), contentScale = ContentScale.FillBounds)
		Row(GlanceModifier.size(124.dp, 38.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
			WGlyph(icon, 17.dp, color)
			Spacer(GlanceModifier.width(6.dp))
			WText(text, color, 13f, bold = true)
		}
	}
}

// ── this week: play time per day, today lit ──────────────────────────────
class WeekWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val library = app.repo.library.collectAsState().value
			val c = WColors(palette, AppAccent.Games)
			val now = System.currentTimeMillis() / 1000
			val zone = ZoneId.systemDefault()
			val week = Stats.week(library.games, now, zone)
			val before = Stats.week(library.games, now, zone, 1)
			val open = actionStartActivity(Widgets.open(context, "stats") { putExtra(MainActivity.EXTRA_TAB, "stats") })
			val values = week.days.map { it.toFloat() }
			val total = Format.duration(week.total)
			when (WSize.current) {
				WSize.S11 -> WSurface(c, WLook.Solid, WShape.Round, onClick = open, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WNumber(total, 17f, c.onAccent) }
				}
				WSize.S21, WSize.S31, WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WLabel("This week", c.muted)
							WNumber(total, 24f, c.fg)
						}
						Image(ImageProvider(Pics.bars(context, values, 64.dp, 38.dp, c.accent, week.today)), null, GlanceModifier.size(64.dp, 38.dp))
					}
				}
				WSize.S22, WSize.S32, WSize.S12 -> WSurface(c, WLook.Card, onClick = open) {
					WLabel("This week", c.muted, "chart_bar")
					WNumber(total, 30f, c.fg)
					Spacer(GlanceModifier.defaultWeight())
					Image(ImageProvider(Pics.bars(context, values, 140.dp, 52.dp, c.accent, week.today)), null, GlanceModifier.fillMaxWidth().height(52.dp), contentScale = ContentScale.FillBounds)
				}
				else -> WSurface(c, WLook.Card, onClick = open, padding = 16.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
						Column(GlanceModifier.defaultWeight()) {
							WLabel("This week", c.muted, "chart_bar")
							WNumber(total, 34f, c.fg)
							val change = week.total - before.total
							if (before.total > 0) WText((if (change >= 0) "+" else "−") + Format.duration(kotlin.math.abs(change)) + " vs last week", if (change >= 0) c.muted else c.green, 12f)
						}
						week.most.firstOrNull()?.let { top ->
							Column(horizontalAlignment = Alignment.End) {
								WText("Most played", c.muted, 11.5f)
								WText(top.game.name, c.fg, 13.5f, bold = true)
								WText(Format.duration(top.seconds), c.accent, 12f, bold = true)
							}
						}
					}
					Spacer(GlanceModifier.defaultWeight())
					Image(ImageProvider(Pics.bars(context, values, 300.dp, 60.dp, c.accent, week.today)), null, GlanceModifier.fillMaxWidth().height(60.dp), contentScale = ContentScale.FillBounds)
				}
			}
		}
	}
}

// ── free now: what is free to keep, and how long ─────────────────────────────
class FreeWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val free = app.repo.free.collectAsState().value
			val c = WColors(palette, AppAccent.Games)
			val now = System.currentTimeMillis() / 1000
			val open = actionStartActivity(Widgets.open(context, "free") { putExtra(MainActivity.EXTRA_TAB, "free") })
			val first: FreeGame? = free.firstOrNull()
			fun left(game: FreeGame) = Format.left(game.until, now).let { if (it.isEmpty()) game.store else "$it left" }
			when (WSize.current) {
				WSize.S21, WSize.S31, WSize.S41 -> WSurface(c, WLook.Ink, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("gift_outline", 26.dp, c.accent)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.title ?: "Nothing free", c.content(WLook.Ink), 14f, bold = true)
							WText(first?.let(::left) ?: "", c.secondary(WLook.Ink), 12f)
						}
						if (free.size > 1 && WSize.current != WSize.S21) WText("+${free.size - 1}", c.accent, 14f, bold = true)
					}
				}
				WSize.S22, WSize.S32, WSize.S12 -> WSurface(c, WLook.Ink, onClick = open) {
					WLabel("Free now", c.secondary(WLook.Ink), "gift_outline")
					Spacer(GlanceModifier.defaultWeight())
					WNumber(free.size.toString(), 40f, c.content(WLook.Ink))
					WText(first?.title ?: "Nothing free", c.content(WLook.Ink), 13.5f, bold = true, maxLines = 2)
					if (first != null) WText(left(first), c.accent, 12f, bold = true)
				}
				else -> WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
					WLabel("Free now", c.secondary(WLook.Ink), "gift_outline")
					Spacer(GlanceModifier.height(8.dp))
					if (free.isEmpty()) WText("Nothing free right now", c.secondary(WLook.Ink), 13.5f)
					for (game in free.take(3)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
						WText(game.title, c.content(WLook.Ink), 14f, bold = true, modifier = GlanceModifier.defaultWeight())
						WText(left(game), c.accent, 12.5f, bold = true)
					}
				}
			}
		}
	}
}

// ── on sale: wishes that are cheaper, the best discount leads ──────────────────
class SaleWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val wishes = app.repo.wishes.collectAsState().value
			val c = WColors(palette, AppAccent.Games)
			val best: List<Wish> = wishes.filter { it.onSale }.sortedByDescending { it.discount }
			val first = best.firstOrNull()
			val open = actionStartActivity(Widgets.open(context, "wishlist") { putExtra(MainActivity.EXTRA_TAB, "wishlist") })
			val percent = first?.let { "−${it.discount}%" } ?: "–"
			when (WSize.current) {
				WSize.S11 -> WSurface(c, WLook.Solid, WShape.Cookie, onClick = open, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WNumber(percent, 17f, c.onAccent) }
				}
				WSize.S21, WSize.S31, WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber(percent, 22f, c.green)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.title ?: "Nothing on sale", c.fg, 13.5f, bold = true)
							if (first != null) WText(first.text, c.muted, 12f)
						}
					}
				}
				WSize.S22, WSize.S32, WSize.S12 -> WSurface(c, WLook.Card, onClick = open) {
					WLabel("On sale", c.muted, "tag_outline")
					Spacer(GlanceModifier.defaultWeight())
					WNumber(percent, 38f, c.green)
					WText(first?.title ?: "Nothing on sale", c.fg, 13.5f, bold = true, maxLines = 2)
					if (best.size > 1) WText("${best.size - 1} more", c.muted, 11.5f)
				}
				else -> WSurface(c, WLook.Card, onClick = open, padding = 16.dp) {
					WLabel("On sale · ${best.size}", c.muted, "tag_outline")
					Spacer(GlanceModifier.height(8.dp))
					if (best.isEmpty()) WText("Nothing on sale", c.muted, 13.5f)
					for (wish in best.take(3)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
						WText("−${wish.discount}%", c.green, 14f, bold = true)
						Spacer(GlanceModifier.width(10.dp))
						WText(wish.title, c.fg, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
						WText(if (wish.atTarget) "target" else wish.text, if (wish.atTarget) c.accent else c.muted, 12.5f, bold = wish.atTarget)
					}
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
