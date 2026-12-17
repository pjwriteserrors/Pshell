package dev.pshell.calendar.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan

/** The open services the shell's places use too: Photon, OSRM, map tiles, RainViewer. */
object Web {
	val http: OkHttpClient = OkHttpClient.Builder()
		.connectTimeout(6, TimeUnit.SECONDS)
		.readTimeout(15, TimeUnit.SECONDS)
		.addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", "pshell-calendar/1.0 (Android)").build()) }
		.build()

	suspend fun json(url: String): JsonElement? = withContext(Dispatchers.IO) {
		runCatching {
			http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) parseJson(it.body.string()) else null }
		}.getOrNull()
	}

	suspend fun bytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
		runCatching {
			http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
		}.getOrNull()
	}
}

object Geo {
	fun photonUrl(query: String) = "https://photon.komoot.io/api/?limit=1&q=${java.net.URLEncoder.encode(query, "UTF-8")}"

	/** Photon's first hit; its name and the street line */
	fun photon(json: JsonElement?): Place? {
		val feature = json["features"].list.firstOrNull() ?: return null
		val coords = feature["geometry"]["coordinates"].list
		val lon = coords.getOrNull(0).num ?: return null
		val lat = coords.getOrNull(1).num ?: return null
		val p = feature["properties"]
		val name = p["name"].str.ifEmpty { listOf(p["street"].str, p["housenumber"].str).filter { it.isNotEmpty() }.joinToString(" ") }
		return Place(name.ifEmpty { p["city"].str }, lat, lon)
	}

	fun osrmUrl(from: Place, to: Place) =
		"https://router.project-osrm.org/route/v1/driving/${from.lon},${from.lat};${to.lon},${to.lat}?overview=false"

	/** OSRM's driving time in minutes */
	fun osrmMinutes(json: JsonElement?): Int? = json["routes"].list.firstOrNull()["duration"].num?.let { (it / 60).toInt().coerceAtLeast(1) }

	/** metres between two points (equirectangular, plenty for "400 m") */
	fun distance(a: Place, b: Place): Double {
		val x = Math.toRadians(b.lon - a.lon) * cos(Math.toRadians((a.lat + b.lat) / 2))
		val y = Math.toRadians(b.lat - a.lat)
		return kotlin.math.sqrt(x * x + y * y) * 6_371_000
	}

	fun distanceText(metres: Double) = if (metres < 1000) "${(metres / 50).toInt().coerceAtLeast(1) * 50} m" else String.format(dev.pshell.lib.ui.Lang.locale, "%.1f km", metres / 1000)

	/** Web Mercator: the tile coordinates of a point at [zoom], fractional */
	fun tile(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
		val n = (1 shl zoom).toDouble()
		val x = (lon + 180.0) / 360.0 * n
		val r = Math.toRadians(lat)
		val y = (1.0 - ln(tan(r) + 1 / cos(r)) / PI) / 2.0 * n
		return x to y
	}

	fun latOf(y: Double, zoom: Int): Double {
		val n = PI - 2.0 * PI * y / (1 shl zoom)
		return Math.toDegrees(atan(0.5 * (exp(n) - exp(-n))))
	}

	/** CARTO's basemaps (OpenStreetMap data), dark or light like the palette */
	fun baseTile(dark: Boolean, z: Int, x: Int, y: Int) =
		"https://basemaps.cartocdn.com/${if (dark) "dark_all" else "light_all"}/$z/$x/$y.png"
}

/** RainViewer's radar frames (no key); the newest past one is the map's overlay. */
object Radar {
	const val URL = "https://api.rainviewer.com/public/weather-maps.json"

	/** "{host}{path}" of the newest frame, null when none */
	fun latest(json: JsonElement?): String? {
		val host = json["host"].str.ifEmpty { return null }
		val frame = json["radar"]["past"].list.lastOrNull() ?: return null
		return host + frame["path"].str
	}

	fun tile(frame: String, z: Int, x: Int, y: Int) = "$frame/256/$z/$x/$y/2/1_1.png"
}
