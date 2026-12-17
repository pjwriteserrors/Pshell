package dev.pshell.rhymes

import dev.pshell.lib.ui.tr
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme

/** A line into the ideas: shared from another app, typed or said on the widget. */
class IdeaActivity : ComponentActivity() {
	private val app get() = application as App
	private var text by mutableStateOf("")
	private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
		if (said.isNotBlank()) text = if (text.isBlank()) said else "$text $said"
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		if (intent?.action == Intent.ACTION_SEND) text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
		if (intent?.getBooleanExtra(EXTRA_VOICE, false) == true && savedInstanceState == null) listen()
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Rhymes) {
				Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { finish() }, contentAlignment = Alignment.BottomCenter) {
					Column(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(Theme.colors.surface)
							.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().imePadding().padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 18.dp),
						verticalArrangement = Arrangement.spacedBy(14.dp),
					) {
						Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.line))
						Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
							Glyph("lightbulb_outline", 20f, Theme.colors.amber)
							val focus = remember { FocusRequester() }
							Box(Modifier.weight(1f)) {
								if (text.isEmpty()) Text(tr("Idea…"), color = Theme.colors.muted, style = Theme.text(15f))
								BasicTextField(
									text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), textStyle = Theme.text(15f).copy(color = Theme.colors.fg),
									cursorBrush = SolidColor(Theme.colors.primary),
									keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
									keyboardActions = KeyboardActions(onDone = { add() }),
								)
							}
							Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { listen() }.padding(6.dp)) { Glyph("microphone_outline", 20f, Theme.colors.muted) }
							LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
						}
						Btn(tr("Add"), { add() }, Modifier.fillMaxWidth(), enabled = text.isNotBlank())
					}
				}
			}
		}
	}

	private fun listen() {
		runCatching {
			voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US"))
		}
	}

	private fun add() {
		if (text.isBlank()) return
		app.repo.addIdea(text)
		finish()
	}

	companion object {
		const val EXTRA_VOICE = "voice"
	}
}
