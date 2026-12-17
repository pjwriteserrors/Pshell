package dev.pshell.music.play

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.core.get
import dev.pshell.music.App
import dev.pshell.music.MainActivity
import dev.pshell.music.data.Repo
import dev.pshell.music.data.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The player (docs/music-app.md › Playback): ExoPlayer in a media library
 * session, so the shade, the lock screen, Bluetooth and Android Auto steer
 * it and Auto can browse albums, playlists, own and offline songs. A song is
 * known by its NAS path (the media id); its address is made here: the copy on
 * the phone when there is one, else the NAS with the token. Songs follow
 * each other without a gap where the format allows (ExoPlayer's gapless
 * playlist). What played is kept, so Bluetooth's play starts it again.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
	private var session: MediaLibrarySession? = null
	private val repo: Repo get() = (application as App).repo
	private val prefs by lazy { getSharedPreferences("music-player", MODE_PRIVATE) }

	override fun onCreate() {
		super.onCreate()
		val network = OkHttpDataSource.Factory(repo.nas.client)
		val player = ExoPlayer.Builder(this)
			.setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, network)))
			.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
			.setHandleAudioBecomingNoisy(true)
			.setWakeMode(C.WAKE_MODE_NETWORK)
			.build()
		player.addListener(object : Player.Listener {
			override fun onEvents(player: Player, events: Player.Events) {
				if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) remember(player)
			}
		})
		val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "now"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		session = MediaLibrarySession.Builder(this, player, Callback())
			.setSessionActivity(open)
			.setBitmapLoader(DataSourceBitmapLoader(DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(), network))
			.build()
	}

	override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

	override fun onTaskRemoved(rootIntent: Intent?) {
		val player = session?.player
		if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
	}

	override fun onDestroy() {
		session?.run {
			remember(player)
			player.release()
			release()
		}
		session = null
		super.onDestroy()
	}

	/** the queue and where it was, for Bluetooth's play after the app was gone */
	private fun remember(player: Player) {
		if (player.mediaItemCount == 0) return
		val paths = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
		prefs.edit().putString("queue", JsonObject(mapOf(
			"paths" to JsonArray(paths.map(::JsonPrimitive)), "index" to JsonPrimitive(player.currentMediaItemIndex), "position" to JsonPrimitive(player.currentPosition),
		)).toString()).apply()
	}

	private fun resolved(item: MediaItem): MediaItem {
		val path = item.mediaId
		val song = repo.library.value.song(path)
		val builder = (if (song != null) Items.song(repo, song) else item).buildUpon()
		val uri = repo.offline.file(path)?.let { Uri.fromFile(it) } ?: Uri.parse(repo.nas.fileUrl(path))
		return builder.setUri(uri).build()
	}

	private inner class Callback : MediaLibrarySession.Callback {
		override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
			Futures.immediateFuture(LibraryResult.ofItem(Items.folder(Items.ROOT, tr("Music")), params))

		override fun onGetChildren(
			session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
		): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
			val children = Items.children(repo, parentId) ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
			val from = (page * pageSize).coerceAtMost(children.size)
			val to = if (pageSize <= 0) children.size else (from + pageSize).coerceAtMost(children.size)
			return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(children.subList(from, to)), params))
		}

		override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
			val item = Items.item(repo, mediaId) ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
			return Futures.immediateFuture(LibraryResult.ofItem(item, null))
		}

		override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
			Futures.immediateFuture(mediaItems.map(::resolved).toMutableList())

		// a song picked in Android Auto: its album (or playlist) plays from there
		override fun onSetMediaItems(
			mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long,
		): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
			val single = mediaItems.singleOrNull()
			if (single != null && single.requestMetadata.extras?.getString(Items.EXTRA_LIST) != null) {
				val list = Items.listOf(repo, single.requestMetadata.extras!!.getString(Items.EXTRA_LIST)!!)
				val at = list.indexOf(single.mediaId)
				if (at >= 0) return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(list.map { resolved(MediaItem.Builder().setMediaId(it).build()) }, at, 0))
			}
			return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(mediaItems.map(::resolved), startIndex, startPositionMs))
		}

		override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
			val saved = parseJson(prefs.getString("queue", "{}")!!)
			val paths = saved["paths"].list.map { it.str }.filter { it.isNotEmpty() }
			if (paths.isEmpty()) return Futures.immediateFailedFuture(UnsupportedOperationException("Nothing played yet"))
			val index = saved["index"].long.toInt().coerceIn(0, paths.lastIndex)
			return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(paths.map { resolved(MediaItem.Builder().setMediaId(it).build()) }, index, saved["position"].long))
		}
	}
}

/** The media items of the library, for the session and Android Auto's browsing. */
object Items {
	const val ROOT = "root"
	const val EXTRA_LIST = "list"
	private const val ALBUMS = "albums"
	private const val PLAYLISTS = "playlists"
	private const val OWN = "own"
	private const val OFFLINE = "offline"

	fun folder(id: String, title: String, subtitle: String = "", art: Uri? = null): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
		MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setIsBrowsable(true).setIsPlayable(false).setArtworkUri(art)
			.setMediaType(if (id.startsWith("album:")) MediaMetadata.MEDIA_TYPE_ALBUM else if (id.startsWith("playlist:")) MediaMetadata.MEDIA_TYPE_PLAYLIST else MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build(),
	).build()

	fun song(repo: Repo, song: Song, list: String? = null): MediaItem {
		val cover = repo.library.value.albumOf(song)?.cover?.ifEmpty { null } ?: song.path
		val builder = MediaItem.Builder().setMediaId(song.path).setMediaMetadata(
			MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album).setAlbumArtist(song.albumArtist.ifEmpty { null })
				.setTrackNumber(song.track.takeIf { it > 0 }).setArtworkUri(Uri.parse(repo.nas.coverUrl(cover, 1024)))
				.setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
		)
		if (list != null) builder.setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(Bundle().apply { putString(EXTRA_LIST, list) }).build())
		return builder.build()
	}

	/** the songs of a browsed list (`album:<id>`, `playlist:<id>`, `offline`), as paths */
	fun listOf(repo: Repo, id: String): List<String> {
		val library = repo.library.value
		return when {
			id.startsWith("album:") -> library.songsOf(id.removePrefix("album:")).map { it.path }
			id.startsWith("playlist:") -> repo.playlists.value.firstOrNull { it.id == id.removePrefix("playlist:") }?.songs.orEmpty().filter { library.song(it) != null }
			id == OFFLINE -> repo.offline.kept.value.keys.filter { library.song(it) != null }.sortedBy { library.song(it)?.title?.lowercase() }
			else -> emptyList()
		}
	}

	fun children(repo: Repo, parent: String): List<MediaItem>? {
		val library = repo.library.value
		return when {
			parent == ROOT -> listOf(folder(ALBUMS, tr("Albums")), folder(PLAYLISTS, tr("Playlists")), folder(OWN, tr("Own")), folder(OFFLINE, tr("Offline")))
			parent == ALBUMS -> library.albums.filter { !it.own }.map { folder("album:${it.id}", it.title, it.artist, Uri.parse(repo.nas.coverUrl(it.cover))) }
			parent == OWN -> library.albums.filter { it.own }.map { folder("album:${it.id}", it.title, tr("Own"), Uri.parse(repo.nas.coverUrl(it.cover))) }
			parent == PLAYLISTS -> repo.playlists.value.map { folder("playlist:${it.id}", it.name, trn(it.songs.size, "%d song", "%d songs")) }
			parent.startsWith("album:") || parent.startsWith("playlist:") || parent == OFFLINE ->
				listOf(repo, parent).mapNotNull { library.song(it) }.map { song(repo, it, parent) }
			else -> null
		}
	}

	fun item(repo: Repo, id: String): MediaItem? = repo.library.value.song(id)?.let { song(repo, it) }
		?: when (id) {
			ROOT -> folder(ROOT, tr("Music"))
			ALBUMS -> folder(ALBUMS, tr("Albums"))
			PLAYLISTS -> folder(PLAYLISTS, tr("Playlists"))
			OWN -> folder(OWN, tr("Own"))
			OFFLINE -> folder(OFFLINE, tr("Offline"))
			else -> null
		}
}
