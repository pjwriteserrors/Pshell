package dev.pshell.core.phone

import android.content.Intent
import android.content.pm.PackageManager
import dev.pshell.core.App
import dev.pshell.lib.link.AgentPush
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The PCs' `agents` events (an agent starts or stops waiting for an answer)
 * to the Work app, which shows them as its notification ([AgentPush]); the
 * links stay open in [LinkService] while Work is closed.
 */
object AgentsToWork {
	fun watch(app: App, scope: CoroutineScope) {
		scope.launch {
			app.links.events.collect { (link, event) ->
				if (event.topic != "agents" || (event.name != "waiting" && event.name != "resolved") || !installed(app)) return@collect
				val intent = Intent(AgentPush.ACTION).setPackage(AgentPush.PACKAGE)
					.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
					.putExtra(AgentPush.PC, link.id).putExtra(AgentPush.PC_NAME, link.peer.name)
					.putExtra(AgentPush.EVENT, event.name).putExtra(AgentPush.DATA, event.data?.toString() ?: "{}")
				app.sendBroadcast(intent, CoreConnection.PERMISSION)
			}
		}
	}

	private fun installed(app: App): Boolean = try {
		app.packageManager.getPackageInfo(AgentPush.PACKAGE, 0)
		true
	} catch (error: PackageManager.NameNotFoundException) {
		false
	}
}
