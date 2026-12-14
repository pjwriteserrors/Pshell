package dev.pshell.lib.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * netcore's "the look changed" (palette, widget opacity): receiving it starts
 * the app if it was not running; its Application connects to netcore, gets
 * the new palette and draws its widgets again. The receiver keeps the
 * process for a few seconds so that can happen.
 */
class LookReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val pending = goAsync()
		Handler(Looper.getMainLooper()).postDelayed({ pending.finish() }, 8_000)
	}

	companion object {
		const val ACTION = "dev.pshell.action.LOOK"
	}
}
