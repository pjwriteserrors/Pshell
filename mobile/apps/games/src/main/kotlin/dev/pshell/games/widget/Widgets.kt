package dev.pshell.games.widget

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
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

// ── continue: the last game in its cover, play starts the stream ──────────────────
/** docs/mockups/redesign/games-widgets.html › Continue: 1×1 · 2×1 · 3×1 · 5×1 · 2×2 · 3×2 · 5×2 */
class ContinueWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
			val muted = c.secondary(look)
			val now = System.currentTimeMillis() / 1000
			val name = game?.name ?: tr("Nothing played yet")
			val ago = game?.let { Format.ago(it.last, now) }.orEmpty()
			val line = game?.let { "${Format.ago(it.last, now)} · ${Format.playtime(it.playtime)}" }.orEmpty()
			val white = Color.White
			val ink = Color(0xFF141022)
			when (WSize.current) {
				WSize.S11, WSize.S12 -> Single(c.palette.surface, WShape.Round, play, cover) { Key("play", white, ink, null, 34.dp, round = true) }
				WSize.S21 -> WSurface(c, look, WShape.Rounded, cover, play, 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Key("play", white, ink, play, 36.dp)
						HGap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(name, fg, 14f, bold = true)
							WText(ago, muted, 11.5f)
						}
					}
				}
				WSize.S31 -> Line(c, WLook.Card, play, name, line, lead = { Cover(context, cover, 48.dp, 48.dp) }, end = { Key("play", c.accent, c.onAccent, play, 36.dp) })
				WSize.S41 -> Line(c, WLook.Card, play, name, line, lead = { Cover(context, cover, 52.dp, 52.dp) }, end = {
					Key("monitor", c.accentSoft, c.accent, onPc, 36.dp)
					HGap(8.dp)
					Key("play", c.accent, c.onAccent, play)
				})
				else -> {
					val size = WSize.current
					WSurface(c, look, WShape.Rounded, cover, play, if (size == WSize.S22) 14.dp else 16.dp) {
						val label = if (size == WSize.S22) tr("Continue") else tr("Continue · %s", game?.pc.orEmpty()).trimEnd(' ', '·')
						// on cover art the top is the game's logo: the label goes down to the name, on the dark part
						if (cover == null) Head("history", label, muted)
						Fill()
						if (cover != null) Head("history", label, muted)
						WText(name, fg, when (size) { WSize.S22 -> 16f; WSize.S32 -> 19f; else -> 21f }, bold = true, maxLines = 2)
						if (size == WSize.S22) {
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WText(ago, muted, 12f, modifier = GlanceModifier.defaultWeight())
								Key("play", white, ink, play, 36.dp)
							}
						} else {
							WText(line, muted, 12.5f)
							Gap(10.dp)
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								if (size == WSize.S32) {
									WideKey("play", tr("Play"), white, ink, play)
									HGap(8.dp)
									Key("monitor", white.copy(alpha = 0.18f), fg, onPc, 40.dp)
								} else {
									WideKey("cast_connected", tr("Play here"), white, ink, play)
									HGap(8.dp)
									WideKey("monitor", tr("On PC"), white.copy(alpha = 0.18f), fg, onPc)
								}
							}
						}
					}
				}
			}
		}
	}
}

@Composable
private fun Cover(context: Context, cover: Bitmap?, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
	if (cover != null) Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(width, height), Color.Black, WShape.Rounded, cover, false, Color.Black)), null, GlanceModifier.size(width, height), contentScale = ContentScale.FillBounds)
	else Tile("gamepad_variant_outline", Color(0xFF8B7BFF), width)
}

// ── this week: play time per day, today lit ──────────────────────────────
class WeekWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
			@Composable
			fun Chart(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, modifier: GlanceModifier) {
				Image(ImageProvider(Pics.bars(context, values, width, height, c.accent, week.today)), null, modifier.height(height), contentScale = ContentScale.FillBounds)
			}
			val change = week.total - before.total
			val changeText = if (before.total > 0) (if (change >= 0) "+" else "−") + Format.duration(kotlin.math.abs(change)) else ""
			when (WSize.current) {
				WSize.S11, WSize.S12 -> Single(c.accent, WShape.Round, open) { WNumber(total.substringBefore(' '), 15f, c.onAccent) }
				WSize.S21 -> WSurface(c, WLook.Card, WShape.Rounded, null, open, 12.dp) {
					Head("chart_bar", tr("Week"), c.muted)
					Fill()
					Hero(total, 24f, c.fg, 12.dp)
				}
				WSize.S31, WSize.S41 -> WSurface(c, WLook.Card, WShape.Rounded, null, open, 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (WSize.current == WSize.S41) {
							Tile("chart_bar", c.accent)
							HGap(12.dp)
						} else HGap(6.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("This week"), c.muted, 12f)
							WNumber(total, 22f, c.fg)
						}
						Chart(if (WSize.current == WSize.S41) 120.dp else 58.dp, 40.dp, GlanceModifier.width(if (WSize.current == WSize.S41) 120.dp else 58.dp))
					}
				}
				else -> {
					val size = WSize.current
					WSurface(c, WLook.Card, WShape.Rounded, null, open, 14.dp) {
						Head("chart_bar", tr("This week"), c.muted) {
							if (size == WSize.S42) week.most.firstOrNull()?.let { WText(tr("Most: %1\$s · %2\$s", it.game.name, Format.duration(it.seconds)), c.muted, 12f) }
							else if (size == WSize.S32 && changeText.isNotEmpty()) WText(changeText, c.muted, 12f)
						}
						Fill()
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
							Hero(total, 32f, c.fg, share = if (size == WSize.S42) 0.5f else 1f)
							if (size == WSize.S42 && changeText.isNotEmpty()) {
								HGap(10.dp)
								WText(tr("%s vs last week", changeText), c.muted, 12f)
							}
						}
						Fill()
						Chart(280.dp, if (size == WSize.S22) 44.dp else 50.dp, GlanceModifier.fillMaxWidth())
					}
				}
			}
		}
	}
}

// ── free now: what is free to keep, and how long ─────────────────────────────
class FreeWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val free = app.repo.free.collectAsState().value
			val c = WColors(palette, AppAccent.Games)
			val now = System.currentTimeMillis() / 1000
			val open = actionStartActivity(Widgets.open(context, "free") { putExtra(MainActivity.EXTRA_TAB, "free") })
			val first: FreeGame? = free.firstOrNull()
			fun left(game: FreeGame) = Format.left(game.until, now).let { if (it.isEmpty()) game.store else tr("%s left", it) }
			val ink = c.content(WLook.Ink)
			val inkMuted = c.secondary(WLook.Ink)
			val count = trn(free.size, "%d game", "%d games")
			when (WSize.current) {
				WSize.S11, WSize.S12 -> Single(c.accent, WShape.Cookie, open) {
					if (free.isEmpty()) WGlyph("gift_outline", 26.dp, c.onAccent) else WNumber("${free.size}", 20f, c.onAccent)
				}
				WSize.S21 -> WSurface(c, WLook.Ink, WShape.Rounded, null, open, 12.dp) {
					Head("gift_outline", tr("Free"), inkMuted)
					Fill()
					Hero(if (free.isEmpty()) tr("None") else count, 22f, ink, 12.dp)
				}
				WSize.S31 -> Line(c, WLook.Ink, open, first?.title ?: tr("Nothing free"), first?.let(::left), lead = { Tile("gift_outline", c.accent) })
				WSize.S41 -> Line(c, WLook.Ink, open, first?.title ?: tr("Nothing free"), first?.let { "${it.store} · ${left(it)}" }, lead = { Tile("gift_outline", c.accent) },
					end = { if (free.size > 1) WText("+${free.size - 1}", c.accent, 15f, bold = true) })
				WSize.S22, WSize.S32 -> WSurface(c, WLook.Ink, WShape.Rounded, null, open, 14.dp) {
					Head("gift_outline", tr("Free now"), inkMuted)
					Fill()
					Hero("${free.size}", 44f, ink, share = 0.5f)
					Fill()
					WText(first?.title ?: tr("Nothing free"), ink, 13.5f, bold = true)
					if (first != null) WText(left(first), c.accent, 12f, bold = true)
				}
				else -> WSurface(c, WLook.Ink, WShape.Rounded, null, open, 14.dp) {
					Head("gift_outline", tr("Free now"), inkMuted)
					Fill()
					if (free.isEmpty()) WText(tr("Nothing free right now"), inkMuted, 13.5f)
					for ((index, game) in free.take(3).withIndex()) {
						if (index > 0) Gap(8.dp)
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Tile("gift_outline", c.accent, 34.dp)
							HGap(10.dp)
							WText(game.title, ink, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
							WText(left(game), c.accent, 12.5f, bold = true)
						}
					}
					Fill()
				}
			}
		}
	}
}

// ── on sale: wishes that are cheaper, the best discount leads ──────────────────
class SaleWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
			val size = WSize.current
			if (first == null && size != WSize.S11 && size != WSize.S12) {
				// nothing on sale: a calm empty state with the wishlist's size, no dash
				val watching = if (wishes.isEmpty()) tr("Wishlist empty") else tr("%d on your wishlist", wishes.size)
				val tall = size == WSize.S22 || size == WSize.S32 || size == WSize.S42 || size == WSize.S43 || size == WSize.S44
				WSurface(c, WLook.Card, WShape.Rounded, null, open, if (tall) 14.dp else 10.dp) {
					if (tall) {
						Head("tag_outline", tr("On sale"), c.muted)
						Fill()
						Tile("tag_heart_outline", c.green, 44.dp)
						Gap(8.dp)
						WText(tr("Nothing on sale"), c.fg, 15f, bold = true)
						WText(watching, c.muted, 12f)
						Fill()
					} else Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						HGap(2.dp)
						Tile("tag_heart_outline", c.green, 42.dp)
						HGap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(if (size == WSize.S21) tr("No sales") else tr("Nothing on sale"), c.fg, 14f, bold = true)
							WText(if (size == WSize.S21) tr("%d wished", wishes.size) else watching, c.muted, 11.5f)
						}
					}
				}
				return@provideContent
			}
			when (size) {
				WSize.S11, WSize.S12 -> Single(if (first != null) c.green else c.palette.surface, WShape.Cookie, open) {
					if (first != null) WNumber(percent, 14f, c.palette.bg) else WGlyph("tag_outline", 24.dp, c.muted)
				}
				WSize.S21 -> WSurface(c, WLook.Card, WShape.Rounded, null, open, 12.dp) {
					WText(tr("On sale"), c.muted, 12f, bold = true)
					Fill()
					Hero(percent, 24f, c.green, 12.dp)
				}
				WSize.S31, WSize.S41 -> WSurface(c, WLook.Card, WShape.Rounded, null, open, 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						HGap(6.dp)
						WNumber(percent, 24f, c.green)
						HGap(12.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.title ?: tr("Nothing on sale"), c.fg, 14.5f, bold = true)
							if (first != null) WText(if (WSize.current == WSize.S41 && first.atTarget) tr("%s · at your target", first.text) else first.text, c.muted, 12f)
						}
						if (WSize.current == WSize.S41 && best.size > 1) WText("+${best.size - 1}", c.accent, 14f, bold = true)
					}
				}
				WSize.S22, WSize.S32 -> WSurface(c, WLook.Card, WShape.Rounded, null, open, 14.dp) {
					Head("tag_outline", tr("On sale"), c.muted) { if (WSize.current == WSize.S32 && best.size > 1) WText("${best.size}", c.muted, 12f) }
					Fill()
					Hero(percent, 44f, c.green)
					Fill()
					WText(first?.title ?: tr("Nothing on sale"), c.fg, 13.5f, bold = true)
					if (first != null) WText(first.text, c.muted, 12f)
				}
				else -> WSurface(c, WLook.Card, WShape.Rounded, null, open, 14.dp) {
					Head("tag_outline", tr("On sale · %d", best.size), c.muted)
					Fill()
					if (best.isEmpty()) WText(tr("Nothing on sale"), c.muted, 13.5f)
					for ((index, wish) in best.take(3).withIndex()) {
						if (index > 0) Gap(6.dp)
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WText("−${wish.discount}%", c.green, 14f, bold = true, modifier = GlanceModifier.width(54.dp))
							WText(wish.title, c.fg, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
							WText(if (wish.atTarget) tr("target") else wish.text, if (wish.atTarget) c.accent else c.muted, 12.5f, bold = wish.atTarget)
						}
					}
					Fill()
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
