package dev.pshell.remote.input

import dev.pshell.lib.ui.tr
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.remote.data.Remote
import kotlinx.serialization.json.JsonElement

/**
 * The PC's touchpad from this phone: opened on the PC (`touchpad open`, the
 * daemon's uinput devices exist while a phone uses them) and fed with the
 * daemon's binary frames through the base app (oneway binder calls, no
 * waiting). A daemon that says `relative` gets what [Gestures] read, one
 * frame per display frame ([Batcher]); an older one gets the raw fingers
 * and libinput reads them. Everything here runs on the main thread.
 */
class Pad(private val remote: Remote, private val density: Float, private val xdpi: Float, private val ydpi: Float) {
	enum class Mode { Waiting, Relative, Raw, Failed }

	/** the PC's virtual pad, for raw fingers */
	data class Geometry(val width: Int, val height: Int, val unitsPerMm: Int, val slots: Int)

	var mode by mutableStateOf(Mode.Waiting)
		private set
	var error by mutableStateOf("")
		private set
	var geometry: Geometry? = null
		private set

	private var pc = ""

	val batcher = Batcher(speed = SPEED / density, notchPx = NOTCH_DP * density) { send(it) }
	val gestures = Gestures(GestureConfig(slop = SLOP_DP * density, rawMulti = true)) { if (it is PadOut.Fingers) fingers(it) else batcher.take(it) }

	/** the pad on the phone, in px: raw fingers are placed on the PC's pad by it */
	var surfaceWidth = 0
	var surfaceHeight = 0
	private val slots = HashMap<Long, Int>()
	val air = AirMouse()

	private var pcName = ""
	private var opened = 0L

	/**
	 * A frame to the PC. The base app drops what it cannot deliver without a
	 * word (oneway), so what would be dropped is said on the pad instead.
	 */
	fun send(frame: ByteArray) {
		val problem = problem(remote.core.delivery(pc), pcName)
		if (problem == null && remote.core.sendBytes(pc, frame)) {
			if (error.isNotEmpty() && mode != Mode.Failed) error = ""
		} else error = problem ?: tr("netcore is not reachable")
	}

	/** The PC is not linked (yet): the pad waits and says so. */
	fun waiting(pc: String, name: String) {
		this.pc = pc
		pcName = name
		mode = Mode.Waiting
		error = if (pc.isEmpty()) "" else tr("%s is not connected", name)
	}

	suspend fun open(pc: String, name: String) {
		this.pc = pc
		pcName = name
		mode = Mode.Waiting
		error = ""
		try {
			val answer = remote.core.call(pc, "touchpad", "open")
			opened = SystemClock.uptimeMillis()
			val (next, size) = modeFor(answer)
			geometry = size
			mode = next
			error = if (next == Mode.Failed) tr("Unexpected answer from the PC") else problem(remote.core.delivery(pc), name).orEmpty()
		} catch (failure: LinkError) {
			mode = Mode.Failed
			error = remote.describe(failure)
		}
	}

	/**
	 * A finger came down: after a while without one the PC is asked to open
	 * its pad again (oneway, nobody waits). A link that came back, or a
	 * daemon restarted meanwhile, no longer knows this phone uses it and
	 * would ignore the frames.
	 */
	fun touched() {
		val now = SystemClock.uptimeMillis()
		if (mode != Mode.Relative && mode != Mode.Raw || now - opened < REOPEN_MS) return
		opened = now
		remote.core.send(pc, "touchpad", "open")
	}

	/**
	 * Two fingers and more ([Gestures]) as the PC's touchpad sees them: each
	 * finger keeps a slot of the virtual pad while it is down. What was
	 * gathered for the mouse goes first, so the order stays.
	 */
	fun fingers(out: PadOut.Fingers) {
		val pad = geometry ?: return
		val contacts = ArrayList<Frames.Contact>()
		for (change in out.changes) {
			val known = slots[change.id]
			if (change.down) {
				val slot = known ?: (0 until pad.slots).firstOrNull { it !in slots.values } ?: continue
				slots[change.id] = slot
				val (x, y) = raw(change.x, change.y, surfaceWidth, surfaceHeight)
				contacts += Frames.Contact(slot, true, x, y)
			} else if (known != null) {
				slots.remove(change.id)
				contacts += Frames.Contact(known, false, 0, 0)
			}
		}
		if (contacts.isEmpty()) return
		batcher.flush()
		send(Frames.contacts(contacts))
	}

	fun close() {
		gestures.cancel()
		slots.clear()
		batcher.flush()
		batcher.clear()
		if (pc.isNotEmpty()) remote.core.send(pc, "touchpad", "close")
		mode = Mode.Waiting
	}

	/** once a display frame: what was gathered goes out, a lone tap clicks when its window ran out */
	fun frame() {
		gestures.tick(SystemClock.uptimeMillis())
		batcher.flush()
	}

	fun button(index: Int, down: Boolean) = batcher.button(index, down)

	fun modifier(index: Int, down: Boolean) = send(Frames.modifier(index, down))

	// ── the air mouse ──────────────────────────────────────────────────────
	private var sensors: SensorManager? = null
	private var lastGyro = 0L
	private val listener = object : SensorEventListener {
		override fun onSensorChanged(event: SensorEvent) {
			val last = lastGyro
			lastGyro = event.timestamp
			if (last == 0L || mode != Mode.Relative) return
			val seconds = ((event.timestamp - last) / 1e9f).coerceIn(0f, 0.1f)
			val (dx, dy) = air.delta(event.values[0], event.values[1], event.values[2], seconds)
			batcher.moveCounts(dx, dy)
		}

		override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
	}

	fun hasGyro(context: Context) = (context.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

	fun airMouse(context: Context, on: Boolean) {
		if (on) {
			if (sensors != null) return
			val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
			val gyro = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return
			lastGyro = 0L
			manager.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
			sensors = manager
		} else {
			sensors?.unregisterListener(listener)
			sensors = null
		}
	}

	/** A raw finger at [x], [y] (px of the pad, [width]×[height]) in the PC's units, centred on its virtual pad. */
	fun raw(x: Float, y: Float, width: Int, height: Int): Pair<Int, Int> {
		val pad = geometry ?: return 0 to 0
		val perX = 25.4f / xdpi * pad.unitsPerMm
		val perY = 25.4f / ydpi * pad.unitsPerMm
		val offsetX = (pad.width - width * perX) / 2
		val offsetY = (pad.height - height * perY) / 2
		return (x * perX + offsetX).toInt().coerceIn(0, pad.width) to (y * perY + offsetY).toInt().coerceIn(0, pad.height)
	}

	companion object {
		/**
		 * What the PC's `touchpad open` answer means: `relative` – it takes 0x04
		 * and the phone reads the gestures; without it (a daemon before 0x04) the
		 * raw fingers for libinput, which need the virtual pad's size.
		 */
		fun modeFor(answer: JsonElement?): Pair<Mode, Geometry?> {
			val geometry = Geometry(answer["width"].long.toInt(), answer["height"].long.toInt(), answer["unitsPerMm"].long.toInt(), answer["slots"].long.toInt().coerceIn(1, 10))
			val sized = geometry.width > 0 && geometry.height > 0 && geometry.unitsPerMm > 0
			return when {
				answer["relative"].bool -> Mode.Relative to geometry.takeIf { sized }
				sized -> Mode.Raw to geometry
				else -> Mode.Failed to null
			}
		}

		/** what to say when frames cannot reach the PC, null when they can */
		fun problem(delivery: CoreConnection.Delivery, pc: String): String? = when (delivery) {
			CoreConnection.Delivery.Ok -> null
			CoreConnection.Delivery.OldCore -> tr("Update netcore to use the touchpad")
			CoreConnection.Delivery.NotLinked -> tr("%s is not connected", pc.ifEmpty { tr("The PC") })
			CoreConnection.Delivery.NoCore -> tr("netcore is not reachable")
		}

		/** a finger after this long re-opens the PC's pad ([touched]) */
		const val REOPEN_MS = 15_000L

		/** counts of the PC's mouse per dp of finger (libinput's acceleration comes on top) */
		const val SPEED = 2.2f
		/** finger travel of two fingers for one wheel notch */
		const val NOTCH_DP = 42f
		const val SLOP_DP = 7f
	}
}
