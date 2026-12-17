package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import dev.pshell.core.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * `phone.status`: battery, charging, what network the phone is on, and
 * whether it is in use (screen on and unlocked; `since`: when that last
 * changed, epoch ms), to every PC. A PC shows no toast for a phone
 * notification while its user is at the phone (core/phone/Incoming.qml).
 */
class PhoneStatus(private val app: App, private val scope: CoroutineScope) {
	private val battery = MutableStateFlow<Intent?>(null)
	/** in use (screen on and unlocked), and since when */
	val use = MutableStateFlow(inUse() to System.currentTimeMillis())
	private val receiver = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) {
			battery.value = intent
		}
	}
	private val screen = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) {
			val now = inUse()
			if (now != use.value.first) use.value = now to System.currentTimeMillis()
		}
	}

	fun start() {
		battery.value = app.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
		app.registerReceiver(screen, IntentFilter().apply {
			addAction(Intent.ACTION_SCREEN_ON)
			addAction(Intent.ACTION_SCREEN_OFF)
			addAction(Intent.ACTION_USER_PRESENT)
		})
		scope.launch {
			combine(battery, use, Legacy.installed) { intent, _, legacy -> if (legacy) null else intent }.collect { intent ->
				if (intent != null) publish(intent)
			}
		}
	}

	fun stop() {
		runCatching { app.unregisterReceiver(receiver) }
		runCatching { app.unregisterReceiver(screen) }
	}

	private fun inUse(): Boolean {
		val interactive = app.getSystemService(PowerManager::class.java)?.isInteractive ?: true
		val locked = app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: false
		return interactive && !locked
	}

	private fun publish(battery: Intent) {
		val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
		val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
		val state = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
		app.links.publish("phone.status", json(
			"battery" to if (level >= 0) level * 100 / scale else -1,
			"charging" to (state == BatteryManager.BATTERY_STATUS_CHARGING || state == BatteryManager.BATTERY_STATUS_FULL),
			"network" to network(),
			"inUse" to use.value.first,
			"since" to use.value.second,
		))
	}

	private fun network(): String {
		val manager = app.getSystemService(ConnectivityManager::class.java)
		val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return ""
		return when {
			capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
			capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
			capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
			capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
			else -> ""
		}
	}
}
