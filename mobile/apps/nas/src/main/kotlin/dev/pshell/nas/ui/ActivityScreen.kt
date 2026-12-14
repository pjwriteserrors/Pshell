package dev.pshell.nas.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Dot
import dev.pshell.lib.ui.DotState
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.nas.App
import dev.pshell.nas.data.Backup
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Kinds
import dev.pshell.nas.data.NasTask
import dev.pshell.nas.data.json
import dev.pshell.nas.work.CameraBackup
import dev.pshell.nas.work.Uploads
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Screen 6: uploads, the NAS's tasks, the backups of each device. */
@Composable
fun ActivityScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val jobs by app.uploads.jobs.collectAsState()
	val tasks by repo.tasks.collectAsState()
	val backups by repo.backups.collectAsState()
	val status by repo.status.collectAsState()
	val types by repo.types.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	val camera by CameraBackup.state.collectAsState()
	var settings by remember { mutableStateOf(false) }
	var tick by remember { mutableIntStateOf(0) }
	LaunchedEffect(Unit) {
		CameraBackup.schedule(app)
		while (true) {
			repo.refreshActivity()
			tick += 1
			delay(if (repo.tasks.value.any { it.open }) 3_000 else 20_000)
		}
	}
	val worker = status?.workerName.orEmpty()
	val now = System.currentTimeMillis() / 1000.0
	val shown = remember(tasks, tick) {
		tasks.filter { !it.auto && (it.open || (it.finished ?: it.created) > now - 86_400) }
			.sortedWith(compareBy<NasTask>({ !it.open }, { -(it.finished ?: it.created) })).take(8)
	}

	Body(onRefresh = { repo.refreshActivity() }) {
		TabHead("Activity")
		Text("Uploads", Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12f, 600))
		Card(tight = true) {
			for (job in jobs.sortedByDescending { it.created }) {
				val done = job.complete
				Row2(if (done) "image_multiple_outline" else "cloud_upload_outline", if (done) Theme.colors.green else Theme.colors.primary, Uploads.line(job),
					onLongClick = { Uploads.remove(app, job.id) },
					lines = {
						when {
							done -> Line2("Done · ${Format.clock(job.finished / 1000.0)}")
							job.error.isNotEmpty() && !job.paused -> Line2(job.error, Theme.colors.amber)
							else -> Prog(job.fraction, "${job.doneCount} / ${job.items.size}")
						}
					},
					end = { if (!done) EndIcon(if (job.paused) "play" else "pause") { Uploads.pause(app, job.id, !job.paused) } })
			}
			val on = CameraBackup.on(app)
			Row2("image_multiple_outline", if (on && camera.error.isEmpty()) Theme.colors.green else Theme.colors.muted, "Camera backup", onClick = { settings = true }, lines = {
				when {
					!on -> Line2("Off")
					camera.running -> Prog(if (camera.total > 0) camera.done.toFloat() / camera.total else 0f, "${camera.done} / ${camera.total}")
					camera.error == "permission" -> Line2("No access to the photos", Theme.colors.amber)
					camera.error.isNotEmpty() -> Line2(camera.error, Theme.colors.amber)
					camera.waiting > 0 -> Line2("${camera.waiting} waiting")
					camera.last > 0 -> Line2("Up to date · ${Format.ago(camera.last / 1000.0)}")
					else -> Line2("On")
				}
			})
		}
		if (shown.isNotEmpty()) {
			Label("Tasks")
			Card(tight = true) {
				for (task in shown) TaskRow(task, types, worker) { scope.launch { runCatching { app.nas.cancelTask(task.id) }; repo.refreshTasks() } }
			}
		}
		val phone = CameraBackup.on(app)
		if (backups.isNotEmpty() || phone) {
			Label("Backups")
			Card(tight = true) {
				for (backup in backups) {
					val pc = pcs.firstOrNull { it.name.equals(backup.host, ignoreCase = true) }
					BackupRow(backup, if (pc?.kind == "laptop") "laptop" else "monitor", pc?.linked == true) {
						scope.launch {
							try {
								app.core.call(pc!!.id, "nas", "backup", json(), timeoutSeconds = 20)
								repo.say("Backup started on ${pc.name}")
							} catch (error: LinkError) {
								repo.say(error.message ?: "PC not reachable")
							}
						}
					}
				}
				if (phone) {
					val name = Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: android.os.Build.MODEL
					Row2("cellphone", Theme.colors.fg, name, lines = {
						Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
							Dot(if (camera.error.isEmpty()) DotState.On else DotState.Warn)
							Text(listOf("Photos", if (camera.last > 0) Format.ago(camera.last / 1000.0) else "").filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f))
						}
					})
				}
			}
		}
	}

	if (settings) CameraSettings(app, shell) { settings = false }
}

private fun taskIcon(type: String) = when (type) {
	"upscale" -> "auto_fix"
	"faces" -> "face_man_outline"
	"describe" -> "robot_outline"
	"translate" -> "translate"
	"embed" -> "image_search_outline"
	"pdf" -> "file_pdf_box"
	"avscan", "vtscan" -> "shield_check_outline"
	"compress", "extract" -> "zip_box_outline"
	"transcode", "convert" -> "file_video_outline"
	"thumb", "preview", "image" -> "image_outline"
	else -> "progress_upload"
}

/** "Upscale · IMG_3982.jpg", "Faces · 212 new photos" */
fun taskTitle(task: NasTask, types: Map<String, String>): String {
	val label = types[task.type]?.takeIf { it.isNotEmpty() } ?: task.label.ifEmpty { task.type.replaceFirstChar { it.uppercase() } }
	val what = when (task.paths.size) {
		0 -> ""
		1 -> task.paths[0].substringAfterLast('/')
		else -> Format.things(task.paths.map { Kinds.of(it) }).let { if (task.type == "faces") it.replace(" ", " new ") else it }
	}
	return if (what.isEmpty()) label else "$label · $what"
}

@Composable
private fun TaskRow(task: NasTask, types: Map<String, String>, worker: String, onCancel: () -> Unit) {
	val where = if (task.where == "pi") "NAS" else worker.ifEmpty { "PC" }
	val done = task.state == "done"
	Row2(if (done) "progress_check" else taskIcon(task.type), when (task.state) { "done" -> Theme.colors.green; "failed" -> Theme.colors.red; else -> Theme.colors.blue }, taskTitle(task, types), lines = {
		when (task.state) {
			"running" -> {
				Line2(listOf(where, task.text).filter { it.isNotEmpty() }.joinToString(" · "))
				Prog(task.progress.toFloat(), Format.percent(task.progress), Theme.colors.blue)
			}
			"waiting_pc" -> Line2("Waiting for ${worker.ifEmpty { "the PC" }}")
			"queued" -> Line2("Queued")
			"done" -> Line2("Done · ${Format.clock(task.finished ?: task.created)}")
			"failed" -> Line2(task.error.ifEmpty { "Failed" }, Theme.colors.red)
			else -> Line2(task.state.replaceFirstChar { it.uppercase() })
		}
	}, end = { if (task.open && task.state != "running") EndIcon("close", onClick = onCancel) })
}

@Composable
private fun BackupRow(backup: Backup, icon: String, linked: Boolean, onNow: () -> Unit) {
	val fresh = backup.ok && backup.last > System.currentTimeMillis() / 1000.0 - 2 * 86_400
	Row2(icon, Theme.colors.fg, backup.host, lines = {
		Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Dot(if (fresh) DotState.On else DotState.Warn)
			val text = when {
				!backup.ok && backup.error.isNotEmpty() -> backup.error
				backup.last <= 0 -> "Never"
				fresh -> listOf(Format.dayTime(backup.last), if (backup.size > 0) Format.size(backup.size) else "").filter { it.isNotEmpty() }.joinToString(" · ")
				else -> Format.ago(backup.last)
			}
			Text(text, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		}
	}, end = { if (linked) Btn("Now", onNow, primary = false, height = 32.dp, size = 12.5f, padding = 12.dp) })
}

/** Camera backup: on, Wi-Fi only, while charging. */
@Composable
private fun CameraSettings(app: App, shell: Shell, onDismiss: () -> Unit) {
	var on by remember { mutableStateOf(CameraBackup.on(app)) }
	var wifi by remember { mutableStateOf(CameraBackup.wifiOnly(app)) }
	var charging by remember { mutableStateOf(CameraBackup.charging(app)) }
	Ask("Camera backup", "Done", onConfirm = onDismiss, onDismiss = onDismiss, dismiss = null) {
		Toggle("On", on) { value ->
			if (value) shell.ask(CameraBackup.permissions()) { granted ->
				on = granted
				CameraBackup.set(app, on = granted)
			} else {
				on = false
				CameraBackup.set(app, on = false)
			}
		}
		Toggle("Wi-Fi only", wifi) { wifi = it; CameraBackup.set(app, wifi = it) }
		Toggle("While charging", charging) { charging = it; CameraBackup.set(app, charging = it) }
	}
}

@Composable
fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
	Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Text(label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f))
		Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Theme.colors.primary, checkedThumbColor = Theme.colors.onPrimary))
	}
}
