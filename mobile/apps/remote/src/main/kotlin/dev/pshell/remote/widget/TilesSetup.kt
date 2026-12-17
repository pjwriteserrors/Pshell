package dev.pshell.remote.widget

import dev.pshell.lib.ui.tr
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Tiles

/** The command widget's four tiles, picked when it is placed (and again from the widget's settings). */
class TilesSetup : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		val app = application as App
		val widget = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
		setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
		val all = Tiles.BUILTIN + Tiles.STREAM + app.cache.commands()
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette) {
				val picked = remember { mutableStateListOf<String>().apply { addAll(app.remote.widgetTiles.value) } }
				Column(Modifier.fillMaxSize().background(Theme.colors.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
					Head(tr("Commands"))
					LazyColumn(Modifier.weight(1f)) {
						items(all, key = { it.id }) { tile ->
							val index = picked.indexOf(tile.id)
							ListRow(tile.icon, tile.label, onClick = {
								if (index >= 0) picked.remove(tile.id) else if (picked.size < 4) picked.add(tile.id)
							}) {
								if (index >= 0) Glyph("numeric_${index + 1}_circle", 22f, Theme.colors.primary)
							}
						}
					}
					Btn(tr("Done"), {
						app.remote.setWidgetTiles(picked.toList())
						Widgets.update(app)
						setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
						finish()
					}, Modifier.fillMaxWidth().padding(vertical = 12.dp).height(52.dp), enabled = picked.isNotEmpty())
				}
			}
		}
	}
}
