package dev.pshell.core.phone

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.pshell.core.App
import dev.pshell.core.ToPcActivity
import dev.pshell.core.link.PcLink
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get

/** Quick settings tiles: things done to the PC in front without opening the app. */
abstract class PcTile : TileService() {
	protected val app get() = application as App
	protected val front: PcLink? get() = app.links.preferred(onlyLinked = true)

	protected open fun active(link: PcLink): Boolean = false

	override fun onStartListening() {
		val link = front
		qsTile?.apply {
			state = if (link == null) Tile.STATE_UNAVAILABLE else if (active(link)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
			updateTile()
		}
	}

	protected fun open(intent: Intent, code: Int) {
		if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, code, intent, PendingIntent.FLAG_IMMUTABLE))
		else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
	}
}

/** Only an activity in front may read the clipboard, so the tile opens one that sends it and closes. */
class ClipboardTile : PcTile() {
	override fun onClick() = open(Intent(this, ToPcActivity::class.java).setAction(ToPcActivity.ACTION_CLIPBOARD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), 0)
}

class LockTile : PcTile() {
	override fun active(link: PcLink) = link.topic("session").value["locked"].bool

	override fun onClick() = Phone.run(app, "", "session", "lock")
}

class PlayTile : PcTile() {
	override fun active(link: PcLink) = link.topic("media").value["playing"].bool

	override fun onClick() = Phone.run(app, "", "media", "playPause")
}

/** Unlock the PC: opens the fingerprint prompt, nothing else. */
class UnlockTile : PcTile() {
	override fun active(link: PcLink) = link.topic("session").value["locked"].bool

	override fun onClick() = open(Unlocks.intent(this, front?.id.orEmpty()), 2)
}

/** A new idea (netcore's Ideas): opens the sheet, no PC needed. */
class IdeaTile : TileService() {
	override fun onStartListening() {
		qsTile?.apply {
			state = Tile.STATE_INACTIVE
			updateTile()
		}
	}

	override fun onClick() {
		val intent = Intent(this, dev.pshell.core.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			.putExtra(dev.pshell.core.MainActivity.EXTRA_IDEA, "new")
		if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 5, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
		else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
	}
}
