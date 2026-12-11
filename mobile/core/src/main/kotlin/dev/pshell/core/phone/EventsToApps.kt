package dev.pshell.core.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.pshell.core.App
import dev.pshell.lib.link.AppPush
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The PCs' events a feature app shows while it is closed ([AppPush.ALL]):
 * waiting agents to Work, task manager alarms to System. The links stay open
 * in [LinkService].
 */
object EventsToApps {
	fun watch(app: App, scope: CoroutineScope) {
		scope.launch {
			app.links.events.collect { (link, event) ->
				val route = AppPush.ALL.firstOrNull { it.wants(event.topic, event.name) } ?: return@collect
				if (!installed(app, route.pkg)) return@collect
				val intent = Intent(route.action).setPackage(route.pkg)
					.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
					.putExtra(AppPush.PC, link.id).putExtra(AppPush.PC_NAME, link.peer.name)
					.putExtra(AppPush.EVENT, event.name).putExtra(AppPush.DATA, event.data?.toString() ?: "{}")
				app.sendBroadcast(intent, CoreConnection.PERMISSION)
			}
		}
	}

	fun installed(context: Context, pkg: String): Boolean = try {
		context.packageManager.getPackageInfo(pkg, 0)
		true
	} catch (error: PackageManager.NameNotFoundException) {
		false
	}
}
