package dev.pshell.remote.widget

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WNumber
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText

/*
 * The widget parts of style v2 (docs/mockups/redesign, the widget pages):
 * opaque surfaces, one-row sizes as icon · two lines · action, taller
 * sizes as label on top · hero in the middle · actions at the bottom,
 * filling the whole height. 1×1 is a square the cell's width (a One UI
 * cell is taller than wide), so circles stay round.
 */

private fun tap(action: Action?) = if (action != null) GlanceModifier.clickable(action) else GlanceModifier

/**
 * The widget's content, itself clickable with [action] as well: a tap on the
 * text or the picture of a [WSurface] reaches the action on every launcher,
 * not only one on the surface's bare background. Keys inside keep their own.
 */
@Composable
internal fun Tapped(action: Action?, content: @Composable androidx.glance.layout.ColumnScope.() -> Unit) {
	androidx.glance.layout.Column(GlanceModifier.fillMaxSize().then(tap(action)), content = content)
}

/** 1×1: [shape] filled with [fill] (or [art]) as a square, centred in the cell */
@Composable
internal fun Single(fill: Color, shape: WShape, onClick: Action?, art: Bitmap? = null, content: @Composable () -> Unit) {
	val context = LocalContext.current
	val size = LocalSize.current
	val side = if (size.width < size.height) size.width else size.height
	Box(GlanceModifier.fillMaxSize().then(tap(onClick)), contentAlignment = Alignment.Center) {
		Box(GlanceModifier.size(side).then(tap(onClick)), contentAlignment = Alignment.Center) {
			Image(ImageProvider(Pics.surface(context, DpSize(side, side), fill, shape, art, false, fill, Pics.widgetAlpha)), null, GlanceModifier.size(side), contentScale = ContentScale.FillBounds)
			content()
		}
	}
}

/** `.tile`: an icon on its colour, softly */
@Composable
internal fun Tile(icon: String, color: Color, size: Dp = 44.dp) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Rounded, size, color.copy(alpha = 0.2f))), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.52f, color)
	}
}

/** `.key`: an action, filled */
@Composable
internal fun Key(icon: String, fill: Color, fg: Color, action: Action?, size: Dp = 44.dp, round: Boolean = false) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).then(tap(action)), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, if (round) WShape.Round else WShape.Rounded, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, fg)
	}
}

/** `.key.wide`: an action with its word */
@Composable
internal fun WideKey(icon: String, label: String, fill: Color, fg: Color, action: Action?, height: Dp = 40.dp) {
	val context = LocalContext.current
	val width = (34 + label.length * 8).dp
	Box(GlanceModifier.size(width, height).then(tap(action)), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.surface(context, DpSize(width, height), fill, WShape.Rounded, null, false, fill)), null, GlanceModifier.size(width, height), contentScale = ContentScale.FillBounds)
		Row(verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 18.dp, fg)
			Spacer(GlanceModifier.width(6.dp))
			WText(label, fg, 13.5f, bold = true)
		}
	}
}

/** one-row sizes: [lead] · title over sub · [end] */
@Composable
internal fun Line(
	colors: WColors, look: WLook, onClick: Action?, title: String, sub: String? = null, subColor: Color? = null,
	art: Bitmap? = null, lead: (@Composable () -> Unit)? = null, end: (@Composable RowScope.() -> Unit)? = null,
) {
	WSurface(colors, look, WShape.Rounded, art, onClick, 10.dp) {
		Tapped(onClick) { Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
			if (lead != null) {
				lead()
				Spacer(GlanceModifier.width(12.dp))
			} else Spacer(GlanceModifier.width(6.dp))
			Column(GlanceModifier.defaultWeight()) {
				WText(title, colors.content(look), 15f, bold = true)
				if (sub != null) WText(sub, subColor ?: colors.secondary(look), 12f, bold = subColor != null)
			}
			if (end != null) {
				Spacer(GlanceModifier.width(8.dp))
				end()
			}
		} }
	}
}

/** a small label row on top: icon and word, something on the right */
@Composable
internal fun Head(icon: String?, label: String, color: Color, right: (@Composable RowScope.() -> Unit)? = null) {
	Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		if (icon != null) {
			WGlyph(icon, 15.dp, color)
			Spacer(GlanceModifier.width(6.dp))
		}
		WText(label, color, 12f, bold = true, modifier = GlanceModifier.defaultWeight())
		if (right != null) right()
	}
}

/** the hero value: as big as [size] while it fits the widget's width */
@Composable
internal fun Hero(text: String, size: Float, color: Color, padding: Dp = 14.dp, share: Float = 1f) {
	val context = LocalContext.current
	val room = (LocalSize.current.width - padding * 2) * share
	WNumber(text, Pics.fit(context, text, size, room), color)
}

/** the space between the bands */
@Composable
internal fun ColumnScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
internal fun Gap(height: Dp) = Spacer(GlanceModifier.height(height))

@Composable
internal fun HGap(width: Dp) = Spacer(GlanceModifier.width(width))

/** value over its label (`.vals`) */
@Composable
internal fun Value(value: String, label: String, color: Color, muted: Color, size: Float = 20f, modifier: GlanceModifier = GlanceModifier) {
	Column(modifier) {
		WNumber(value, size, color)
		WText(label, muted, 11f)
	}
}

/** a progress bar as wide as the space it gets */
@Composable
internal fun Bar(fill: Float, color: Color, track: Color, width: Dp, height: Dp = 6.dp, modifier: GlanceModifier = GlanceModifier) {
	val context = LocalContext.current
	Image(ImageProvider(Pics.bar(context, fill, width, height, color, track)), null, modifier.height(height), contentScale = ContentScale.FillBounds)
}
