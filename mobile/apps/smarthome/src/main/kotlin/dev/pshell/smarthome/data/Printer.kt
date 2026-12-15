package dev.pshell.smarthome.data

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

// The 3D printer: the shell's topic `printer` on the PC that has the plugin
// (core/phone/PrinterTopic.qml), its actions, and the camera, FLV the phone
// daemon passes through at /stream/printer, read through the base app.

/** an ACE slot, or the printer's own spool holder ([direct]) when there is no ACE */
data class PrinterSlot(val slot: Int, val index: Int, val type: String, val colour: Int, val percent: Int, val direct: Boolean = false) {
	val empty: Boolean get() = type.isEmpty()
}

data class PrinterFilament(val tool: Int, val colour: Int, val type: String, val grams: Double)

data class DryPreset(val label: String, val temp: Int, val minutes: Int)

data class PrinterJob(
	val id: String, val title: String, val added: Long, val printed: Long, val status: String, val rendering: Boolean, val sending: Boolean,
	val seconds: Double, val grams: Double, val layers: Int, val filaments: List<PrinterFilament>,
	/** tool → slot, the PC's suggestion */
	val suggested: Map<Int, Int>,
) {
	/** not printed yet */
	val fresh: Boolean get() = printed == 0L && status != "sent"
}

data class PrinterState(
	val configured: Boolean, val online: Boolean, val error: String, val name: String, val status: String, val printing: Boolean, val paused: Boolean,
	val progress: Double, val layer: Int, val layers: Int, val secondsLeft: Double, val title: String, val printingJob: String,
	val nozzle: Double, val nozzleTarget: Double, val bed: Double, val bedTarget: Double, val speed: Int, val light: Boolean, val camera: Boolean,
	val cameraUrl: String, val loaded: Int?, val humidity: Double, val drying: Boolean, val dryTarget: Double, val dryLeft: Double, val dryDuration: Double,
	val slots: List<PrinterSlot>, val dryPresets: List<DryPreset>, val jobs: List<PrinterJob>,
) {
	val newJobs: List<PrinterJob> get() = jobs.filter { it.fresh && it.id != printingJob }

	/** `Jobs` in the list: `1 new · hook_set`, the count, or nothing */
	val jobsLine: String
		get() = when {
			newJobs.size == 1 -> "1 new · ${newJobs[0].title}"
			newJobs.isNotEmpty() -> "${newJobs.size} new"
			jobs.isNotEmpty() -> "${jobs.size}"
			else -> "None"
		}

	val speedName: String get() = Printer.SPEEDS.firstOrNull { it.first == speed }?.second ?: "–"

	/** without an ACE the one slot is the printer's own spool: nothing to dry */
	val hasAce: Boolean
		get() = slots.none { it.direct }

	val dryLine: String
		get() = if (drying) "${dryTarget.roundToInt()}° · ${Printer.duration(dryLeft * 60)} left" else "Off"

	companion object {
		private fun colour(json: JsonElement?): Int {
			val c = json.list.map { (it.num ?: 0.0).roundToInt().coerceIn(0, 255) }
			if (c.size < 3) return 0xFF808080.toInt()
			return (0xFF shl 24) or (c[0] shl 16) or (c[1] shl 8) or c[2]
		}

		fun job(json: JsonElement?) = PrinterJob(
			json["id"].str, json["title"].str, json["added"].num?.toLong() ?: 0, json["printed"].num?.toLong() ?: 0, json["status"].str,
			json["rendering"].bool, json["sending"].bool, json["seconds"].num ?: 0.0, json["grams"].num ?: 0.0, json["layers"].num?.toInt() ?: 0,
			json["filaments"].list.map { PrinterFilament(it["tool"].num?.toInt() ?: 0, colour(it["color"]), it["type"].str, it["grams"].num ?: 0.0) },
			json["suggested"].list.mapNotNull { pick -> pick["tool"].num?.toInt()?.let { it to (pick["slot"].num?.toInt() ?: -1) } }.filter { it.second >= 0 }.toMap(),
		)

		fun of(json: JsonElement?): PrinterState? {
			if (json.isNull || json !is JsonObject) return null
			val ace = json["ace"]
			return PrinterState(
				json["configured"].bool, json["online"].bool, json["error"].str, json["name"].str, json["status"].str, json["printing"].bool,
				json["paused"].bool, json["progress"].num ?: 0.0, json["layer"].num?.toInt() ?: 0, json["layers"].num?.toInt() ?: 0,
				json["secondsLeft"].num ?: 0.0, json["printingTitle"].str, json["printingJob"].str,
				json["nozzle"].num ?: 0.0, json["nozzleTarget"].num ?: 0.0, json["bed"].num ?: 0.0, json["bedTarget"].num ?: 0.0,
				json["speed"].num?.toInt() ?: 0, json["light"].bool, json["camera"].bool, json["cameraUrl"].str,
				ace["loaded"].num?.toInt()?.takeIf { it >= 0 }, ace["humidity"].num ?: 0.0, ace["drying"].bool, ace["dryTarget"].num ?: 0.0,
				ace["dryLeft"].num ?: 0.0, ace["dryDuration"].num ?: 0.0,
				json["slots"].list.map {
					PrinterSlot(it["slot"].num?.toInt() ?: 0, it["index"].num?.toInt() ?: 0, it["type"].str, colour(it["color"]), it["percent"].num?.roundToInt() ?: 0, it["direct"].bool)
				},
				json["dryPresets"].list.map { DryPreset(it["label"].str, it["temp"].num?.toInt() ?: 0, it["minutes"].num?.toInt() ?: 0) },
				json["jobs"].list.map(::job),
			)
		}
	}
}

object Printer {
	val SPEEDS = listOf(1 to "Silent", 2 to "Standard", 3 to "Sport")

	fun duration(seconds: Double): String {
		val total = (seconds / 60).roundToInt().coerceAtLeast(0)
		val hours = total / 60
		return if (hours > 0) "$hours h ${(total % 60).toString().padStart(2, '0')}" else "$total min"
	}

	fun grams(value: Double): String = if (value >= 1000) String.format(java.util.Locale.ROOT, "%.2f kg", value / 1000) else "${value.roundToInt()} g"

	/** `Layer 88 / 140 · nozzle 220° · bed 60°` */
	fun detail(p: PrinterState): String = listOfNotNull(
		if (p.printing && p.layers > 0) "Layer ${p.layer} / ${p.layers}" else null,
		"nozzle ${p.nozzle.roundToInt()}°", "bed ${p.bed.roundToInt()}°",
	).joinToString(" · ")

	/** the slot of each filament: what was picked here, else the PC's suggestion */
	fun picks(job: PrinterJob, chosen: Map<Int, Int>): Map<Int, Int> = job.filaments.associate { it.tool to (chosen[it.tool] ?: job.suggested[it.tool] ?: -1) }

	/** every filament has a slot that holds something */
	fun ready(job: PrinterJob, picks: Map<Int, Int>, slots: List<PrinterSlot>): Boolean =
		job.filaments.isNotEmpty() && !(job.filaments.size > 1 && slots.any { it.direct }) && job.filaments.all { f -> slots.any { it.slot == picks[f.tool] && !it.empty } }

	/** `print {id, mapping: [{tool, slot}]}` */
	fun printArgs(job: PrinterJob, picks: Map<Int, Int>): JsonObject =
		jsonOf("id" to job.id, "mapping" to job.filaments.map { mapOf("tool" to it.tool, "slot" to (picks[it.tool] ?: -1)) })
}

/** the printer's topic on that PC, parsed; null while the PC is not linked */
fun Repo.printer(pc: String): Flow<PrinterState?> = core.topic(pc, "printer").map(PrinterState::of)

/**
 * The camera is on while somebody looks at it: the printer page and the full
 * screen hand over to each other without switching it off in between.
 */
object PrinterCamera {
	private var watchers = 0
	private var off: Job? = null

	fun watch(repo: Repo, pc: String) {
		watchers += 1
		if (off?.isActive == true) {
			off?.cancel()
			off = null
			return
		}
		off = null
		if (watchers == 1) repo.launch { repo.pcCall(pc, "printer", "camera", jsonOf("on" to true)) }
	}

	fun unwatch(repo: Repo, pc: String) {
		watchers = (watchers - 1).coerceAtLeast(0)
		if (watchers > 0) return
		off = repo.scope.launch {
			delay(2_000)
			runCatching { repo.core.call(pc, "printer", "camera", jsonOf("on" to false)) }
		}
	}
}

/**
 * The stream for ExoPlayer: the base app's pipe of `/stream/printer` as it
 * comes (no length, no seeking).
 */
@OptIn(UnstableApi::class)
class PipeDataSource(private val open: suspend () -> InputStream?) : BaseDataSource(true) {
	private var input: InputStream? = null
	private var uri: Uri? = null
	private var started = false

	override fun open(dataSpec: DataSpec): Long {
		uri = dataSpec.uri
		transferInitializing(dataSpec)
		input = runBlocking { open() } ?: throw IOException("The camera does not answer")
		started = true
		transferStarted(dataSpec)
		return C.LENGTH_UNSET.toLong()
	}

	override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
		if (length == 0) return 0
		val read = (input ?: throw IOException("closed")).read(buffer, offset, length)
		if (read < 0) return C.RESULT_END_OF_INPUT
		bytesTransferred(read)
		return read
	}

	override fun getUri(): Uri? = uri

	override fun close() {
		val stream = input
		input = null
		uri = null
		try {
			stream?.close()
		} finally {
			if (started) {
				started = false
				transferEnded()
			}
		}
	}
}
