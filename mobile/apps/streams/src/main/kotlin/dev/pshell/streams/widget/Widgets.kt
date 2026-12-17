package dev.pshell.streams.widget

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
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
import dev.pshell.streams.App
import dev.pshell.streams.MainActivity
import dev.pshell.streams.data.Episode
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Live
import dev.pshell.streams.data.Ordering
import dev.pshell.streams.data.Series
import dev.pshell.streams.data.Slot
import dev.pshell.streams.data.Snapshot
import dev.pshell.streams.data.Week
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import java.time.Instant
import java.time.ZoneId
import kotlin.math.min

/**
 * The home screen widgets (docs/mockups/redesign/streams-widgets.html): who
 * is live, the next episode in its poster, this week. Pictures from the net
 * (posters, avatars) are fetched here, small, before the widgets draw.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null
	private val pictures = LinkedHashMap<String, Bitmap>()

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			val snapshot = app.repo.snapshot.value
			val wanted = (next(snapshot)?.second?.picture?.let(::listOf).orEmpty() + live(snapshot).take(5).map { avatar(snapshot, it) }).filter { it.isNotEmpty() }
			for (url in wanted) if (url !in pictures) fetch(app, url)?.let { pictures[url] = it }
			while (pictures.size > 24) pictures.remove(pictures.keys.first())
			for (widget in listOf(LiveWidget(), NextWidget(), WeekWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun picture(url: String): Bitmap? = pictures[url]

	private fun fetch(app: App, url: String): Bitmap? = runCatching {
		app.repo.http.newCall(Request.Builder().url(url).build()).execute().use { response ->
			if (!response.isSuccessful) return null
			val bytes = response.body.bytes()
			val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
			BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
			var sample = 1
			while (bounds.outWidth / (sample * 2) >= 480) sample *= 2
			BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
		}
	}.getOrNull()

	/** the series watched last with an episode still to see */
	fun next(snapshot: Snapshot): Pair<Series, Episode>? = snapshot.series.filter { it.status == "active" }.sortedByDescending { it.lastWatched }
		.firstNotNullOfOrNull { series -> Ordering.nextUp(series, snapshot.progress)?.let { series to it } }

	/** favourites first, then the most watched */
	fun live(snapshot: Snapshot): List<Live> = snapshot.live.sortedWith(compareByDescending<Live> { it.favorite }.thenByDescending { it.viewers })

	fun avatar(snapshot: Snapshot, live: Live): String = live.avatar.ifEmpty { snapshot.channelById[live.source]?.avatar.orEmpty() }

	fun open(context: Context, key: String, configure: Intent.() -> Unit = {}): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-streams://$key"))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)
}

private fun app(context: Context) = context.applicationContext as App

/** a round face: the avatar (or the first letter) with a red ring when [ring] */
private fun face(context: Context, picture: Bitmap?, name: String, size: Dp, background: Color, foreground: Color, ring: Color?): Bitmap {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val stroke = if (ring != null) pixels * 0.07f else 0f
	val inner = pixels / 2f - stroke * 1.6f
	if (ring != null) canvas.drawCircle(pixels / 2f, pixels / 2f, pixels / 2f - stroke / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; color = ring.toArgb() })
	if (picture != null) {
		val scale = inner * 2 / min(picture.width, picture.height)
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
				setLocalMatrix(android.graphics.Matrix().apply {
					setScale(scale, scale)
					postTranslate(pixels / 2f - picture.width * scale / 2, pixels / 2f - picture.height * scale / 2)
				})
			}
		}
		canvas.drawCircle(pixels / 2f, pixels / 2f, inner, paint)
	} else {
		canvas.drawCircle(pixels / 2f, pixels / 2f, inner, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background.toArgb() })
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = foreground.toArgb(); textSize = inner * 0.9f; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
		val metrics = paint.fontMetrics
		canvas.drawText(name.take(1).uppercase(), pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	}
	return bitmap
}

@Composable
private fun Face(context: Context, snapshot: Snapshot, live: Live, size: Dp, c: WColors) {
	val picture = Widgets.picture(Widgets.avatar(snapshot, live))
	Image(ImageProvider(face(context, picture, live.name, size, c.palette.surface3, c.fg, c.red)), live.name, GlanceModifier.size(size))
}

@Composable
private fun Round(context: Context, icon: String, background: Color, color: Color, size: Dp, action: Action? = null) {
	Box(GlanceModifier.size(size).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, background)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, color)
	}
}

/** a button: a filled squircle (or circle) with an icon */
@Composable
private fun Act(context: Context, icon: String, size: Dp, background: Color, color: Color, round: Boolean = false, action: Action? = null) {
	Box(GlanceModifier.size(size).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, if (round) WShape.Round else WShape.Rounded, size, background)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.52f, color)
	}
}

/** the small "LIVE" tag */
@Composable
private fun LiveTag(context: Context, c: WColors, text: String = "LIVE") {
	Image(ImageProvider(Pics.text(context, " $text ", 10.5f, Color.White, 800).let { tag(it, c.red) }), text)
}

/** text on a red rounded plate */
private fun tag(text: Bitmap, color: Color): Bitmap {
	val pad = text.height / 5
	val out = Bitmap.createBitmap(text.width + pad * 2, text.height + pad, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(out)
	canvas.drawRoundRect(android.graphics.RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), out.height * 0.3f, out.height * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() })
	canvas.drawBitmap(text, pad.toFloat(), pad / 2f, null)
	return out
}

/** overlapping faces */
@Composable
private fun Stack(context: Context, snapshot: Snapshot, items: List<Live>, size: Dp, c: WColors) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		for ((index, item) in items.withIndex()) {
			if (index > 0) Spacer(GlanceModifier.width(2.dp))
			Face(context, snapshot, item, size, c)
		}
	}
}

// ── live: favourite channels that are live now ─────────────────────────────────
class LiveWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val c = WColors(palette, AppAccent.Streams)
			val live = Widgets.live(snapshot)
			val tonight = actionStartActivity(Widgets.open(context, "tonight") { putExtra(MainActivity.EXTRA_TAB, "tonight") })
			fun play(item: Live) = actionStartActivity(Widgets.open(context, "live/${item.source}") { putExtra(MainActivity.EXTRA_LIVE, item.source) })
			val first = live.firstOrNull()
			val sub = first?.let { listOf(it.category, it.title).firstOrNull { s -> s.isNotEmpty() } }.orEmpty()
			// nobody live: say so with what comes next from the plan, never a lone 0
			val next = Week.upcoming(snapshot.plan, System.currentTimeMillis() / 1000.0, 1).firstOrNull { !it.live }
			val nextLine = next?.let { tr("Next · %s %s", if (Format.isToday(it.starts)) Format.time(it.starts) else Format.day(it.starts), it.name) } ?: tr("Nothing planned")
			val size = WSize.current
			if (first == null && size != WSize.S11 && size != WSize.S12) {
				val tall = size == WSize.S22 || size == WSize.S32 || size == WSize.S42 || size == WSize.S43 || size == WSize.S44
				WSurface(c, WLook.Card, onClick = tonight, padding = if (tall) 14.dp else 10.dp) {
					if (tall) {
						WLabel(tr("Live"), c.muted, "access_point")
						Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							EmptyTile(context, c, 44.dp)
							Spacer(GlanceModifier.height(8.dp))
							WText(tr("Nobody live"), c.fg, 15f, bold = true)
						}
						WText(nextLine, c.muted, 12f)
					} else Row(GlanceModifier.fillMaxSize().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
						EmptyTile(context, c, 42.dp)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Nobody live"), c.fg, 14f, bold = true)
							if (size != WSize.S21) WText(nextLine, c.muted, 11.5f)
						}
					}
				}
				return@provideContent
			}
			when (size) {
				WSize.S11, WSize.S12 -> WSurface(c, WLook.Card, onClick = first?.let(::play) ?: tonight, padding = 6.dp) {
					Spacer(GlanceModifier.defaultWeight())
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
						if (first != null) Face(context, snapshot, first, 40.dp, c) else WGlyph("access_point", 26.dp, c.muted)
					}
					Spacer(GlanceModifier.defaultWeight())
					Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
						if (first != null) LiveTag(context, c) else WText(tr("off"), c.muted, 11f)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Card, onClick = first?.let(::play) ?: tonight, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (first != null) Face(context, snapshot, first, 44.dp, c) else WGlyph("access_point", 26.dp, c.muted)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.name ?: tr("Nobody"), c.fg, 14f, bold = true)
							WText(first?.let { "LIVE" + if (it.viewers > 0) " · ${Format.viewers(it.viewers)}" else "" } ?: tr("live"), if (first != null) c.red else c.muted, 11.5f, bold = true)
						}
					}
				}
				WSize.S31 -> WSurface(c, WLook.Card, onClick = first?.let(::play) ?: tonight, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (first != null) Face(context, snapshot, first, 46.dp, c) else WGlyph("access_point", 26.dp, c.muted)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.name ?: tr("Nobody live"), c.fg, 14.5f, bold = true)
							if (sub.isNotEmpty()) WText(sub, c.muted, 12f)
						}
						Column(horizontalAlignment = Alignment.End) {
							WNumber(live.size.toString(), 24f, c.red)
							WText(tr("live"), c.muted, 10.5f)
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = tonight, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column {
							WLabel("LIVE", c.red, "access_point")
							WNumber(live.size.toString(), 24f, c.fg)
						}
						Spacer(GlanceModifier.defaultWeight())
						if (live.isEmpty()) WText(tr("Nobody live"), c.muted, 13.5f)
						for (item in live.take(4)) Box(GlanceModifier.padding(start = 10.dp).clickable(play(item))) { Face(context, snapshot, item, 44.dp, c) }
					}
				}
				WSize.S22 -> WSurface(c, WLook.Card, onClick = tonight) {
					WLabel(tr("Live"), c.red, "access_point")
					Spacer(GlanceModifier.defaultWeight())
					WNumber(live.size.toString(), 48f, c.fg)
					WText(if (live.size == 1) tr("channel") else tr("channels"), c.muted, 12f)
					Spacer(GlanceModifier.height(8.dp))
					Stack(context, snapshot, live.take(3), 28.dp, c)
				}
				WSize.S32 -> WSurface(c, WLook.Card, onClick = first?.let(::play) ?: tonight) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						if (first != null) LiveTag(context, c) else WLabel(tr("Live"), c.red, "access_point")
						Spacer(GlanceModifier.defaultWeight())
						if (first != null && first.viewers > 0) WText(Format.viewers(first.viewers), c.muted, 12f)
					}
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						if (first != null) Face(context, snapshot, first, 52.dp, c)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.name ?: tr("Nobody live"), c.fg, 16f, bold = true)
							if (sub.isNotEmpty()) WText(sub, c.muted, 12f)
						}
					}
					if (live.size > 1) {
						Spacer(GlanceModifier.height(10.dp))
						Row(verticalAlignment = Alignment.CenterVertically) {
							WText("+${live.size - 1}", c.muted, 12f)
							Spacer(GlanceModifier.width(8.dp))
							Stack(context, snapshot, live.drop(1).take(3), 26.dp, c)
						}
					}
				}
				else -> WSurface(c, WLook.Card, onClick = tonight, padding = 16.dp) {
					WLabel(tr("Live now · %d", live.size), c.red, "access_point")
					Spacer(GlanceModifier.defaultWeight())
					if (live.isEmpty()) WText(tr("Nobody live"), c.muted, 14f)
					val rows = when (WSize.current) { WSize.S43 -> 3; WSize.S44 -> 5; else -> 2 }
					for (item in live.take(rows)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp).clickable(play(item)), verticalAlignment = Alignment.CenterVertically) {
						Face(context, snapshot, item, 40.dp, c)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(item.name, c.fg, 14f, bold = true)
							val line = listOf(item.category, item.title).filter { it.isNotEmpty() }.joinToString(" · ")
							if (line.isNotEmpty()) WText(line, c.muted, 12f)
						}
						if (item.viewers > 0) WText(Format.viewers(item.viewers), c.red, 13f, bold = true)
					}
				}
			}
		}
	}
}

// ── the next episode: the poster carries it ────────────────────────────────────
/** the muted round tile of an empty Live widget */
@Composable
private fun EmptyTile(context: Context, c: WColors, size: Dp) {
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, c.track)), null, GlanceModifier.size(size))
		WGlyph("access_point", size * 0.5f, c.muted)
	}
}

class NextWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val c = WColors(palette, AppAccent.Streams)
			val next = Widgets.next(snapshot)
			val poster = next?.second?.picture?.let(Widgets::picture)
			val play = actionStartActivity(Widgets.open(context, "play/${next?.second?.id}") { putExtra(MainActivity.EXTRA_PLAY, next?.second?.id ?: "") })
			val series = actionStartActivity(Widgets.open(context, "tonight") { putExtra(MainActivity.EXTRA_TAB, "tonight") })
			val look = if (poster != null) WLook.Art else WLook.Ink
			val fg = c.content(look)
			val soft = fg.copy(alpha = 0.78f)
			val white = Color.White
			val dark = Color(0xFF1A0B07)
			val name = next?.first?.name ?: tr("All watched")
			val episode = next?.second?.let { Format.episode(it) }.orEmpty()
			val title = next?.second?.title?.takeIf { it.isNotEmpty() && it != next.first.name }.orEmpty()
			val progress = next?.second?.let { snapshot.progress[it.id]?.fraction }?.toFloat() ?: 0f
			@Composable fun androidx.glance.layout.RowScope.Bar(width: Dp) = Image(ImageProvider(Pics.bar(context, progress, width, 5.dp, white, white.copy(alpha = 0.25f))), null, GlanceModifier.defaultWeight().height(5.dp), contentScale = ContentScale.FillBounds)
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(c, look, art = poster, onClick = play, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Act(context, "play", 34.dp, white, dark, round = true) }
				}
				WSize.S21 -> WSurface(c, look, art = poster, onClick = play, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(name, fg, 14f, bold = true)
							if (episode.isNotEmpty()) WText(episode, soft, 11.5f)
						}
						Act(context, "play", 36.dp, white, dark, round = true)
					}
				}
				WSize.S31 -> WSurface(c, WLook.Card, onClick = play, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (poster != null) Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(46.dp, 57.dp), Color.Black, WShape.Rounded, poster, false, Color.Black)), null, GlanceModifier.size(46.dp, 57.dp))
						else WGlyph("television_play", 30.dp, c.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(name, c.fg, 14f, bold = true)
							if (episode.isNotEmpty()) WText(episode, c.muted, 12f)
						}
						Act(context, "play", 40.dp, c.accent, c.onAccent, round = true)
					}
				}
				WSize.S41 -> WSurface(c, look, art = poster, onClick = play, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(name, fg, 16f, bold = true)
							WText(listOf(episode, title).filter { it.isNotEmpty() }.joinToString(" · "), soft, 12f)
							Spacer(GlanceModifier.height(5.dp))
							Row { Bar(160.dp) }
						}
						Spacer(GlanceModifier.width(10.dp))
						Act(context, "monitor", 40.dp, white.copy(alpha = 0.18f), white, action = series)
						Spacer(GlanceModifier.width(8.dp))
						Act(context, "play", 40.dp, white, dark)
					}
				}
				WSize.S22 -> WSurface(c, look, art = poster, onClick = play) {
					if (episode.isNotEmpty()) WText(episode, soft, 11.5f, bold = true)
					Spacer(GlanceModifier.defaultWeight())
					WText(name, fg, 15f, bold = true, maxLines = 2)
					Spacer(GlanceModifier.height(6.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Bar(60.dp)
						Spacer(GlanceModifier.width(8.dp))
						Act(context, "play", 34.dp, white, dark, round = true)
					}
				}
				else -> {
					val big = WSize.current == WSize.S43 || WSize.current == WSize.S44
					val wide = WSize.current != WSize.S32
					WSurface(c, look, art = poster, onClick = play, padding = if (big) 18.dp else 16.dp) {
						WLabel(tr("Next episode"), soft, "play_circle_outline")
						Spacer(GlanceModifier.defaultWeight())
						WText(name, fg, if (big) 24f else if (wide) 21f else 18f, bold = true, maxLines = 2)
						WText(listOf(episode, title).filter { it.isNotEmpty() }.joinToString(" · "), soft, 12.5f)
						Spacer(GlanceModifier.height(8.dp))
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Bar(200.dp)
							Spacer(GlanceModifier.width(10.dp))
							if (wide) {
								Act(context, "monitor", 40.dp, white.copy(alpha = 0.18f), white, action = series)
								Spacer(GlanceModifier.width(8.dp))
							}
							Act(context, "play", 40.dp, white, dark)
						}
						if (big && next != null) {
							val then = Ordering.after(next.first, next.second.id, snapshot.progress)
							if (then != null) {
								Spacer(GlanceModifier.height(10.dp))
								WText(tr("Then · %s %s", Format.episode(then), then.title), soft, 12f)
							}
						}
					}
				}
			}
		}
	}
}

// ── this week: planned streams by day ─────────────────────────────────────
class WeekWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val c = WColors(palette, AppAccent.Streams)
			val now = System.currentTimeMillis() / 1000.0
			val zone = ZoneId.systemDefault()
			val coming = Week.upcoming(snapshot.plan, now, 60)
			val todaySlots = coming.filter { Format.isToday(it.starts) || it.live }
			val tonight = todaySlots.size
			val nextSlot = coming.firstOrNull { !it.live } ?: coming.firstOrNull()
			val nextLine = nextSlot?.let { "${if (it.live) "LIVE" else Format.time(it.starts)} · ${it.name}" } ?: tr("Nothing planned")
			val today = java.time.LocalDate.now(zone)
			val perDay = (0 until 7).map { offset ->
				val day = today.plusDays(offset.toLong())
				coming.count { Instant.ofEpochSecond(it.starts.toLong()).atZone(zone).toLocalDate() == day }.toFloat()
			}
			val open = actionStartActivity(Widgets.open(context, "plan") { putExtra(MainActivity.EXTRA_TAB, "plan") })
			@Composable fun Days(width: Dp, height: Dp) {
				Column(GlanceModifier.width(width)) {
					Image(ImageProvider(Pics.bars(context, perDay.map { it + 0.15f }, width, height, c.accent, highlight = 0)), null, GlanceModifier.size(width, height))
					Row(GlanceModifier.width(width)) {
						for (offset in 0 until 7) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
							WText(today.plusDays(offset.toLong()).dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, Lang.locale), c.muted, 10f, bold = true)
						}
					}
				}
			}
			when (WSize.current) {
				WSize.S21, WSize.S31 -> WSurface(c, WLook.Solid, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber(tonight.toString(), 34f, c.onAccent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("tonight"), c.onAccent, 14f, bold = true)
							WText(if (WSize.current == WSize.S31) nextLine else nextSlot?.let { if (it.live) tr("live now") else tr("next %s", Format.time(it.starts)) }.orEmpty(), c.onAccent.copy(alpha = 0.75f), 12f)
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column {
							WNumber(tonight.toString(), 26f, c.accent)
							WText(tr("tonight"), c.muted, 11.5f)
						}
						Spacer(GlanceModifier.width(14.dp))
						// the chart takes what is left, so the last day never falls off
						Days((LocalSize.current.width - 20.dp - 84.dp).coerceIn(80.dp, 240.dp), 34.dp)
					}
				}
				WSize.S22 -> WSurface(c, WLook.Card, onClick = open) {
					WLabel(tr("This week"), c.muted, "calendar_week")
					Spacer(GlanceModifier.defaultWeight())
					WNumber(tonight.toString(), 48f, c.accent)
					WText(tr("tonight"), c.muted, 12f)
					Spacer(GlanceModifier.height(6.dp))
					WText(nextSlot?.let { "${if (it.live) "LIVE" else Format.time(it.starts)} ${it.name}" } ?: tr("Nothing planned"), c.fg, 13f, bold = true)
				}
				WSize.S32 -> WSurface(c, WLook.Card, onClick = open) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(tr("Tonight"), c.muted, "calendar_week")
						Spacer(GlanceModifier.defaultWeight())
						WNumber(tonight.toString(), 22f, c.accent)
					}
					Spacer(GlanceModifier.defaultWeight())
					if (coming.isEmpty()) WText(tr("Nothing planned"), c.muted, 13.5f)
					for (slot in coming.take(3)) SlotRow(c, slot, zone)
				}
				else -> {
					val big = WSize.current == WSize.S43 || WSize.current == WSize.S44
					WSurface(c, WLook.Card, onClick = open, padding = 16.dp) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
							Column {
								WLabel(tr("This week"), c.muted, "calendar_week")
								Spacer(GlanceModifier.height(4.dp))
								Row(verticalAlignment = Alignment.Bottom) {
									WNumber(tonight.toString(), 30f, c.accent)
									Spacer(GlanceModifier.width(4.dp))
									WText(tr("tonight"), c.muted, 12f)
								}
							}
							Spacer(GlanceModifier.width(14.dp))
							Days((LocalSize.current.width - 32.dp - 96.dp).coerceIn(80.dp, 220.dp), if (big) 40.dp else 32.dp)
						}
						Spacer(GlanceModifier.defaultWeight())
						if (coming.isEmpty()) WText(tr("Nothing planned"), c.muted, 13.5f)
						for (slot in coming.take(if (big) 6 else 2)) SlotRow(c, slot, zone)
					}
				}
			}
		}
	}

	@Composable
	private fun SlotRow(c: WColors, slot: Slot, zone: ZoneId) {
		val today = Format.isToday(slot.starts)
		val day = Instant.ofEpochSecond(slot.starts.toLong()).atZone(zone).toLocalDate()
		Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			WText(if (slot.live) "LIVE" else if (today) tr("Today") else Format.weekday(day), if (slot.live) c.red else c.accent, 12.5f, bold = true, modifier = GlanceModifier.width(48.dp))
			WText(slot.name, c.fg, 13.5f, bold = true, modifier = GlanceModifier.defaultWeight())
			if (slot.missed) WText(tr("missed"), c.amber, 11f)
			else if (!slot.live) WText(Format.time(slot.starts), c.muted, 12f)
		}
	}
}

class LiveWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = LiveWidget()
}

class NextWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = NextWidget()
}

class WeekWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WeekWidget()
}
