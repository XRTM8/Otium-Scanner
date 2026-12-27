package com.otium.lab

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.otium.lab.library.DocumentStore
import com.otium.lab.ui.OtiumApp

class MainActivity : ComponentActivity() {

    private var incomingPdfUri by mutableStateOf<Uri?>(null)
    private var incomingPdfTitle by mutableStateOf<String?>(null)
    private var incomingImageUris by mutableStateOf<List<Uri>>(emptyList())
    private var launchQuickScan by mutableStateOf(false)
    private var volumeShutterTick by mutableIntStateOf(0)
    private var isScannerActive by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            OtiumApp(
                initialPdfUri = incomingPdfUri,
                initialPdfTitle = incomingPdfTitle,
                onPdfUriConsumed = {
                    incomingPdfUri = null
                    incomingPdfTitle = null
                },
                incomingImageUris = incomingImageUris,
                onConsumedIncomingImages = { incomingImageUris = emptyList() },
                launchQuickScan = launchQuickScan,
                onConsumedQuickScan = { launchQuickScan = false },
                volumeShutterTick = volumeShutterTick,
                onScannerActiveChanged = { isScannerActive = it }
            )
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isScannerActive &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if (event?.repeatCount == 0) {
                volumeShutterTick++
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_SCAN_TO_PDF, ACTION_QUICK_SCAN -> {
                launchQuickScan = true
            }
            Intent.ACTION_SEND -> {
                val uri = getParcelableUri(intent, Intent.EXTRA_STREAM) ?: return
                incomingImageUris = listOf(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getParcelableUriList(intent, Intent.EXTRA_STREAM)
                if (uris.isNotEmpty()) incomingImageUris = uris
            }
            else -> {
                val uri = intent.data ?: return
                if (!isPdfIntent(intent, uri)) return
                if (uri.scheme == "content" && (intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                incomingPdfTitle = DocumentStore.resolveDisplayName(this, uri)
                incomingPdfUri = uri
            }
        }
    }

    private fun isPdfIntent(intent: Intent, uri: Uri): Boolean {
        val declaredType = intent.type
        if (declaredType.equals("application/pdf", ignoreCase = true)) return true
        val resolvedType = runCatching { contentResolver.getType(uri) }.getOrNull()
        if (resolvedType.equals("application/pdf", ignoreCase = true)) return true
        return uri.lastPathSegment?.endsWith(".pdf", ignoreCase = true) == true
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }
    }

    companion object {
        const val ACTION_SCAN_TO_PDF = "com.otium.scanner.action.SCAN_TO_PDF"
        const val ACTION_QUICK_SCAN = "com.otium.scanner.action.QUICK_SCAN"
    }
}
