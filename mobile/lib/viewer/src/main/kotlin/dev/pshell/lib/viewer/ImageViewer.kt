package dev.pshell.lib.viewer

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import okhttp3.OkHttpClient
import androidx.compose.runtime.mutableIntStateOf
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Precision
import kotlinx.coroutines.delay
import okhttp3.Dispatcher
import okio.Path.Companion.toOkioPath

/** A picture: the file, a smaller preview shown first, its name. */
data class Picture(val url: String, val preview: String?, val name: String)

/** Coil through the client (and so with its token). */
fun imageLoader(context: Context, client: OkHttpClient): ImageLoader {
	// a grid of thumbnails over the VPN: many at once, not OkHttp's 5 per host
	val images = client.newBuilder().dispatcher(Dispatcher().apply { maxRequests = 48; maxRequestsPerHost = 24 }).build()
	return ImageLoader.Builder(context)
		.components { add(OkHttpNetworkFetcherFactory(callFactory = { images })) }
		.memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
		.diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("images").toOkioPath()).maxSizeBytes(512L * 1024 * 1024).build() }
		.crossfade(true).build()
}

/**
 * A picture that may not exist yet: the NAS answers 404 while a thumbnail
 * is being made (and makes it). Asked again a few times, sooner first.
 */
@Composable
fun PendingImage(url: String, loader: ImageLoader, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop, description: String? = null) {
	val context = LocalPlatformContext.current
	var attempt by remember(url) { mutableIntStateOf(0) }
	var waiting by remember(url) { mutableStateOf(false) }
	if (waiting) LaunchedEffect(url, attempt) {
		delay(RETRY_MS[attempt.coerceAtMost(RETRY_MS.lastIndex)])
		waiting = false
		attempt++
	}
	val request = remember(url, attempt) {
		// another address each try (the server ignores `try`), one cache entry
		val data = if (attempt == 0) url else url + (if ('?' in url) "&" else "?") + "try=$attempt"
		ImageRequest.Builder(context).data(data).memoryCacheKey(url).diskCacheKey(url).build()
	}
	AsyncImage(request, description, imageLoader = loader, contentScale = contentScale, modifier = modifier,
		onError = { if (attempt < RETRY_MS.size) waiting = true })
}

private val RETRY_MS = longArrayOf(700, 1200, 2000, 3000, 5000, 8000, 12000)

/**
 * Pictures of a folder: swipe through them, two fingers or a double tap
 * zoom; a tap shows and hides the bar ([actions] for the current one).
 */
@Composable
fun ImageViewer(pictures: List<Picture>, start: Int, loader: ImageLoader, onBack: () -> Unit, onPage: (Int) -> Unit = {}, actions: @Composable RowScope.(Int) -> Unit = {}) {
	val pager = rememberPagerState(initialPage = start.coerceIn(0, (pictures.size - 1).coerceAtLeast(0))) { pictures.size }
	var zoomed by remember { mutableStateOf(false) }
	var chrome by remember { mutableStateOf(true) }
	LaunchedEffect(pager.currentPage) { onPage(pager.currentPage) }
	Box(Modifier.fillMaxSize().background(Color.Black)) {
		HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { pictures[it].url }) { page ->
			Zoomable(pictures[page], loader, onZoom = { if (page == pager.currentPage) zoomed = it }, onTap = { chrome = !chrome })
		}
		val current = pictures.getOrNull(pager.currentPage)
		if (chrome && current != null) Row(
			Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
		) {
			Box(Modifier.padding(8.dp).pointerInput(Unit) { detectTapGestures { onBack() } }) { Glyph("chevron_left", 24f, Color.White) }
			Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
				Text(current.name, color = Color.White, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (pictures.size > 1) Text("${pager.currentPage + 1} / ${pictures.size}", color = Color.White.copy(alpha = 0.7f), style = Theme.text(12f))
			}
			actions(pager.currentPage)
		}
	}
}

/** One picture: the preview at once, the file over it. */
@Composable
private fun Zoomable(picture: Picture, loader: ImageLoader, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
	var scale by remember { mutableFloatStateOf(1f) }
	var offset by remember { mutableStateOf(Offset.Zero) }
	Box(
		Modifier.fillMaxSize()
			.pointerInput(picture.url) {
				detectTapGestures(onTap = { onTap() }, onDoubleTap = { at ->
					if (scale > 1.01f) {
						scale = 1f
						offset = Offset.Zero
					} else {
						scale = 2.5f
						offset = (Offset(size.width / 2f, size.height / 2f) - at) * 1.5f
					}
					onZoom(scale > 1.01f)
				})
			}
			.pointerInput(picture.url) {
				awaitEachGesture {
					awaitFirstDown(requireUnconsumed = false)
					do {
						val event = awaitPointerEvent()
						val fingers = event.changes.count { it.pressed }
						// one finger at scale 1 belongs to the pager
						if (fingers >= 2 || scale > 1.01f) {
							scale = (scale * event.calculateZoom()).coerceIn(1f, 8f)
							val pan = event.calculatePan()
							val limit = Offset(size.width * (scale - 1) / 2f, size.height * (scale - 1) / 2f)
							offset = if (scale <= 1.01f) Offset.Zero else Offset((offset.x + pan.x).coerceIn(-limit.x, limit.x), (offset.y + pan.y).coerceIn(-limit.y, limit.y))
							onZoom(scale > 1.01f)
							event.changes.forEach { if (it.position != it.previousPosition) it.consume() }
						}
					} while (event.changes.any { it.pressed })
				}
			}
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
				translationX = offset.x
				translationY = offset.y
			},
	) {
		if (picture.preview != null) PendingImage(picture.preview, loader, Modifier.fillMaxSize(), ContentScale.Fit)
		// the file itself, in its own resolution (up to 4096 px a side), so zooming in stays sharp
		val context = LocalPlatformContext.current
		val full = remember(picture.url) { ImageRequest.Builder(context).data(picture.url).size(4096, 4096).precision(Precision.INEXACT).build() }
		AsyncImage(full, picture.name, imageLoader = loader, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
	}
}
