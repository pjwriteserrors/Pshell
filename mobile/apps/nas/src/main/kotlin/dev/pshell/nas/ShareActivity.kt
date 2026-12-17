package dev.pshell.nas

import dev.pshell.lib.ui.tr
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.nas.data.Incoming
import dev.pshell.nas.ui.ShareSheet

/**
 * "NAS" in Android's share sheet (images, videos, any files; one or many):
 * the sheet of mockup screen 2 over the app that shared. Also asks Android
 * to delete the originals of a finished upload (from its notification).
 */
class ShareActivity : ComponentActivity() {
	private val app get() = application as App
	private var cleaning: String? = null

	private val deleter = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
		val id = cleaning
		if (id != null && result.resultCode == RESULT_OK) app.uploads.get(id)?.let { app.uploads.put(it.copy(cleaned = true)) }
		finish()
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		intent.getStringExtra(EXTRA_CLEAN)?.let { id ->
			clean(id)
			return
		}
		val uris = Incoming.uris(intent)
		if (uris.isEmpty()) {
			finish()
			return
		}
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Nas) {
				ShareSheet(app, uris) { saved ->
					if (saved) Toast.makeText(this, tr("Saving to the NAS"), Toast.LENGTH_SHORT).show()
					finish()
				}
			}
		}
	}

	/** MediaStore's own question "Allow NAS to delete these?" for the job's originals. */
	private fun clean(id: String) {
		val job = app.uploads.get(id)
		val uris = job?.items?.filter { it.media && it.done && it.error.isEmpty() }?.map { Uri.parse(it.original) }.orEmpty()
		if (uris.isEmpty()) {
			finish()
			return
		}
		cleaning = id
		val request = MediaStore.createDeleteRequest(contentResolver, uris)
		deleter.launch(IntentSenderRequest.Builder(request.intentSender).build())
	}

	companion object {
		const val EXTRA_CLEAN = "clean"
	}
}
