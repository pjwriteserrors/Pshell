package dev.pshell.music.widget

import dev.pshell.lib.ui.tr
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
import androidx.glance.LocalSize
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.glance.action.ActionParameters.Key
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import androidx.glance.LocalContext
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import dev.pshell.lib.ui.Palette
import dev.pshell.music.App
import dev.pshell.music.MainActivity
import dev.pshell.music.Shown
import dev.pshell.music.data.Lrc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the widgets show (screen 8): the player, the sung line, the recognize button. */
data class Look(
	val title: String = "", val sub: String = "", val playing: Boolean = false, val cover: Bitmap? = null, val line: String = "",
	val artist: String = "", val device: String = "", val pc: Boolean = false, val fraction: Float = 0f,
	val before: String = "", val after: String = "", val found: String = "", val foundBy: String = "",
	/** nothing plays anywhere (no song on the phone or a PC) */
	val idle: Boolean = true,
	/** [line] is a sung line (the song has timed lyrics) */
	val lyrics: Boolean = false,
)

object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null
	private var coverOf = ""
	val look = MutableStateFlow(Look())

	/** the player widget again (what plays, the palette); the cover is fetched when the song changed */
	fun update(app: App) {
		pending?.cancel()
		pending = scope.launch {
			delay(400)
			val shown = withContext(Dispatchers.Main) { app.shown.value }
			val song = app.songOf(shown)
			val title = app.title(shown)
			val sub = when (shown) {
				is Shown.Phone -> listOf(shown.now.artist.ifEmpty { song?.artist.orEmpty() }, tr("This phone")).filter { it.isNotEmpty() }.joinToString(" · ")
				is Shown.Pc -> listOf(shown.play.artist, shown.play.name).filter { it.isNotEmpty() }.joinToString(" · ")
				Shown.Nothing -> ""
			}
			val coverPath = song?.let { app.repo.library.value.albumOf(it)?.cover ?: it.path }.orEmpty()
			var cover = look.value.cover
			if (coverPath != coverOf) {
				coverOf = coverPath
				cover = if (coverPath.isEmpty()) null else runCatching {
					app.images.execute(ImageRequest.Builder(app).data(app.repo.nas.coverUrl(coverPath)).size(192).allowHardware(false).build()).image?.toBitmap()
				}.getOrNull()
			}
			val (artist, device) = when (shown) {
				is Shown.Phone -> shown.now.artist.ifEmpty { song?.artist.orEmpty() } to ""
				is Shown.Pc -> shown.play.artist to shown.play.name
				Shown.Nothing -> "" to ""
			}
			val fraction = when (shown) {
				is Shown.Phone -> if (shown.now.durationMs > 0) withContext(Dispatchers.Main) { app.player.positionMs() }.toFloat() / shown.now.durationMs else 0f
				is Shown.Pc -> if (shown.play.length > 0) (shown.play.positionNow() / shown.play.length).toFloat() else 0f
				Shown.Nothing -> 0f
			}
			val last = app.repo.found.value.firstOrNull()
			look.value = look.value.copy(
				title = title, sub = sub, playing = app.playing(shown), cover = cover, artist = artist, device = device, pc = shown is Shown.Pc,
				idle = shown == Shown.Nothing || title.isEmpty(),
				fraction = fraction.coerceIn(0f, 1f), found = last?.title.orEmpty(), foundBy = last?.artist.orEmpty(),
			)
			runCatching { PlayerWidget().updateAll(app) }
			runCatching { RecognizeWidget().updateAll(app) }
			updateLine(app)
		}
	}

	/** the lyrics widget's line */
	fun updateLine(app: App) {
		scope.launch {
			val shown = withContext(Dispatchers.Main) { app.shown.value }
			val words = app.words.value
			val index = if (words.synced) withContext(Dispatchers.Main) { Lrc.index(words.lines, app.positionOf(shown)) } else -1
			val line = words.lines.getOrNull(index)?.text.orEmpty()
			look.value = look.value.copy(
				line = line, lyrics = line.isNotEmpty(),
				before = words.lines.getOrNull(index - 1)?.text.orEmpty(), after = words.lines.getOrNull(index + 1)?.text.orEmpty(),
			)
			runCatching { LyricsWidget().updateAll(app) }
		}
	}

	fun open(context: Context, what: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_OPEN, what)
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

private val COMMAND = Key<String>("command")

/** prev / play-pause / next of what is shown (the phone or a PC) */
class Control : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		withContext(Dispatchers.Main) {
			when (parameters[COMMAND]) {
				"previous" -> app.previous()
				"next" -> app.next()
				else -> app.toggle()
			}
		}
	}
}

private fun control(command: String) = actionRunCallback<Control>(actionParametersOf(COMMAND to command))

/** a round control: [filled] is the light play button on the cover */
@Composable
private fun Key(icon: String, size: Dp, color: Color, command: String, fill: Color? = null) {
	if (fill == null) WGlyph(icon, size, color, GlanceModifier.clickable(control(command)))
	else Box(GlanceModifier.size(size + 20.dp).clickable(control(command)), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Rounded, size + 20.dp, fill)), null, GlanceModifier.size(size + 20.dp))
		WGlyph(icon, size, color)
	}
}

@Composable
private fun CoverPic(look: Look, size: Dp, colors: WColors) {
	val cover = look.cover
	if (cover != null) Image(ImageProvider(rounded(cover, size)), null, GlanceModifier.size(size))
	else Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Rounded, size, colors.accentSoft)), null, GlanceModifier.size(size))
		WGlyph("music", size * 0.45f, colors.accent)
	}
}

/** the cover with the widget's corner radius */
private fun rounded(cover: Bitmap, size: Dp): Bitmap {
	val out = Bitmap.createBitmap(cover.width, cover.height, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(out)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = android.graphics.BitmapShader(cover, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }
	val r = cover.width * (if (size < 60.dp) 0.26f else 0.16f)
	canvas.drawRoundRect(android.graphics.RectF(0f, 0f, cover.width.toFloat(), cover.height.toFloat()), r, r, paint)
	return out
}

/** the light play/pause button on the cover: a squircle (round when [round]) of [size] */
@Composable
private fun PlayBtn(icon: String, size: Dp, round: Boolean = false) {
	Box(GlanceModifier.size(size).clickable(control("toggle")), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, if (round) WShape.Round else WShape.Rounded, size, LIGHT)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.52f, INK)
	}
}

private val INK = Color(0xFF2A120A)
private val LIGHT = Color(0xFFFFF4EE)

/** previous · play · next, spread over the row */
@Composable
private fun Controls(toggle: String, fg: Color, play: Dp, keys: Dp) {
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Key("skip_previous", keys, fg, "previous")
		Spacer(GlanceModifier.defaultWeight())
		PlayBtn(toggle, play)
		Spacer(GlanceModifier.defaultWeight())
		Key("skip_next", keys, fg, "next")
	}
}

/** a rounded pill button that opens the app ([text] with [icon]) */
@Composable
private fun Pill(text: String, icon: String, fill: Color, fg: Color, width: Dp, height: Dp = 40.dp, onClick: androidx.glance.action.Action) {
	Box(GlanceModifier.size(width, height).clickable(onClick), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.surface(LocalContext.current, DpSize(width, height), fill, WShape.Pill, null, false, fill)), null, GlanceModifier.size(width, height))
		Row(verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 18.dp, fg)
			Spacer(GlanceModifier.width(6.dp))
			WText(text, fg, 13.5f, bold = true)
		}
	}
}

/** a round tile with an icon */
@Composable
private fun RoundTile(icon: String, size: Dp, fill: Color, fg: Color, onClick: androidx.glance.action.Action? = null) {
	Box(GlanceModifier.size(size).then(if (onClick != null) GlanceModifier.clickable(onClick) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.48f, fg)
	}
}

/**
 * The player when nothing plays: the app's colour, "Nothing playing" and a
 * way in ("Listen" opens the app on its Listen tab; the larger sizes add
 * Recognize) – no empty cover and no empty progress bar.
 */
@Composable
private fun IdlePlayer(colors: WColors, size: WSize, inner: DpSize, open: androidx.glance.action.Action, recognize: androidx.glance.action.Action) {
	val fg = colors.content(WLook.Ink)
	val dim = colors.secondary(WLook.Ink)
	when (size) {
		WSize.S11, WSize.S12 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { RoundTile("music", 42.dp, colors.accent, colors.onAccent) }
		WSize.S21, WSize.S31, WSize.S41 -> Row(GlanceModifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			RoundTile("music", 44.dp, colors.accentSoft, colors.accent)
			Spacer(GlanceModifier.width(10.dp))
			Column(GlanceModifier.defaultWeight()) {
				WText(if (size == WSize.S21) tr("Music") else tr("Nothing playing"), fg, 14.5f, bold = true)
				if (size != WSize.S21) WText(tr("Music"), dim, 11.5f)
			}
			if (size == WSize.S41) Pill(tr("Listen"), "play", colors.accent, colors.onAccent, 104.dp, onClick = open)
		}
		WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
			WLabel(tr("Music"), dim, "music")
			Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
				WText(tr("Nothing"), fg, 17f, bold = true)
				WText(tr("playing"), fg, 17f, bold = true)
			}
			Pill(tr("Listen"), "play", colors.accent, colors.onAccent, inner.width, 38.dp, onClick = open)
		}
		else -> Column(GlanceModifier.fillMaxSize()) {
			WLabel(tr("Music"), dim, "music")
			Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
				WText(tr("Nothing playing"), fg, if (size == WSize.S32) 18f else 22f, bold = true)
			}
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				Pill(tr("Listen"), "play", colors.accent, colors.onAccent, if (size == WSize.S32) 112.dp else 132.dp, 44.dp, onClick = open)
				Spacer(GlanceModifier.defaultWeight())
				RoundTile("ear_hearing", 44.dp, colors.accentSoft, colors.accent, recognize)
			}
		}
	}
}

@Composable
private fun room(pad: Dp): DpSize = LocalSize.current.let { DpSize((it.width - pad * 2).coerceAtLeast(8.dp), (it.height - pad * 2).coerceAtLeast(8.dp)) }

/** the cover-coloured player: the cover is the background; each size its own layout (music-widgets.html) */
class PlayerWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsStateCompat(), AppAccent.Music)
			val look = Widgets.look.collectAsStateCompat()
			val open = actionStartActivity(Widgets.open(context, "now"))
			val art = look.cover
			// no cover: the app's colour (from the phone's wallpaper), not a fixed brown
			val surface = if (art != null) WLook.Art else WLook.Ink
			val fg = colors.content(surface)
			val dim = colors.secondary(surface)
			val toggle = if (look.playing) "pause" else "play"
			val title = look.title
			val device = look.device.ifEmpty { if (look.pc) tr("PC") else tr("Phone") }
			val deviceIcon = if (look.pc) "monitor" else "cellphone"
			val size = WSize.current
			val pad = when (size) { WSize.S11 -> 4.dp; WSize.S21, WSize.S31, WSize.S41 -> 8.dp; WSize.S43, WSize.S44 -> 16.dp; else -> 12.dp }
			if (look.idle) {
				WSurface(colors, WLook.Ink, onClick = actionStartActivity(Widgets.open(context, "listen")), padding = pad) {
					IdlePlayer(colors, size, room(pad), actionStartActivity(Widgets.open(context, "listen")), actionStartActivity(Widgets.open(context, "recognize")))
				}
				return@provideContent
			}
			WSurface(colors, surface, art = art, onClick = open, padding = pad) {
				val inner = room(pad)
				when (size) {
					WSize.S11, WSize.S12 -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlayBtn(toggle, 38.dp, round = true) }
					WSize.S21 -> Row(GlanceModifier.fillMaxSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(title, fg, 14f, bold = true)
							WText(look.artist, dim, 11.5f)
						}
						PlayBtn(toggle, 40.dp, round = true)
					}
					WSize.S31 -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						CoverPic(look, inner.height.coerceAtMost(58.dp), colors)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(title, fg, 14f, bold = true)
							WText(look.artist, dim, 11.5f)
						}
						PlayBtn(toggle, 42.dp, round = true)
					}
					WSize.S41 -> Row(GlanceModifier.fillMaxSize().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
						CoverPic(look, inner.height.coerceAtMost(58.dp), colors)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(title, fg, 14.5f, bold = true)
							WText(listOf(look.artist, device).filter { it.isNotEmpty() }.joinToString(" · "), dim, 11.5f)
						}
						Key("skip_previous", 24.dp, fg, "previous")
						Spacer(GlanceModifier.width(8.dp))
						PlayBtn(toggle, 44.dp)
						Spacer(GlanceModifier.width(8.dp))
						Key("skip_next", 24.dp, fg, "next")
					}
					WSize.S22 -> Column(GlanceModifier.fillMaxSize()) {
						WLabel(device, dim, deviceIcon)
						Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.Bottom) {
							WText(title, fg, 15f, bold = true)
							WText(look.artist, dim, 11.5f)
						}
						Spacer(GlanceModifier.height(8.dp))
						Controls(toggle, fg, 42.dp, 24.dp)
					}
					WSize.S32 -> Column(GlanceModifier.fillMaxSize()) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							CoverPic(look, 58.dp, colors)
							Spacer(GlanceModifier.width(10.dp))
							Column(GlanceModifier.defaultWeight()) {
								WLabel(device, dim, deviceIcon)
								WText(title, fg, 14.5f, bold = true)
								WText(look.artist, dim, 11.5f)
							}
						}
						Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.bar(context, look.fraction, inner.width, 5.dp, LIGHT, LIGHT.copy(alpha = 0.25f))), null, GlanceModifier.fillMaxWidth().height(5.dp))
						}
						Controls(toggle, fg, 46.dp, 26.dp)
					}
					WSize.S42 -> Row(GlanceModifier.fillMaxSize()) {
						CoverPic(look, inner.height.coerceAtMost(150.dp), colors)
						Spacer(GlanceModifier.width(14.dp))
						Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
							WLabel(device, dim, deviceIcon)
							WText(title, fg, 18f, bold = true, modifier = GlanceModifier.padding(top = 8.dp))
							WText(look.artist, dim, 12f)
							Spacer(GlanceModifier.defaultWeight())
							Controls(toggle, fg, 46.dp, 26.dp)
						}
					}
					else -> Column(GlanceModifier.fillMaxSize()) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							CoverPic(look, 96.dp, colors)
							Spacer(GlanceModifier.width(14.dp))
							Column(GlanceModifier.defaultWeight()) {
								WLabel(device, dim, deviceIcon)
								WText(title, fg, 20f, bold = true, modifier = GlanceModifier.padding(top = 6.dp))
								WText(look.artist, dim, 12.5f)
							}
						}
						Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.bar(context, look.fraction, inner.width, 6.dp, LIGHT, LIGHT.copy(alpha = 0.25f))), null, GlanceModifier.fillMaxWidth().height(6.dp))
						}
						Row(GlanceModifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
							Spacer(GlanceModifier.defaultWeight())
							Key("skip_previous", 30.dp, fg, "previous")
							Spacer(GlanceModifier.width(22.dp))
							PlayBtn(toggle, 56.dp)
							Spacer(GlanceModifier.width(22.dp))
							Key("skip_next", 30.dp, fg, "next")
							Spacer(GlanceModifier.defaultWeight())
						}
					}
				}
			}
		}
	}
}

/** the sung line: big; the larger sizes add the lines around it */
class LyricsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsStateCompat(), AppAccent.Music)
			val look = Widgets.look.collectAsStateCompat()
			val open = actionStartActivity(Widgets.open(context, "lyrics"))
			val size = WSize.current
			if (look.idle || !look.lyrics) {
				// nothing plays, or the song has no timed lyrics: say so, never a lone word
				val head = if (look.idle) tr("Nothing playing") else look.title
				val sub = if (look.idle) tr("Lyrics") else tr("No lyrics")
				val big = size == WSize.S22 || size == WSize.S32 || size == WSize.S42 || size == WSize.S43 || size == WSize.S44 || size == WSize.S12
				WSurface(colors, WLook.Card, onClick = if (look.idle) actionStartActivity(Widgets.open(context, "listen")) else open, padding = if (big) 14.dp else 8.dp) {
					if (big) {
						WGlyph("format_quote_open", 24.dp, colors.accent)
						Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
							WText(head, colors.fg, 16f, bold = true, maxLines = 2)
						}
						WText(sub, colors.muted, 12f)
					} else Row(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("format_quote_open", 22.dp, colors.accent.copy(alpha = 0.6f))
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(head, colors.fg, 14f, bold = true)
							WText(sub, colors.muted, 11.5f)
						}
					}
				}
				return@provideContent
			}
			val line = look.line
			when (size) {
				WSize.S22, WSize.S12 -> WSurface(colors, WLook.Solid, onClick = open, padding = 12.dp) {
					WGlyph("format_quote_open", 24.dp, colors.onAccent)
					Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						WText(line, colors.onAccent, 15f, bold = true, maxLines = 4)
					}
					WText(look.title, colors.onAccent.copy(alpha = 0.7f), 11.5f)
				}
				WSize.S32 -> WSurface(colors, WLook.Ink, onClick = open, padding = 12.dp) {
					val fg = colors.content(WLook.Ink)
					WText(look.before, fg.copy(alpha = 0.4f), 12.5f, bold = true)
					Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						WText(line, fg, 17f, bold = true, maxLines = 3)
					}
					WText(look.title, colors.secondary(WLook.Ink), 11.5f)
				}
				WSize.S42, WSize.S43, WSize.S44 -> WSurface(colors, WLook.Ink, onClick = open, padding = 14.dp) {
					val fg = colors.content(WLook.Ink)
					WText(look.before, fg.copy(alpha = 0.4f), 14f, bold = true)
					Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						WText(line, fg, 20f, bold = true, maxLines = 2)
					}
					WText(look.after, fg.copy(alpha = 0.4f), 14f, bold = true)
					WText(listOf(look.title, look.artist).filter { it.isNotEmpty() }.joinToString(" · "), colors.secondary(WLook.Ink), 11.5f, modifier = GlanceModifier.padding(top = 6.dp))
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = if (size == WSize.S41) 8.dp else 8.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("format_quote_open", if (size == WSize.S41) 26.dp else 22.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						WText(line, colors.fg, if (size == WSize.S41) 16f else 13.5f, bold = true, maxLines = 2, modifier = GlanceModifier.defaultWeight())
					}
				}
			}
		}
	}
}

/** listen and name the song: 1×1 cookie, 2×1/3×1 pill, 2×2 with the last song found */
class RecognizeWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S22)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.collectAsStateCompat(), AppAccent.Music)
			val look = Widgets.look.collectAsStateCompat()
			val open = actionStartActivity(Widgets.open(context, "recognize"))
			when (val size = WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = open, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("ear_hearing", 28.dp, colors.onAccent) }
				}
				WSize.S21, WSize.S31, WSize.S41 -> WSurface(colors, WLook.Solid, WShape.Pill, onClick = open, padding = 8.dp) {
					val ring = if (size == WSize.S21) 46.dp else 52.dp
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(ring), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.shape(context, WShape.Round, ring, colors.onAccent.copy(alpha = 0.14f))), null, GlanceModifier.size(ring))
							WGlyph("ear_hearing", ring * 0.52f, colors.onAccent)
						}
						Spacer(GlanceModifier.width(10.dp))
						WText(if (size == WSize.S21) tr("Listen") else tr("Recognize"), colors.onAccent, if (size == WSize.S21) 14.5f else 16f, bold = true)
					}
				}
				else -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
						Box(GlanceModifier.size(70.dp), contentAlignment = Alignment.Center) {
							Image(ImageProvider(Pics.shape(context, WShape.Cookie, 70.dp, colors.accent)), null, GlanceModifier.size(70.dp))
							WGlyph("ear_hearing", 32.dp, colors.onAccent)
						}
					}
					if (look.found.isNotEmpty()) {
						WText(look.found, colors.fg, 12.5f, bold = true)
						WText(look.foundBy, colors.muted, 11.5f)
					} else WText(tr("Recognize"), colors.fg, 13.5f, bold = true)
				}
			}
		}
	}
}

@Composable
private fun <T> MutableStateFlow<T>.collectAsStateCompat(): T = collectAsState().value

class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PlayerWidget()
}

class LyricsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = LyricsWidget()
}

class RecognizeWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = RecognizeWidget()
}
