package dev.pshell.core.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The old phone app (`dev.pshell.app`) while it is still installed: it is a
 * device of its own on every PC and does all of this already. Until it is
 * gone the base app stays quiet where both would act – the PC would get every
 * notification, call and status twice, the phone two media sessions –: it
 * answers no PC call nobody named it for (the PC asks the old app next),
 * sends nothing on its own and shows nothing of the PC. What the user starts
 * here (a share, a tile, the fingerprint) works in both.
 */
object Legacy {
	const val PACKAGE = "dev.pshell.app"

	private val mutable = MutableStateFlow(false)
	val installed: StateFlow<Boolean> = mutable

	val active: Boolean get() = mutable.value

	fun check(context: Context) {
		mutable.value = try {
			context.packageManager.getPackageInfo(PACKAGE, 0)
			true
		} catch (error: PackageManager.NameNotFoundException) {
			false
		}
	}

	/** Follows the old app being removed (or put back) while the base app runs. */
	fun watch(context: Context) {
		check(context)
		val filter = IntentFilter().apply {
			addAction(Intent.ACTION_PACKAGE_ADDED)
			addAction(Intent.ACTION_PACKAGE_REMOVED)
			addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
			addDataScheme("package")
		}
		context.registerReceiver(object : BroadcastReceiver() {
			override fun onReceive(context: Context, intent: Intent) {
				if (intent.data?.schemeSpecificPart == PACKAGE) check(context)
			}
		}, filter, Context.RECEIVER_EXPORTED)
	}
}
