package dev.pshell.lib.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.SizeMode
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.R
import kotlin.math.max
import kotlin.math.min

/*
 * docs/mockups/redesign/widgets.css in Glance. A widget declares the sizes
 * it has a layout for ([responsive]) and asks [WSize.current] which one it
 * is drawn at; each size is its own composition (1×1 one action or number,
 * 2×1 a line, 2×2 one hero value, 4×1 a strip, 4×2 hero + context, 4×4 a
 * small app). What Glance cannot draw (the app's font, icons, rings,
 * charts, shapes, gradients) comes as pictures from [Pics].
 */

/** a widget size in home screen cells (columns × rows) */
enum class WSize(val columns: Int, val rows: Int) {
	S11(1, 1), S12(1, 2), S21(2, 1), S22(2, 2), S31(3, 1), S32(3, 2), S41(4, 1), S42(4, 2), S43(4, 3), S44(4, 4);

	/** the smallest size that counts as this one */
	val dp: DpSize get() = DpSize(edge(columns, Companion.columns), edge(rows, Companion.rows))

	val wide: Boolean get() = columns >= 3
	val tall: Boolean get() = rows >= 3

	companion object {
		/*
		 * One UI's 5×6 home screen, measured on the user's phone (1080 px wide,
		 * screenshots 2026-12-14): 5 columns are 950 px, 2 columns 352 px,
		 * 3 columns 550 px, 1 row 219 px, 2 rows 485 px. At a density of 2.25
		 * that is 156 / 244 / 422 dp across and 97 / 216 dp down; at 2.625 it is
		 * 134 / 209 / 362 and 83 / 185. The boundaries below sit between the
		 * cell counts for both; four and five columns are both "wide" (S4x).
		 */
		private val columns = floatArrayOf(105f, 175f, 265f)
		private val rows = floatArrayOf(125f, 240f, 345f)

		private fun edge(cells: Int, bounds: FloatArray): Dp = if (cells <= 1) 40.dp else bounds[cells - 2].dp

		private fun cells(dp: Float, bounds: FloatArray): Int = 1 + bounds.count { dp >= it }

		/** the size class for the size the widget is drawn at */
		fun of(size: DpSize): WSize {
			val c = cells(size.width.value, columns)
			val r = cells(size.height.value, rows)
			// the closest declared shape that fits
			return entries.filter { it.columns <= c && it.rows <= r }.maxByOrNull { it.columns * 10 + it.rows } ?: S11
		}

		/** the class of the size this widget is drawn at */
		val current: WSize @Composable get() = of(LocalSize.current)
	}
}

/**
 * The widget is drawn at its real size ([SizeMode.Exact]) and picks its
 * layout by [WSize.current]. ([SizeMode.Responsive] handed out the class's
 * smallest size instead: backgrounds drawn at that size were stretched on
 * the phone and lost their round corners.) [sizes] say which classes the
 * widget has layouts for; it is documentation, the layout code decides.
 */
@Suppress("UNUSED_PARAMETER")
fun responsive(vararg sizes: WSize): SizeMode = SizeMode.Exact

// ── colours ─────────────────────────────────────────────────────────────

/** the widget's colours: the shell palette with the app's accent */
class WColors(val palette: Palette, accentOf: AppAccent) {
	init {
		// the opacity of the widget being drawn, for helpers that paint their own background
		Pics.widgetAlpha = palette.widgetAlpha
	}

	val accent: Color = accentOf.color(palette)
	val onAccent: Color = accentOf.on(palette)
	val fg: Color = palette.fg
	val muted: Color = palette.muted
	val faint: Color = palette.faint
	val green: Color = palette.green
	val amber: Color = palette.amber
	val red: Color = palette.red
	val blue: Color = palette.blue
	val pink: Color = palette.pink
	val cyan: Color = palette.cyan
	val track: Color = palette.fg.copy(alpha = 0.12f)
	val accentSoft: Color = accent.copy(alpha = 0.2f)

	/** the text colour on a surface */
	fun content(look: WLook): Color = when (look) {
		WLook.Solid -> onAccent
		WLook.Ink, WLook.Art -> if (palette.dark || look == WLook.Art) Color(0xFFF6EEE8) else Color(0xFF1D1915)
		else -> fg
	}

	fun secondary(look: WLook): Color = content(look).copy(alpha = 0.66f)

	fun fill(look: WLook): Color = when (look) {
		// opaque: a see-through widget over a photo wallpaper has no contrast
		WLook.Glass -> palette.surface
		WLook.Card -> palette.surface
		WLook.Tone -> accent.copy(alpha = 0.22f).compositeOver(palette.surface)
		WLook.Solid -> accent
		WLook.Ink -> if (palette.dark) accent.copy(alpha = 0.34f).compositeOver(Color(0xFF15110F)) else accent.copy(alpha = 0.22f).compositeOver(Color.White)
		WLook.Art -> Color(0xFF2A1D16)
	}

	fun provider(color: Color) = ColorProvider(color)
}

/** `.wg` surfaces */
enum class WLook { Glass, Card, Tone, Solid, Ink, Art }

/** `.wg` outlines: rounded (28 dp), circle, pill, cookie */
enum class WShape { Rounded, Round, Pill, Cookie }

// ── the surface ─────────────────────────────────────────────────────────

/**
 * A widget's background and padding. [art]: a picture (cover, poster) that
 * fills it, darkened towards the bottom so text reads. The surface is drawn
 * as one picture at the widget's size, so every shape works on every
 * Android version.
 */
@Composable
fun WSurface(
	colors: WColors,
	look: WLook = WLook.Glass,
	shape: WShape = WShape.Rounded,
	art: Bitmap? = null,
	onClick: Action? = null,
	padding: Dp = 14.dp,
	content: @Composable ColumnScope.() -> Unit,
) {
	val context = LocalContext.current
	val size = LocalSize.current
	val background = Pics.surface(context, size, colors.fill(look), shape, art, look == WLook.Ink, colors.accent, colors.palette.widgetAlpha)
	Box(
		GlanceModifier.fillMaxSize().then(if (onClick != null) GlanceModifier.clickable(onClick) else GlanceModifier),
		contentAlignment = Alignment.Center,
	) {
		Image(ImageProvider(background), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
		Column(GlanceModifier.fillMaxSize().padding(padding), content = content)
	}
}

// ── small pieces ────────────────────────────────────────────────────────

/** an icon of the shell */
@Composable
fun WGlyph(name: String, size: Dp, color: Color, modifier: GlanceModifier = GlanceModifier) {
	Image(ImageProvider(Pics.glyph(LocalContext.current, name, size, color)), null, modifier.size(size))
}

/** a number (or short text) in the app's font, as large as the mockup's `.wn` */
@Composable
fun WNumber(text: String, size: Float, color: Color, modifier: GlanceModifier = GlanceModifier, weight: Int = 760) {
	val context = LocalContext.current
	val picture = Pics.text(context, text, size, color, weight)
	val density = context.resources.displayMetrics.density
	Image(ImageProvider(picture), text, modifier.size((picture.width / density).dp, (picture.height / density).dp))
}

/** body text (Glance's own font) */
@Composable
fun WText(text: String, color: Color, size: Float = 14f, bold: Boolean = false, maxLines: Int = 1, modifier: GlanceModifier = GlanceModifier) {
	Text(text, modifier, style = TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal), maxLines = maxLines)
}

/** `.wl`: the small label at the top of a widget */
@Composable
fun WLabel(text: String, color: Color, icon: String? = null) {
	androidx.glance.layout.Row(verticalAlignment = Alignment.CenterVertically) {
		if (icon != null) {
			WGlyph(icon, 14.dp, color)
			androidx.glance.layout.Spacer(GlanceModifier.size(5.dp))
		}
		WText(text, color, 11.5f, bold = true)
	}
}

// ── pictures ────────────────────────────────────────────────────────────

/** What Glance cannot draw, drawn into bitmaps at the screen's density. */
object Pics {
	/** the user's widget opacity (netcore's setting) of the widget being drawn; set by [WColors] */
	@Volatile var widgetAlpha: Float = 1f

	/** [bitmap] at [alpha] (a background drawn elsewhere, faded like the others) */
	fun faded(bitmap: Bitmap, alpha: Float = widgetAlpha): Bitmap {
		if (alpha >= 0.999f) return bitmap
		val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
		Canvas(out).drawBitmap(bitmap, 0f, 0f, Paint().apply { this.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt() })
		return out
	}

	private fun px(context: Context, dp: Dp) = (dp.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

	private var sans: Typeface? = null

	fun font(context: Context, weight: Int): Typeface {
		val base = sans ?: (ResourcesCompat.getFont(context, R.font.adwaita_sans) ?: Typeface.DEFAULT).also { sans = it }
		return Typeface.create(base, weight.coerceIn(100, 900), false)
	}

	fun glyph(context: Context, name: String, size: Dp, color: Color): Bitmap {
		val pixels = px(context, size).coerceAtLeast(8)
		val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			typeface = ResourcesCompat.getFont(context, R.font.symbols)
			textSize = pixels * 0.92f
			this.color = color.toArgb()
			textAlign = Paint.Align.CENTER
		}
		val metrics = paint.fontMetrics
		Canvas(bitmap).drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
		return bitmap
	}

	/** the largest size (sp, at most [size], at least [min]) at which [text] fits in [width] */
	fun fit(context: Context, text: String, size: Float, width: Dp, weight: Int = 760, min: Float = 11f): Float {
		val density = context.resources.displayMetrics.scaledDensity
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(context, weight); letterSpacing = -0.035f }
		val room = width.value * context.resources.displayMetrics.density
		var s = size
		while (s > min) {
			paint.textSize = s * density
			if (paint.measureText(text) <= room) break
			s -= 1f
		}
		return s
	}

	/** [size] in sp, tight around the text */
	fun text(context: Context, text: String, size: Float, color: Color, weight: Int = 760): Bitmap {
		val density = context.resources.displayMetrics.scaledDensity
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			typeface = font(context, weight)
			textSize = size * density
			this.color = color.toArgb()
			letterSpacing = -0.035f
		}
		val width = paint.measureText(text).toInt().coerceAtLeast(1) + 2
		val metrics = paint.fontMetrics
		val height = (metrics.descent - metrics.ascent).toInt().coerceAtLeast(1)
		val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
		Canvas(bitmap).drawText(text, 1f, -metrics.ascent, paint)
		return bitmap
	}

	fun shapePath(shape: WShape, w: Float, h: Float, radius: Float): Path = Path().apply {
		when (shape) {
			WShape.Rounded -> addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
			WShape.Round -> addOval(RectF(0f, 0f, w, h), Path.Direction.CW)
			WShape.Pill -> addRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, Path.Direction.CW)
			WShape.Cookie -> COOKIE.forEachIndexed { index, (x, y) -> if (index == 0) moveTo(w * x / 100f, h * y / 100f) else lineTo(w * x / 100f, h * y / 100f) }.also { close() }
		}
	}

	private val COOKIE = listOf(
		50 to 0, 61 to 8, 75 to 4, 80 to 18, 94 to 22, 92 to 37, 100 to 50, 92 to 63, 94 to 78, 80 to 82, 75 to 96, 61 to 92,
		50 to 100, 39 to 92, 25 to 96, 20 to 82, 6 to 78, 8 to 63, 0 to 50, 8 to 37, 6 to 22, 20 to 18, 25 to 4, 39 to 8,
	)

	/** the background of [WSurface] */
	/** [alpha]: the user's widget opacity (netcore's setting) for the whole background */
	fun surface(context: Context, size: DpSize, fill: Color, shape: WShape, art: Bitmap?, ink: Boolean, accent: Color, alpha: Float = 1f): Bitmap {
		val w = px(context, size.width).coerceIn(8, 1400)
		val h = px(context, size.height).coerceIn(8, 1400)
		val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)
		val path = shapePath(shape, w.toFloat(), h.toFloat(), px(context, if (size.width < 100.dp || size.height < 100.dp) 26.dp else 28.dp).toFloat())
		val paint = Paint(Paint.ANTI_ALIAS_FLAG)
		// drawn into a layer at the user's opacity, so art and its scrim fade together
		val layer = if (alpha < 0.999f) canvas.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), (alpha.coerceIn(0f, 1f) * 255).toInt()) else -1
		when {
			art != null -> {
				val scale = max(w.toFloat() / art.width, h.toFloat() / art.height)
				paint.shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
					setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate((w - art.width * scale) / 2, (h - art.height * scale) / 2) })
				}
				canvas.drawPath(path, paint)
				paint.shader = LinearGradient(0f, h * 0.35f, 0f, h.toFloat(), 0x00000000, 0x99000000.toInt(), Shader.TileMode.CLAMP)
				canvas.drawPath(path, paint)
			}
			ink -> {
				val end = lerp(fill, Color.Black, 0.45f)
				paint.shader = LinearGradient(0f, 0f, w * 0.6f, h.toFloat(), fill.toArgb(), end.toArgb(), Shader.TileMode.CLAMP)
				canvas.drawPath(path, paint)
			}
			else -> {
				paint.color = fill.toArgb()
				canvas.drawPath(path, paint)
			}
		}
		if (layer >= 0) canvas.restoreToCount(layer)
		return bitmap
	}

	/** a background in [color] at the user's widget opacity, for widgets that draw their own surface */
	fun tinted(color: Color, palette: Palette): Color = color.copy(alpha = color.alpha * palette.widgetAlpha)

	/** filled shape (the cookie of a 1×1 action, a round button) */
	fun shape(context: Context, shape: WShape, size: Dp, color: Color): Bitmap {
		val p = px(context, size)
		val bitmap = Bitmap.createBitmap(p, p, Bitmap.Config.ARGB_8888)
		Canvas(bitmap).drawPath(shapePath(shape, p.toFloat(), p.toFloat(), p * 0.36f), Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() })
		return bitmap
	}

	/** nested rings from the outside in: (fill 0…1, colour) */
	fun ring(context: Context, parts: List<Pair<Float, Color>>, size: Dp, stroke: Dp, track: Color, gap: Dp = 3.dp): Bitmap {
		val p = px(context, size)
		val s = px(context, stroke).toFloat()
		val g = px(context, gap).toFloat()
		val bitmap = Bitmap.createBitmap(p, p, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s; strokeCap = Paint.Cap.ROUND }
		parts.forEachIndexed { index, (value, color) ->
			val inset = s / 2 + index * (s + g)
			if (inset * 2 >= p) return@forEachIndexed
			val box = RectF(inset, inset, p - inset, p - inset)
			paint.color = track.toArgb()
			canvas.drawArc(box, 0f, 360f, false, paint)
			paint.color = color.toArgb()
			val sweep = 360f * value.coerceIn(0f, 1f)
			// round caps add half a stroke at each end: below that the arc would be a blob
			val capDeg = Math.toDegrees((s / (box.width() / 2)).toDouble()).toFloat()
			if (sweep >= capDeg) canvas.drawArc(box, -90f, sweep - capDeg, false, paint.apply { strokeCap = Paint.Cap.ROUND })
			else if (sweep > 0f) canvas.drawArc(box, -90f, sweep, false, paint.apply { strokeCap = Paint.Cap.BUTT })
			paint.strokeCap = Paint.Cap.ROUND
		}
		return bitmap
	}

	/** rounded bars ([highlight]: the bar drawn in full colour, the rest dimmed; -1: all full) */
	fun bars(context: Context, values: List<Float>, width: Dp, height: Dp, color: Color, highlight: Int = -1, track: Color? = null): Bitmap {
		val w = px(context, width)
		val h = px(context, height)
		val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		if (values.isEmpty()) return bitmap
		val canvas = Canvas(bitmap)
		val top = values.max().coerceAtLeast(1e-6f)
		val gap = w * 0.25f / values.size
		val bar = (w - gap * (values.size - 1)) / values.size
		val paint = Paint(Paint.ANTI_ALIAS_FLAG)
		values.forEachIndexed { index, value ->
			val x = index * (bar + gap)
			if (track != null) {
				paint.color = track.toArgb()
				canvas.drawRoundRect(RectF(x, 0f, x + bar, h.toFloat()), bar / 2, bar / 2, paint)
			}
			val height = max(bar, h * (value / top))
			paint.color = (if (highlight < 0 || index == highlight) color else color.copy(alpha = 0.45f)).toArgb()
			canvas.drawRoundRect(RectF(x, h - height, x + bar, h.toFloat()), min(bar / 2, height / 2), min(bar / 2, height / 2), paint)
		}
		return bitmap
	}

	/** a line chart with a soft fill under it */
	fun line(context: Context, values: List<Float>, width: Dp, height: Dp, color: Color, fill: Boolean = true): Bitmap {
		val w = px(context, width)
		val h = px(context, height)
		val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		if (values.size < 2) return bitmap
		val canvas = Canvas(bitmap)
		val low = values.min()
		val high = values.max().let { if (it - low < 1e-6f) low + 1f else it }
		val stroke = px(context, 2.5.dp).toFloat()
		fun x(i: Int) = i * (w - stroke) / (values.size - 1) + stroke / 2
		fun y(v: Float) = h - stroke - (v - low) / (high - low) * (h - stroke * 2)
		val path = Path().apply { values.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
		if (fill) {
			val area = Path(path).apply { lineTo(x(values.size - 1), h.toFloat()); lineTo(x(0), h.toFloat()); close() }
			canvas.drawPath(area, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), color.copy(alpha = 0.35f).toArgb(), color.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP) })
		}
		canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color.toArgb() })
		return bitmap
	}

	/** a rounded progress bar */
	fun bar(context: Context, fill: Float, width: Dp, height: Dp, color: Color, track: Color): Bitmap {
		val w = px(context, width)
		val h = px(context, height)
		val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)
		val paint = Paint(Paint.ANTI_ALIAS_FLAG)
		paint.color = track.toArgb()
		canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, paint)
		val f = fill.coerceIn(0f, 1f)
		if (f > 0f) {
			paint.color = color.toArgb()
			canvas.drawRoundRect(RectF(0f, 0f, max(h.toFloat(), w * f), h.toFloat()), h / 2f, h / 2f, paint)
		}
		return bitmap
	}
}
