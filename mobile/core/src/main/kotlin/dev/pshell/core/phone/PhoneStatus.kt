package dev.pshell.core.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import dev.pshell.core.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** `phone.status`: battery, charging and what network the phone is on, to every PC. */
class PhoneStatus(private val app: App, private val scope: CoroutineScope) {
	private val battery = MutableStateFlow<Intent?>(null)
	private val receiver = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) {
			battery.value = intent
		}
	}

	fun start() {
		battery.value = app.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
		scope.launch {
			combine(battery, Legacy.installed) { intent, legacy -> if (legacy) null else intent }.collect { intent ->
				if (intent != null) publish(intent)
			}
		}
	}

	fun stop() {
		runCatching { app.unregisterReceiver(receiver) }
	}

	private fun publish(battery: Intent) {
		val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
		val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
		val state = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
		app.links.publish("phone.status", json(
			"battery" to if (level >= 0) level * 100 / scale else -1,
			"charging" to (state == BatteryManager.BATTERY_STATUS_CHARGING || state == BatteryManager.BATTERY_STATUS_FULL),
			"network" to network(),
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
