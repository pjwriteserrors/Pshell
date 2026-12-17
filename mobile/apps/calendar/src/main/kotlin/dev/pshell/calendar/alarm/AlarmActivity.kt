package dev.pshell.calendar.alarm

import dev.pshell.lib.ui.tr
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Text as Texts
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import java.time.LocalDateTime

/** A reminder over everything, also over the lock screen (docs/mockups/reminder-alarm.html): Done or a snooze close it. */
class AlarmActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setShowWhenLocked(true)
		setTurnScreenOn(true)
		enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
		val app = application as App
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Calendar) { Alert() }
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		recreate()
	}

	/** Gone, or on to the next one that waits for the whole screen. */
	private fun close() {
		val next = Alarms.nextFullscreen()
		if (next == null) return finish()
		intent = Notices.alertIntent(this, next.id, next.occurrence)
		recreate()
	}

	@Composable
	private fun Alert() {
		val id = intent.getStringExtra("id").orEmpty()
		val occurrence = intent.getLongExtra("occurrence", 0)
		val entries by Alarms.entries.collectAsState()
		val showing by Alarms.showing.collectAsState()
		val reminder = entries.firstOrNull { it.id == id }
		val wasShown = remember { showing.containsKey(id) }
		// acknowledged or snoozed elsewhere
		LaunchedEffect(showing) { if (wasShown && !showing.containsKey(id)) close() }
		val alarm = (showing[id]?.level ?: reminder?.level) == "fullscreen"
		val colors = Theme.colors
		Box(Modifier.fillMaxSize().background(colors.bg).padding(WindowInsets.safeDrawing.asPaddingValues()).padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 26.dp)) {
			Text(Texts.time(LocalDateTime.now()), Modifier.align(Alignment.TopCenter), color = colors.muted, style = Theme.text(15f))
			Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(bottom = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				val ring = if (alarm) colors.red else colors.primary
				Box(Modifier.size(156.dp).clip(CircleShape).background(ring.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
					Box(Modifier.size(124.dp).clip(CircleShape).background(ring.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
						Box(Modifier.size(96.dp).clip(CircleShape).background(ring), contentAlignment = Alignment.Center) {
							Glyph(if (alarm) "alarm" else "bell_ring_outline", 48f, colors.bg)
						}
					}
				}
				Text(
					reminder?.title ?: tr("Reminder"), Modifier.padding(top = 4.dp), color = colors.fg,
					style = Theme.text(30f, 700, (-0.6).sp), textAlign = TextAlign.Center, maxLines = 4,
				)
				if (occurrence > 0 && (reminder == null || reminder.trigger == "time")) {
					Text(Notices.whenText(occurrence, reminder?.allDay == true), Modifier.padding(top = 8.dp), color = colors.muted, style = Theme.text(16f), textAlign = TextAlign.Center)
				}
				if (!reminder?.note.isNullOrEmpty()) {
					Text(
						reminder.note, Modifier.padding(top = 14.dp).widthIn(max = 300.dp), color = colors.muted,
						style = Theme.text(14f), textAlign = TextAlign.Center, maxLines = 8,
					)
				}
			}
			Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
				for (pair in Snooze.entries.chunked(2)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					for (snooze in pair) Btn(snooze.label, {
						Alarms.snooze(id, snooze)
						close()
					}, Modifier.weight(1f), primary = false, icon = if (snooze == Snooze.Pc) "monitor" else "alarm_snooze", height = 52.dp)
				}
				Btn(tr("Done"), {
					Alarms.ack(id, occurrence.takeIf { it > 0 })
					close()
				}, Modifier.fillMaxWidth().padding(top = 2.dp), icon = "check", height = 64.dp, size = 17f)
			}
		}
	}
}
