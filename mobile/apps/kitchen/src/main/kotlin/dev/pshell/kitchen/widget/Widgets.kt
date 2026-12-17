package dev.pshell.kitchen.widget

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.unit.ColorProvider
import dev.pshell.kitchen.App
import dev.pshell.kitchen.MainActivity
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
import java.time.LocalDate

private fun open(context: Context, target: String): Intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, target)
	.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** The list: tap a name to put it in the cart, + to add (docs/mockups/redesign/kitchen.html › Home screen). */
class ShopGlance : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.value, AppAccent.Kitchen)
			val left = app.repo.items.value.filter { !it.got }
			val openShop = actionStartActivity(open(context, "shop"))
			val add = actionStartActivity(open(context, "shop-add"))
			val size = WSize.current
			when {
				size == WSize.S11 || size == WSize.S12 -> WSurface(colors, WLook.Card, onClick = openShop, padding = 8.dp) {
					Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
						WGlyph("cart_outline", 24.dp, colors.accent)
						Spacer(GlanceModifier.height(4.dp))
						WText("${left.size}", colors.fg, 16f, bold = true)
					}
				}
				size.rows == 1 -> WSurface(colors, WLook.Card, onClick = openShop, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("cart_outline", 26.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Shop"), colors.fg, 14.5f, bold = true)
							WText(if (left.isEmpty()) tr("Nothing on the list") else left.take(3).joinToString(", ") { it.label }, colors.muted, 12f)
						}
						if (size.wide) Plus(colors, add)
					}
				}
				else -> WSurface(colors, WLook.Card, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.defaultWeight().clickable(openShop)) { WLabel(tr("Shop · %d", left.size), colors.muted, "cart_outline") }
						Plus(colors, add)
					}
					Spacer(GlanceModifier.height(6.dp))
					val rows = if (size.tall) 7 else 3
					val cols = if (size.wide) 2 else 1
					if (left.isEmpty()) WText(tr("Nothing on the list"), colors.muted, 13f)
					for (line in left.take(rows * cols).chunked(cols)) {
						Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
							for (i in line) {
								Box(
									GlanceModifier.defaultWeight().height(32.dp).padding(end = 6.dp).clickable(actionRunCallback<Got>(actionParametersOf(Got.item to i.id))),
								) {
									Box(GlanceModifier.fillMaxSize().background(ColorProvider(colors.track)).cornerRadius(11.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
										WText(i.label, colors.fg, 13f, bold = true)
									}
								}
							}
							if (line.size < cols) Spacer(GlanceModifier.defaultWeight())
						}
					}
					if (left.size > rows * cols) WText("+${left.size - rows * cols}", colors.muted, 12f)
				}
			}
		}
	}
}

@androidx.compose.runtime.Composable
private fun Plus(colors: WColors, action: androidx.glance.action.Action) {
	val context = LocalContext.current
	Box(GlanceModifier.size(34.dp).clickable(action), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, 34.dp, colors.accent)), null, GlanceModifier.size(34.dp))
		WGlyph("plus", 19.dp, colors.onAccent)
	}
}

/** Tonight's planned recipe and what is missing. */
class TonightGlance : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.value, AppAccent.Kitchen)
			val repo = app.repo
			val r = repo.plan.value[LocalDate.now()]?.let { repo.recipes.value[it] }
			val missing = r?.let { repo.missing(it).size } ?: 0
			WSurface(colors, WLook.Card, onClick = actionStartActivity(open(context, r?.id ?: "cook")), padding = 14.dp) {
				WLabel(tr("Tonight"), colors.muted, "pot_steam_outline")
				Spacer(GlanceModifier.defaultWeight())
				if (r == null) WText("–", colors.muted, 15f)
				else {
					WText(r.label, colors.fg, 16f, bold = true)
					WText(if (missing > 0) tr("%d missing", missing) else listOfNotNull(r.minutes.takeIf { it > 0 }?.let { tr("%d min", it) }, tr("all there")).joinToString(" · "), if (missing > 0) colors.accent else colors.muted, 12.5f)
				}
			}
		}
	}
}

class Got : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		app.repo.toggle(parameters[item] ?: return)
		ShopGlance().update(context, glanceId)
	}

	companion object {
		val item = ActionParameters.Key<String>("item")
	}
}

class ShopWidget : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ShopGlance()
}

class TonightWidget : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TonightGlance()
}
