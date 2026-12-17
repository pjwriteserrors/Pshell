package dev.pshell.calendar.quick

import dev.pshell.lib.ui.tr
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Levels
import dev.pshell.calendar.data.Quick
import dev.pshell.calendar.data.Reminder
import dev.pshell.calendar.data.Repo
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Times
import dev.pshell.calendar.ui.LevelRow
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

/**
 * The quick reminder widget's sheet (docs/mockups/calendar-quick-reminder.html):
 * a small sheet over the home screen with the keyboard up, the calendar app
 * stays closed. The line goes through core's parser as on Today, but always
 * becomes a reminder; Add closes it to a bar with Undo for a few seconds.
 */
class QuickActivity : ComponentActivity() {
	private val app get() = application as App

	/** the line, also what speech gave */
	private val line = MutableStateFlow(TextFieldValue(""))
	private val listening = MutableStateFlow(false)

	private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		listening.value = false
		val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
		if (said.isNotEmpty()) line.value = TextFieldValue(said, TextRange(said.length))
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		if (savedInstanceState == null && intent.wantsVoice) listen()
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Calendar) { Sheet() }
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		if (intent.wantsVoice) listen()
	}

	private val Intent.wantsVoice get() = getBooleanExtra(EXTRA_VOICE, false)

	/** the system's speech recognition, in the phone's language, German and English allowed */
	private fun listen() {
		val language = Locale.getDefault().toLanguageTag()
		val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
			.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
			.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
			.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
		if (Build.VERSION.SDK_INT >= 33) {
			ask.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
				.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, arrayListOf("de-DE", "en-US"))
		}
		try {
			listening.value = true
			speech.launch(ask)
		} catch (error: ActivityNotFoundException) {
			listening.value = false
			app.say(tr("No speech recognition on this phone"))
		}
	}

	/** after Add: only the bar at the bottom, the home screen takes the touches around it */
	private fun shrink() {
		window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
		window.setGravity(Gravity.BOTTOM)
		window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
		window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
	}

	private fun pickTime(done: (LocalDateTime) -> Unit) {
		val now = LocalDateTime.now().plusHours(1)
		TimePickerDialog(this, { _, hour, minute -> done(Quick.next(LocalTime.of(hour, minute))) }, now.hour, 0, DateFormat.is24HourFormat(this)).show()
	}

	@Composable
	private fun Sheet() {
		val repo = app.repo
		val scope = rememberCoroutineScope()
		val value by line.collectAsState()
		val hearing by listening.collectAsState()
		var preview by remember { mutableStateOf<Quick.Preview>(Quick.Preview.Empty) }
		var picked by remember { mutableStateOf<Quick.Pick?>(null) }
		var pickedAt by remember { mutableStateOf<LocalDateTime?>(null) }
		var level by remember { mutableStateOf<String?>(null) }
		var busy by remember { mutableStateOf(false) }
		var added by remember { mutableStateOf<Repo.QuickAdded?>(null) }
		val keyboard = LocalSoftwareKeyboardController.current
		val focus = remember { FocusRequester() }
		val text = value.text

		// the preview, 350 ms after the last key
		LaunchedEffect(text) {
			if (text.isBlank()) {
				preview = Quick.Preview.Empty
				return@LaunchedEffect
			}
			delay(350)
			preview = repo.quickPreview(text)
		}
		LaunchedEffect(Unit) {
			if (!intent.wantsVoice) {
				focus.requestFocus()
				keyboard?.show()
			}
		}
		// after Add: Undo for a few seconds, then gone
		LaunchedEffect(added) {
			if (added == null) return@LaunchedEffect
			delay(3500)
			finish()
		}

		val found = (preview as? Quick.Preview.Found)?.parsed
		val noTime = preview is Quick.Preview.NoTime || preview is Quick.Preview.Offline
		val shownLevel = level ?: found?.level?.ifEmpty { null } ?: Quick.level(text) ?: "normal"
		val canAdd = text.isNotBlank() && !busy && preview !is Quick.Preview.NoTitle &&
			(preview !is Quick.Preview.NoTime || pickedAt != null) && preview != Quick.Preview.Empty
		val add: () -> Unit = add@{
			if (!canAdd) return@add
			busy = true
			scope.launch {
				val made = repo.quickReminder(text, if (noTime) pickedAt else null, level)
				busy = false
				if (made == null) {
					repo.message.value?.let { app.say(it) }
					repo.message.value = null
					return@launch
				}
				keyboard?.hide()
				shrink()
				added = made
			}
		}

		added?.let { made ->
			Done(made) {
				scope.launch {
					repo.undoQuick(made)
					finish()
				}
			}
			return
		}

		Box(
			Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null) { finish() }.imePadding().navigationBarsPadding(),
			contentAlignment = Alignment.BottomCenter,
		) {
			// .qsheet
			Column(
				Modifier.padding(10.dp).fillMaxWidth().shadow(20.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface)
					.clickable(remember { MutableInteractionSource() }, null) {}.padding(14.dp),
			) {
				// .in
				Row(
					Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(start = 12.dp, end = 6.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
						val style = Theme.text(15f)
						if (text.isEmpty()) Text(if (hearing) tr("Listening…") else tr("Remind me…"), color = Theme.colors.muted, style = style)
						BasicTextField(
							value, { line.value = it; if (it.text != text) { picked = null; pickedAt = null } },
							Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, textStyle = style.copy(color = Theme.colors.fg),
							cursorBrush = SolidColor(Theme.colors.primary),
							keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
							keyboardActions = KeyboardActions(onDone = { add() }),
						)
					}
					Box(
						Modifier.size(38.dp).clip(CircleShape).background(Theme.colors.primarySoft).clickable { listen() },
						contentAlignment = Alignment.Center,
					) { Glyph("microphone", 19f, Theme.colors.primary) }
				}
				// .parsed
				when (val shown = preview) {
					is Quick.Preview.Found -> Parsed(
						if (shown.parsed.trigger.isNotEmpty() && shown.parsed.trigger != "time") "home_outline" else "bell_outline", shown.parsed.title,
						if (shown.parsed.trigger.isNotEmpty() && shown.parsed.trigger != "time") Reminder.triggerText(shown.parsed.trigger)
						else shown.parsed.at?.let { Say.dayTime(Times.ofEpoch(it), shown.parsed.allDay).replaceFirstChar { c -> c.uppercase() } }.orEmpty(),
					)
					is Quick.Preview.NoTime -> pickedAt?.let { Parsed("bell_outline", shown.title, Say.dayTime(it, false).replaceFirstChar { c -> c.uppercase() }) }
					Quick.Preview.Offline -> Parsed("cloud_upload_outline", Quick.title(text), listOfNotNull(pickedAt?.let { Say.dayTime(it, false).replaceFirstChar { c -> c.uppercase() } }, tr("Sent when online")).joinToString(" · "))
					else -> {}
				}
				// .chips3
				if (noTime) {
					Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						for (pick in Quick.Pick.entries) {
							val on = picked == pick
							Text(
								pick.label,
								Modifier.clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable {
									if (pick == Quick.Pick.Other) pickTime { picked = pick; pickedAt = it }
									else { picked = pick; pickedAt = Quick.at(pick) }
								}.padding(horizontal = 11.dp, vertical = 7.dp),
								color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1, softWrap = false,
							)
						}
					}
				}
				// .lv
				LevelRow(shownLevel, Modifier.padding(top = 10.dp)) { level = it }
				// .act
				Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
					Btn(tr("Cancel"), { finish() }, primary = false, height = 42.dp)
					Btn(tr("Add"), { add() }, height = 42.dp, enabled = canAdd)
				}
			}
		}
	}

	@Composable
	private fun Parsed(icon: String, title: String, line: String) {
		Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			Glyph(icon, 20f, Theme.colors.primary)
			Spacer(Modifier.width(10.dp))
			Column {
				Text(title, color = Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (line.isNotEmpty()) Text(line, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}

	/** `.done-toast`: what was added, Undo */
	@Composable
	private fun Done(made: Repo.QuickAdded, undo: () -> Unit) {
		Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 96.dp), contentAlignment = Alignment.Center) {
			Row(
				Modifier.clip(RoundedCornerShape(14.dp)).background(Theme.colors.fg).padding(start = 16.dp, end = 6.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Glyph("check", 17f, Theme.colors.bg)
				Spacer(Modifier.width(8.dp))
				Text(listOf(made.shown, made.title).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.weight(1f, fill = false).padding(vertical = 10.dp),
					color = Theme.colors.bg, style = Theme.text(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(tr("Undo"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { undo() }.padding(horizontal = 10.dp, vertical = 10.dp),
					color = androidx.compose.ui.graphics.lerp(Theme.colors.primary, Theme.colors.bg, 0.35f), style = Theme.text(13.5f, 700))
			}
		}
	}

	companion object {
		const val EXTRA_VOICE = "voice"

		/** the widget's line (and with [voice] its mic) */
		fun intent(context: Context, voice: Boolean): Intent =
			Intent(context, QuickActivity::class.java).setData(Uri.parse("pshell-calendar://quick" + if (voice) "/voice" else ""))
				.putExtra(EXTRA_VOICE, voice)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
	}
}
