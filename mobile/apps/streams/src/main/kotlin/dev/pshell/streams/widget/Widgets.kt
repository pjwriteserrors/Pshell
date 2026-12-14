package dev.pshell.streams.widget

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

// ── live: favourite channels that are live now ─────────────────────────────────
class LiveWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S44)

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
			when (WSize.current) {
				WSize.S11 -> WSurface(c, WLook.Card, WShape.Round, onClick = first?.let(::play) ?: tonight, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						if (first != null) Face(context, snapshot, first, 60.dp, c) else WGlyph("access_point", 28.dp, c.muted)
					}
				}
				WSize.S21, WSize.S31 -> WSurface(c, WLook.Card, WShape.Pill, onClick = first?.let(::play) ?: tonight, padding = 6.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (first != null) Face(context, snapshot, first, 52.dp, c)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.name ?: "Nobody live", c.fg, 14f, bold = true)
							WText(first?.let { "LIVE" + if (it.viewers > 0) " · ${Format.viewers(it.viewers)}" else "" } ?: "", c.red, 11.5f, bold = true)
						}
					}
				}
				WSize.S22, WSize.S32, WSize.S12 -> WSurface(c, WLook.Card, onClick = tonight) {
					WLabel("Live", c.red, "access_point")
					Spacer(GlanceModifier.defaultWeight())
					WNumber(live.size.toString(), 40f, c.fg)
					Row(verticalAlignment = Alignment.CenterVertically) {
						for (item in live.take(3)) {
							Face(context, snapshot, item, 30.dp, c)
							Spacer(GlanceModifier.width(4.dp))
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = tonight, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (live.isEmpty()) WText("Nobody live", c.muted, 13.5f)
						for (item in live.take(5)) Box(GlanceModifier.padding(end = 8.dp).clickable(play(item))) { Face(context, snapshot, item, 50.dp, c) }
					}
				}
				else -> WSurface(c, WLook.Card, onClick = tonight, padding = 14.dp) {
					WLabel("Live now · ${live.size}", c.red, "access_point")
					Spacer(GlanceModifier.height(6.dp))
					if (live.isEmpty()) WText("Nobody live", c.muted, 13.5f)
					for (item in live.take(if (WSize.current == WSize.S44) 5 else 2)) Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp).clickable(play(item)), verticalAlignment = Alignment.CenterVertically) {
						Face(context, snapshot, item, 40.dp, c)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(item.name, c.fg, 14f, bold = true)
							WText(listOf(item.title, item.category).filter { it.isNotEmpty() }.joinToString(" · "), c.muted, 12f)
						}
						if (item.viewers > 0) WText(Format.viewers(item.viewers), c.red, 12f, bold = true)
					}
				}
			}
		}
	}
}

// ── the next episode: the poster carries it ────────────────────────────────────
class NextWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S22, WSize.S41, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val c = WColors(palette, AppAccent.Streams)
			val next = Widgets.next(snapshot)
			val poster = next?.second?.picture?.let(Widgets::picture)
			val play = actionStartActivity(Widgets.open(context, "play/${next?.second?.id}") { putExtra(MainActivity.EXTRA_PLAY, next?.second?.id ?: "") })
			val look = if (poster != null) WLook.Art else WLook.Ink
			val fg = c.content(look)
			val name = next?.first?.name ?: "Nothing to go on with"
			val episode = next?.second?.let { listOf(Format.episode(it), it.title).filter { s -> s.isNotEmpty() && s != next.first.name }.joinToString(" · ") }.orEmpty()
			val progress = next?.second?.let { snapshot.progress[it.id]?.fraction }?.toFloat() ?: 0f
			when (WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(c, look, WShape.Round, art = poster, onClick = play, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Round(context, "play", Color.White.copy(alpha = 0.92f), Color.Black, 36.dp) }
				}
				WSize.S22, WSize.S32 -> WSurface(c, look, art = poster, onClick = play) {
					Row(GlanceModifier.fillMaxWidth()) {
						Spacer(GlanceModifier.defaultWeight())
						Round(context, "play", c.accent, c.onAccent, 38.dp)
					}
					Spacer(GlanceModifier.defaultWeight())
					WText(name, fg, 15f, bold = true, maxLines = 2)
					WText(episode, fg.copy(alpha = 0.75f), 12f)
				}
				WSize.S41, WSize.S31, WSize.S21 -> WSurface(c, WLook.Card, onClick = play, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (poster != null) Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(96.dp, 56.dp), Color.Black, WShape.Rounded, poster, false, Color.Black)), null, GlanceModifier.size(96.dp, 56.dp))
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(name, c.fg, 14f, bold = true)
							WText(episode, c.muted, 12f)
						}
						Round(context, "play", c.accent, c.onAccent, 44.dp)
					}
				}
				else -> WSurface(c, look, art = poster, onClick = play, padding = 16.dp) {
					WLabel("Next episode", fg.copy(alpha = 0.8f), "play_circle_outline")
					Spacer(GlanceModifier.defaultWeight())
					WText(name, fg, 20f, bold = true, maxLines = 2)
					WText(episode, fg.copy(alpha = 0.8f), 13f)
					Spacer(GlanceModifier.height(10.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Image(ImageProvider(Pics.bar(context, progress, 200.dp, 5.dp, c.accent, Color.White.copy(alpha = 0.25f))), null, GlanceModifier.defaultWeight().height(5.dp), contentScale = ContentScale.FillBounds)
						Spacer(GlanceModifier.width(12.dp))
						Round(context, "play", c.accent, c.onAccent, 44.dp)
					}
					if (WSize.current == WSize.S44 && next != null) {
						val then = Ordering.after(next.first, next.second.id, snapshot.progress)
						if (then != null) {
							Spacer(GlanceModifier.height(8.dp))
							WText("Then · ${Format.episode(then)} ${then.title}", fg.copy(alpha = 0.7f), 12f)
						}
					}
				}
			}
		}
	}
}

// ── this week: planned streams by day ─────────────────────────────────────
class WeekWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val c = WColors(palette, AppAccent.Streams)
			val now = System.currentTimeMillis() / 1000.0
			val zone = ZoneId.systemDefault()
			val coming = Week.upcoming(snapshot.plan, now, 8)
			val tonight = coming.count { Format.day(it.starts) == "today" || it.live }
			val open = actionStartActivity(Widgets.open(context, "plan") { putExtra(MainActivity.EXTRA_TAB, "plan") })
			when (WSize.current) {
				WSize.S21, WSize.S31, WSize.S41 -> WSurface(c, WLook.Solid, WShape.Pill, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						WNumber(tonight.toString(), 26f, c.onAccent)
						Spacer(GlanceModifier.width(8.dp))
						WText("tonight", c.onAccent, 14f, bold = true)
					}
				}
				WSize.S22, WSize.S32, WSize.S12 -> WSurface(c, WLook.Card, onClick = open) {
					WLabel("This week", c.muted, "calendar_week")
					WNumber(tonight.toString(), 34f, c.fg)
					WText("tonight", c.muted, 12f)
					Spacer(GlanceModifier.defaultWeight())
					for (slot in coming.take(2)) SlotRow(c, slot, zone)
				}
				else -> WSurface(c, WLook.Card, onClick = open, padding = 16.dp) {
					WLabel("This week", c.muted, "calendar_week")
					Spacer(GlanceModifier.height(8.dp))
					if (coming.isEmpty()) WText("Nothing planned", c.muted, 13.5f)
					for (slot in coming.take(if (WSize.current == WSize.S44) 8 else 3)) SlotRow(c, slot, zone)
				}
			}
		}
	}

	@Composable
	private fun SlotRow(c: WColors, slot: Slot, zone: ZoneId) {
		val today = Format.day(slot.starts) == "today"
		val day = Instant.ofEpochSecond(slot.starts.toLong()).atZone(zone).toLocalDate()
		Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			WText(if (today || slot.live) Format.time(slot.starts) else Format.weekday(day), if (slot.live) c.red else c.accent, 12.5f, bold = true, modifier = GlanceModifier.width(48.dp))
			WText(slot.name, c.fg, 13.5f, bold = true, modifier = GlanceModifier.defaultWeight())
			if (slot.live) WText("LIVE", c.red, 10.5f, bold = true)
			else if (slot.missed) WText("missed", c.amber, 11f)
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
