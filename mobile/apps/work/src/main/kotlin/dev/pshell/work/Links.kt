package dev.pshell.work

import android.content.Context
import android.content.Intent

/** The apps that own what Work only links to: notes (Mind's Journal) and agents (System's Tasks). */
object Links {
	const val MIND = "dev.pshell.mind"
	const val SYSTEM = "dev.pshell.system"

	private fun launch(context: Context, pkg: String): Intent? =
		context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

	/** System at Tasks, the Agents chip */
	fun agents(context: Context): Intent? = launch(context, SYSTEM)?.putExtra("tab", "tasks")?.putExtra("view", "agents")

	/** Mind at the Journal, the Notes chip */
	fun notes(context: Context): Intent? = launch(context, MIND)?.putExtra("tab", "journal")?.putExtra("view", "notes")
}
