package dev.pshell.core

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * The pshell-core portal in a WebView, full screen, without a browser around
 * it. Core is looked for at home first, then through the VPN; the address
 * that answered last is tried first next time. A fixed address (from the
 * screen shown when none answers) replaces the search.
 */
class MainActivity : Activity() {
	private lateinit var root: FrameLayout
	private lateinit var web: WebView
	private lateinit var offline: LinearLayout
	private lateinit var addressField: EditText
	private val main = Handler(Looper.getMainLooper())
	private val prefs by lazy { getSharedPreferences("core", Context.MODE_PRIVATE) }
	private var base: String? = null
	private var searching = false
	private var networkCallback: ConnectivityManager.NetworkCallback? = null

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		root = FrameLayout(this)
		root.setBackgroundColor(DARK)
		web = WebView(this)
		web.setBackgroundColor(DARK)
		with(web.settings) {
			javaScriptEnabled = true
			domStorageEnabled = true
			cacheMode = WebSettings.LOAD_DEFAULT
			mediaPlaybackRequiresUserGesture = false
			setSupportMultipleWindows(false)
			setSupportZoom(false)
			builtInZoomControls = false
			userAgentString = "$userAgentString pshell-core-app/${BuildConfig.VERSION_NAME}"
		}
		CookieManager.getInstance().setAcceptCookie(true)
		CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
		web.addJavascriptInterface(Bridge(), "PshellApp")
		web.webChromeClient = WebChromeClient()
		web.webViewClient = Client()
		offline = buildOffline()
		offline.visibility = View.GONE
		root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		root.addView(offline, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		setContentView(root)
		// edge to edge: the page gets the space between the system bars, the
		// bars show the root's colour, which follows the portal's theme
		root.setOnApplyWindowInsetsListener { view, insets ->
			val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
			val ime = insets.getInsets(WindowInsets.Type.ime())
			view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
			WindowInsets.CONSUMED
		}
		installBack()
		if (savedInstanceState != null && web.restoreState(savedInstanceState) != null) {
			base = savedInstanceState.getString("base")
		} else {
			find(intent?.data?.path)
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		web.saveState(outState)
		outState.putString("base", base)
	}

	override fun onResume() {
		super.onResume()
		web.onResume()
		if (offline.visibility == View.VISIBLE) find(null)
		watchNetwork(true)
	}

	override fun onPause() {
		CookieManager.getInstance().flush()
		web.onPause()
		watchNetwork(false)
		super.onPause()
	}

	override fun onDestroy() {
		web.destroy()
		super.onDestroy()
	}

	// ── where core is ────────────────────────────────────────────────────
	private fun candidates(): List<String> {
		val fixed = prefs.getString("address", "").orEmpty()
		if (fixed.isNotBlank()) return listOf(fixed)
		val last = prefs.getString("last", null)
		return (listOfNotNull(last) + DEFAULTS).distinct()
	}

	/** Probes the addresses in order and opens the first that answers. */
	private fun find(path: String?) {
		if (searching) return
		searching = true
		val list = candidates()
		thread(name = "core-probe") {
			val found = list.firstOrNull { reachable(it) }
			main.post {
				searching = false
				if (found == null) {
					showOffline()
					return@post
				}
				prefs.edit().putString("last", found).apply()
				val switched = base != null && base != found
				base = found
				offline.visibility = View.GONE
				web.visibility = View.VISIBLE
				// the same page on the other address after a network change
				val keep = if (switched) web.url?.let { Uri.parse(it).encodedPath } else null
				if (web.url == null || switched || path != null) web.loadUrl(found + (path ?: keep ?: "/"))
				else web.reload()
			}
		}
	}

	private fun reachable(address: String): Boolean = try {
		val connection = URL("$address/api/health").openConnection() as HttpURLConnection
		connection.connectTimeout = 1500
		connection.readTimeout = 2500
		connection.instanceFollowRedirects = false
		val code = connection.responseCode
		connection.disconnect()
		code in 200..499
	} catch (error: Exception) {
		false
	}

	private fun watchNetwork(on: Boolean) {
		val cm = getSystemService(ConnectivityManager::class.java) ?: return
		networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
		networkCallback = null
		if (!on) return
		val callback = object : ConnectivityManager.NetworkCallback() {
			private var first = true
			override fun onAvailable(network: Network) {
				// the callback reports the current network once on registering
				if (first) {
					first = false
					return
				}
				main.postDelayed({ find(null) }, 800)
			}
		}
		cm.registerDefaultNetworkCallback(callback)
		networkCallback = callback
	}

	// ── the page ─────────────────────────────────────────────────────────
	private inner class Client : WebViewClient() {
		override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
			val url = request.url
			val here = base?.let { Uri.parse(it) }
			// core and the services beside it (same host, other ports) stay in the app
			if ((url.scheme == "http" || url.scheme == "https") && here != null && url.host == here.host) return false
			runCatching { startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			return true
		}

		override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
			if (request.isForMainFrame) find(null)
		}
	}

	private inner class Bridge {
		@JavascriptInterface
		fun setTheme(background: String, dark: Boolean) {
			val color = runCatching { Color.parseColor(background) }.getOrNull() ?: return
			main.post { paint(color, dark) }
		}
	}

	private fun paint(color: Int, dark: Boolean) {
		root.setBackgroundColor(color)
		web.setBackgroundColor(color)
		window.decorView.setBackgroundColor(color)
		val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
		window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
	}

	// ── back: the page's menus and dialogs first, then its history ───────
	private fun installBack() {
		if (Build.VERSION.SDK_INT >= 33) {
			onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
		}
	}

	@Deprecated("Android 12 and older")
	override fun onBackPressed() {
		back()
	}

	private fun back() {
		if (offline.visibility == View.VISIBLE || web.url == null) {
			moveTaskToBack(true)
			return
		}
		web.evaluateJavascript("(window.coreBack ? window.coreBack() : false)") { handled ->
			if (handled == "true") return@evaluateJavascript
			if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
		}
	}

	// ── nothing answered ─────────────────────────────────────────────────
	private fun showOffline() {
		web.visibility = View.INVISIBLE
		offline.visibility = View.VISIBLE
		addressField.setText(prefs.getString("address", "").orEmpty().ifBlank { base ?: DEFAULTS.first() })
	}

	private fun buildOffline(): LinearLayout {
		val pad = dp(28)
		val box = LinearLayout(this)
		box.orientation = LinearLayout.VERTICAL
		box.gravity = Gravity.CENTER
		box.setPadding(pad, pad, pad, pad)
		box.setBackgroundColor(DARK)
		val title = TextView(this)
		title.text = "Core is not reachable"
		title.setTextColor(Color.WHITE)
		title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
		title.gravity = Gravity.CENTER
		addressField = EditText(this)
		addressField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
		addressField.imeOptions = EditorInfo.IME_ACTION_GO
		addressField.setSingleLine()
		addressField.setTextColor(Color.WHITE)
		addressField.setHintTextColor(0x80ffffff.toInt())
		addressField.hint = DEFAULTS.first()
		addressField.background = GradientDrawable().apply {
			cornerRadius = dp(14).toFloat()
			setColor(0xff1b2029.toInt())
		}
		addressField.setPadding(dp(16), dp(12), dp(16), dp(12))
		addressField.setOnEditorActionListener { _, action, _ ->
			if (action == EditorInfo.IME_ACTION_GO) connect()
			action == EditorInfo.IME_ACTION_GO
		}
		val connect = Button(this)
		connect.text = "Connect"
		connect.setOnClickListener { connect() }
		val auto = Button(this)
		auto.text = "Search again"
		auto.setOnClickListener {
			prefs.edit().remove("address").apply()
			find(null)
		}
		val gap = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) } }
		box.addView(title)
		box.addView(addressField, gap())
		box.addView(connect, gap())
		box.addView(auto, gap())
		return box
	}

	private fun connect() {
		var address = addressField.text.toString().trim().trimEnd('/')
		if (address.isEmpty()) return
		if (!address.startsWith("http://") && !address.startsWith("https://")) address = "http://$address"
		if (Uri.parse(address).port == -1 && address.startsWith("http://")) address += ":8097"
		// an address from the search is no fixed choice
		if (address in DEFAULTS) prefs.edit().remove("address").putString("last", address).apply()
		else prefs.edit().putString("address", address).apply()
		find(null)
	}

	private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

	companion object {
		private const val DARK = 0xff0f1218.toInt()
		/** home first, then the VPN (docs/core.md, docs/nas.md › Where) */
		val DEFAULTS = listOf("http://192.168.178.22:8097", "http://10.8.0.1:8097")
	}
}
