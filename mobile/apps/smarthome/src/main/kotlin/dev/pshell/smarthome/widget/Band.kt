package dev.pshell.smarthome.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WNumber
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WText
import kotlin.math.max

/*
 * The widgets' v2 pieces (docs/mockups/redesign/<app>-widgets.html, reference:
 * the hand-made widgets of home-oneui.html): an opaque panel of any colour
 * with One UI's corners, drawn at the widget's real size; three bands that
 * fill the height; round accent buttons, chips, a switch, a bar that knows
 * its width, a hero number that fits.
 */

/** the space inside a widget with [padding] on each side */
@Composable
fun inner(padding: Dp): Dp = (LocalSize.current.width - padding * 2).coerceAtLeast(8.dp)

/** dark or light text for a coloured fill */
fun onFill(fill: Color): Color = if (fill.luminance() > 0.42f) Color(0xFF1D1410) else Color(0xFFFFF8F2)

/**
 * The widget's background: [fill] (or [colours] across, for a light in its
 * own colours), opaque, rounded like One UI's widgets ([shape] round or pill
 * for the small actions). Content sits in a column with [padding].
 */
@Composable
fun Panel(
	fill: Color,
	onClick: Action? = null,
	colours: List<Color>? = null,
	shape: WShape = WShape.Rounded,
	padding: Dp = 14.dp,
	content: @Composable ColumnScope.() -> Unit,
) {
	val context = LocalContext.current
	val size = LocalSize.current
	val density = context.resources.displayMetrics.density
	val w = (size.width.value * density).toInt().coerceIn(8, 1600)
	val h = (size.height.value * density).toInt().coerceIn(8, 1600)
	val small = size.width < 100.dp || size.height < 100.dp
	val radius = (if (small) 22f else 26f) * density
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	val list = colours?.takeIf { it.size >= 2 }
	if (list != null) paint.shader = LinearGradient(0f, 0f, w.toFloat(), h * 0.4f, list.map { it.toArgb() }.toIntArray(), null, Shader.TileMode.CLAMP)
	else paint.color = (colours?.firstOrNull() ?: fill).toArgb()
	paint.alpha = (paint.alpha * Pics.widgetAlpha).toInt()
	val canvas = Canvas(bitmap)
	if (shape == WShape.Round || shape == WShape.Cookie) {
		// a 1×1 cell is taller than wide (One UI 5×6): the circle and the cookie stay round, centred
		val side = minOf(w, h).toFloat()
		canvas.translate((w - side) / 2f, (h - side) / 2f)
		canvas.drawPath(Pics.shapePath(shape, side, side, radius), paint)
	} else canvas.drawPath(Pics.shapePath(shape, w.toFloat(), h.toFloat(), radius), paint)
	Box(GlanceModifier.fillMaxSize().then(if (onClick != null) GlanceModifier.clickable(onClick) else GlanceModifier)) {
		Image(ImageProvider(bitmap), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
		Column(GlanceModifier.fillMaxSize().padding(padding), content = content)
	}
}

/** the empty space between bands */
@Composable
fun ColumnScope.Fill() = Spacer(GlanceModifier.defaultWeight())

/** a round (or squircle) button with an icon */
@Composable
fun RoundButton(icon: String, background: Color, foreground: Color, size: Dp = 42.dp, onClick: Action? = null, squircle: Boolean = false) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).then(if (onClick != null) GlanceModifier.clickable(onClick) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, if (squircle) WShape.Rounded else WShape.Round, size, background)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, foreground)
	}
}

/** the cookie of the one action of a 1×1 */
@Composable
fun CookieButton(icon: String, background: Color, foreground: Color, size: Dp, onClick: Action? = null) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).then(if (onClick != null) GlanceModifier.clickable(onClick) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Cookie, size, background)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.46f, foreground)
	}
}

/** a small rounded chip with text */
@Composable
fun Chip(text: String, background: Color, foreground: Color, onClick: Action? = null) {
	Box(
		GlanceModifier.height(26.dp).background(ColorProvider(background)).cornerRadius(13.dp).padding(horizontal = 10.dp)
			.then(if (onClick != null) GlanceModifier.clickable(onClick) else GlanceModifier),
		contentAlignment = Alignment.Center,
	) { WText(text, foreground, 12f, bold = true) }
}

/** an on/off switch (drawn: Glance has none that looks like the app's) */
@Composable
fun Switch(on: Boolean, track: Color, knob: Color) {
	val context = LocalContext.current
	val d = context.resources.displayMetrics.density
	val w = (40 * d).toInt()
	val h = (24 * d).toInt()
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	paint.color = track.toArgb()
	canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, paint)
	paint.color = knob.toArgb()
	val r = h / 2f - 3 * d
	canvas.drawCircle(if (on) w - h / 2f else h / 2f, h / 2f, r, paint)
	Image(ImageProvider(bitmap), null, GlanceModifier.size(40.dp, 24.dp))
}

/** a rounded bar [width] wide */
@Composable
fun Bar(fill: Float, width: Dp, color: Color, track: Color, height: Dp = 8.dp) {
	Image(ImageProvider(Pics.bar(LocalContext.current, fill, width, height, color, track)), null, GlanceModifier.size(width, height))
}

/** the hero number: as big as [size], smaller when it would not fit [width] */
@Composable
fun Hero(text: String, size: Float, color: Color, width: Dp, weight: Int = 760) {
	WNumber(text, Pics.fit(LocalContext.current, text, size, width, weight, 14f), color, weight = weight)
}

/** a small label line: icon and text */
@Composable
fun Head(text: String, color: Color, icon: String? = null, iconColor: Color = color) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		if (icon != null) {
			WGlyph(icon, 16.dp, iconColor)
			Spacer(GlanceModifier.width(6.dp))
		}
		WText(text, color, 12f, bold = true)
	}
}

/** text in the serif of a dictionary headword, as a picture */
@Composable
fun SerifWord(text: String, size: Float, color: Color, width: Dp) {
	val context = LocalContext.current
	val density = context.resources.displayMetrics.scaledDensity
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); this.color = color.toArgb() }
	val room = width.value * context.resources.displayMetrics.density
	var s = size
	while (s > 14f) {
		paint.textSize = s * density
		if (paint.measureText(text) <= room) break
		s -= 1f
	}
	paint.textSize = s * density
	val metrics = paint.fontMetrics
	val w = max(1, paint.measureText(text).toInt() + 2)
	val h = max(1, (metrics.descent - metrics.ascent).toInt())
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	Canvas(bitmap).drawText(text, 1f, -metrics.ascent, paint)
	val d = context.resources.displayMetrics.density
	Image(ImageProvider(bitmap), text, GlanceModifier.size((w / d).dp, (h / d).dp))
}

/** a 2×1 action: its icon over its name, centred (a button beside the name would not leave room for it) */
@Composable
fun ActionTile(icon: String, label: String, fill: Color, foreground: Color, onClick: Action?) {
	Panel(fill, onClick, padding = 8.dp) {
		Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 26.dp, foreground)
			Spacer(GlanceModifier.height(4.dp))
			WText(label, foreground, 13f, bold = true)
		}
	}
}

/** a 2×1 reading: a small label on top, the value under it */
@Composable
fun InfoLine(fill: Color, label: String, labelColor: Color, icon: String, iconColor: Color, onClick: Action?, value: @Composable () -> Unit) {
	Panel(fill, onClick, padding = 12.dp) {
		Head(label, labelColor, icon, iconColor)
		Fill()
		value()
	}
}
