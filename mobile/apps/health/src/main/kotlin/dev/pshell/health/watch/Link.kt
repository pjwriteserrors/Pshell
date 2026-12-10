package dev.pshell.health.watch

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.pshell.zepp.Catalog
import dev.pshell.zepp.Buzz
import dev.pshell.zepp.Chunked
import dev.pshell.zepp.Fetcher
import dev.pshell.zepp.HealthStore
import dev.pshell.zepp.HeartRate
import dev.pshell.zepp.WatchState
import dev.pshell.zepp.Zepp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.UUID

/**
 * The phone's Zepp OS link to the watch: a GATT client on the watch the phone
 * is bonded with. This app owns it (the old app steps aside once this one is
 * installed): held by the service while "Keep connected" is on, else opened by
 * the Watch screens and closed a moment after the last one goes.
 */
@SuppressLint("MissingPermission")
object Link {
	private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
	private val main = Handler(Looper.getMainLooper())
	private val state = MutableStateFlow(WatchState())
	val flow: StateFlow<WatchState> = state
	private var catalog: Catalog? = null
	private var gatt: GattHolder? = null
	val zepp: Zepp? get() = gatt?.zepp?.takeIf { state.value.link == "ready" }
	private var store: HealthStore? = null

	/** after each fetch: the days, nights and workouts built again */
	var built: (List<JSONObject>, List<JSONObject>, List<JSONObject>) -> Unit = { _, _, _ -> }

	/** the link is up (again): the service sets up what the phone does for the watch */
	var ready: (Zepp) -> Unit = {}

	fun catalog(context: Context): Catalog = catalog ?: Catalog(JSONObject(context.assets.open("zepp.json").bufferedReader().readText())).also { catalog = it }

	fun store(context: Context): HealthStore = store ?: HealthStore(java.io.File(context.filesDir, "watch-health.json")).also { store = it }

	/** The bonded watches: Huami's names. */
	fun bonded(context: Context): List<BluetoothDevice> {
		val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
		return runCatching {
			adapter.bondedDevices.filter { d -> listOf("Active", "Amazfit", "Balance", "Bip", "GTR", "GTS", "T-Rex", "Cheetah", "Helio").any { (d.name ?: "").startsWith(it) } }
		}.getOrDefault(emptyList())
	}

	var keep = false
		private set

	fun open(context: Context, address: String, key: ByteArray?, keep: Boolean = this.keep) {
		shut()
		this.keep = keep
		val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
		val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
		gatt = GattHolder(context.applicationContext, device, key, catalog(context), keep)
	}

	/** From the service: connect and stay connected while [on]. */
	fun keep(context: Context, on: Boolean, address: String, key: ByteArray?) {
		if (!on) {
			keep = false
			if (holders <= 0) shut()
			return
		}
		if (keep && gatt != null) return
		if (address.isEmpty()) return
		open(context, address, key, keep = true)
	}

	val connected: Boolean get() = gatt != null

	fun fetchNow() = gatt?.fetch(force = true)

	// the screens that use the link: it closes a moment after the last one goes
	private var holders = 0

	fun hold() {
		holders++
	}

	fun release() {
		holders--
		main.postDelayed({ if (holders <= 0 && !keep) shut() }, 1500)
	}

	fun close() {
		if (keep) return
		shut()
	}

	private fun shut() {
		gatt?.close()
		bpm.value = null
		gatt = null
		state.value = state.value.copy(link = "idle")
	}

	// ── live heart rate, for training sessions ────────────────────────────
	private val bpm = MutableStateFlow<Int?>(null)

	/** The watch's heart rate now while [liveHeartRate] is on; null when off or older than 5 s. */
	val heartRate: StateFlow<Int?> = bpm
	private var liveUsers = 0

	/**
	 * Counted: each `true` needs its `false`. While any is on the watch measures
	 * continuously; it stops when the link drops and starts again when it is back.
	 */
	fun liveHeartRate(on: Boolean) {
		val was = liveUsers > 0
		liveUsers = if (on) liveUsers + 1 else maxOf(0, liveUsers - 1)
		if (was != liveUsers > 0) gatt?.live(liveUsers > 0)
	}

	/** A short vibration on the watch. */
	fun buzz(kind: Buzz.Kind) {
		zepp?.buzz(kind)
	}

	/** whether a fetch may run (the setting); set by the app */
	var fetchAllowed: () -> Boolean = { true }

	private class GattHolder(private val context: Context, device: BluetoothDevice, private val key: ByteArray?, catalog: Catalog, private val stay: Boolean) : BluetoothGattCallback() {
		// one GATT operation at a time, as Android wants
		private val ops = ArrayDeque<() -> Boolean>()
		private var busy = false
		private var chars = mapOf<String, BluetoothGattCharacteristic>()
		val zepp = Zepp(catalog, { uuid, data -> main.post { queueWrite(uuid, data) } }) { s -> state.value = s }
		// with autoConnect Android comes back to the watch whenever it is in reach
		private val gatt: BluetoothGatt = device.connectGatt(context, stay, this, BluetoothDevice.TRANSPORT_LE)
		private var closed = false
		// some phones report the MTU twice: one discovery and one handshake per connection
		private var discovering = false
		private val dates = HashSet<String>()
		private val fetcher = Fetcher({ zepp.sendFetch(it) }, { kind, samples -> dates += store(context).add(kind, samples) },
			{ kind, since -> store(context).noData(kind, since) }, { kind, until -> store(context).reached(kind, until) },
			{ android.util.Log.i("pshell-fetch", it) }) { fetched() }
		private var liveOn = false
		private var bpmAt = 0L
		private val keepAlive = object : Runnable {
			override fun run() {
				if (!liveOn || state.value.link != "ready") return
				zepp.realtimeHr(HeartRate.CONTINUE)
				if (bpm.value != null && System.currentTimeMillis() - bpmAt > HeartRate.STALE_MS) bpm.value = null
				main.postDelayed(this, HeartRate.KEEP_ALIVE_MS)
			}
		}
		private val every = object : Runnable {
			override fun run() {
				fetch()
				main.postDelayed(this, 30 * 60_000L)
			}
		}

		init {
			zepp.named(device.name ?: "Watch")
			zepp.linkState("connecting")
			zepp.events.fetchControl = { fetcher.onControl(it) }
			zepp.events.ready = {
				ready(zepp)
				if (liveUsers > 0) live(true)
				main.removeCallbacks(every)
				main.postDelayed(every, 5_000)
			}
		}

		/** Starts or stops the live heart rate; started again by [ZeppEvents.ready] after a reconnect. */
		fun live(on: Boolean) {
			main.removeCallbacks(keepAlive)
			if (!on) {
				bpm.value = null
				if (liveOn && state.value.link == "ready") {
					zepp.realtimeHr(HeartRate.STOP)
					if (HeartRate.MEASUREMENT in chars) subscribe(HeartRate.MEASUREMENT, false)
				}
				liveOn = false
				return
			}
			liveOn = true
			if (state.value.link != "ready") return
			if (HeartRate.MEASUREMENT in chars) subscribe(HeartRate.MEASUREMENT)
			zepp.realtimeHr(HeartRate.START)
			main.postDelayed(keepAlive, HeartRate.KEEP_ALIVE_MS)
		}

		fun close() {
			closed = true
			main.removeCallbacks(every)
			main.removeCallbacks(keepAlive)
			fetcher.cancel()
			runCatching { gatt.disconnect(); gatt.close() }
		}

		fun fetch(force: Boolean = false) {
			if (state.value.link != "ready" || fetcher.busy || !zepp.supports(Fetcher.ENDPOINT)) return
			if (!force && !fetchAllowed()) return
			dates.clear()
			// nights cleaned on load go out again, rebuilt
			dates += store(context).stale
			zepp.fetching(true)
			zepp.askSteps()
			subscribe(Fetcher.DATA)
			queue { main.postDelayed({ fetcher.start(store(context).since) }, 300); false }
		}

		private fun fetched() {
			val store = store(context)
			val (days, nights, workouts) = store.build(dates)
			store.stale.clear()
			// today's live numbers: distance and calories come only from there
			val today = store.today()
			store.days[today]?.let { day ->
				state.value.distance?.let { day.put("distance", it) }
				state.value.calories?.let { day.put("calories", it) }
			}
			store.save()
			zepp.fetching(false)
			built(days, nights, workouts)
		}

		private fun next() {
			while (!busy && ops.isNotEmpty()) busy = ops.poll()!!.invoke()
		}

		fun queue(op: () -> Boolean) {
			ops.add(op)
			next()
		}

		private fun done() = main.post { busy = false; next() }

		fun queueWrite(uuid: String, data: ByteArray) = queue {
			val c = chars[uuid] ?: return@queue false
			if (android.os.Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothGatt.GATT_SUCCESS
			else @Suppress("DEPRECATION") run {
				c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
				c.value = data
				gatt.writeCharacteristic(c)
			}
		}

		fun subscribe(uuid: String, on: Boolean = true) = queue {
			val c = chars[uuid] ?: return@queue false
			gatt.setCharacteristicNotification(c, on)
			val d = c.getDescriptor(CCCD) ?: return@queue false
			val value = if (on) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
			if (android.os.Build.VERSION.SDK_INT >= 33) gatt.writeDescriptor(d, value) == BluetoothGatt.GATT_SUCCESS
			else @Suppress("DEPRECATION") run {
				d.value = value
				gatt.writeDescriptor(d)
			}
		}

		override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
			main.post {
				if (newState == BluetoothProfile.STATE_CONNECTED) {
					discovering = false
					zepp.linkState("gatt")
					g.requestMtu(247)
				} else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
					zepp.gone()
					main.removeCallbacks(every)
					main.removeCallbacks(keepAlive)
					bpm.value = null
					if (fetcher.busy) {
						fetcher.cancel()
						zepp.fetching(false)
					}
					// kept: Android's autoConnect brings it back when the watch is near again
					if (stay && !closed) runCatching { g.connect() }
				}
			}
		}

		override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
			main.post {
				zepp.mtu(mtu)
				if (discovering) return@post
				discovering = true
				g.discoverServices()
			}
		}

		override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
			main.post {
				chars = g.services.flatMap { it.characteristics }.associateBy { it.uuid.toString().lowercase() }
				if (Chunked.READ !in chars || Chunked.WRITE !in chars) return@post zepp.linkState("failed", "no Zepp OS channel")
				subscribe(Chunked.WRITE)
				subscribe(Chunked.READ)
				if (Fetcher.DATA in chars) subscribe(Fetcher.DATA)
				queue { main.postDelayed({ zepp.start(key) }, 400); false }
			}
		}

		override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = done().let { }

		override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = done().let { }

		@Deprecated("before Android 13")
		override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
			@Suppress("DEPRECATION") val value = c.value ?: return
			if (android.os.Build.VERSION.SDK_INT < 33) onCharacteristicChanged(g, c, value)
		}

		override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
			val uuid = c.uuid.toString().lowercase()
			val copy = value.copyOf()
			main.post {
				when (uuid) {
					Fetcher.DATA -> fetcher.onData(copy)
					HeartRate.MEASUREMENT -> if (liveOn) HeartRate.parse(copy)?.let { bpmAt = System.currentTimeMillis(); bpm.value = it }
					else -> zepp.feed(uuid, copy)
				}
			}
		}
	}
}
