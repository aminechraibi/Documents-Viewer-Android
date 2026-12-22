package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.model.UserPreferences
import com.example.core.security.UriSecurityValidator
import com.example.features.viewer.ViewerScreen
import com.example.features.viewer.ViewerViewModel
import com.example.ui.theme.DocumentsViewerTheme

/**
 * Dedicated exported Open-With / Share entry point separate from MainActivity launcher navigation.
 * Supports cold launch and onNewIntent for ACTION_VIEW and ACTION_SEND (EXTRA_STREAM).
 */
class DocumentOpenActivity : FragmentActivity() {
    private var incomingUriString by mutableStateOf<String?>(null)
    private var incomingFlags by mutableIntStateOf(0)
    private var openRequestNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        savedInstanceState?.remove("android:support:fragments")
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        parseIncomingIntent(intent)

        val app = application as DocumentsViewerApplication
        setContent {
            val prefs by app.container.preferencesRepository.preferencesFlow
                .collectAsStateWithLifecycle(initialValue = UserPreferences())

            DocumentsViewerTheme(
                themeMode = prefs.themeMode,
                useDynamicColor = prefs.useDynamicColor
            ) {
                val vm: ViewerViewModel = viewModel(factory = ViewerViewModel.Factory(app, app.container))
                val targetUri = incomingUriString
                val flags = incomingFlags
                val nonce = openRequestNonce

                LaunchedEffect(targetUri, flags, nonce) {
                    if (targetUri != null) {
                        vm.openUri(targetUri, flags)
                    } else {
                        vm.openUri("invalid://missing", 0)
                    }
                }

                ViewerScreen(
                    viewModel = vm,
                    onBack = { finish() },
                    onReopenUri = { reauthUri ->
                        incomingUriString = reauthUri.toString()
                        incomingFlags = 0
                        openRequestNonce++
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIncomingIntent(intent)
    }

    private fun parseIncomingIntent(intent: Intent?) {
        if (intent == null) {
            incomingUriString = null
            openRequestNonce++
            return
        }
        val clipUri: Uri? = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val extractedUri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data ?: clipUri
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                streamUri ?: intent.data ?: clipUri
            }
            else -> intent.data ?: clipUri
        }
        incomingUriString = if (UriSecurityValidator.isSupportedUri(extractedUri)) {
            extractedUri.toString()
        } else {
            val app = application as? DocumentsViewerApplication
            app?.container?.diagnosticLogger?.logWarn(
                "DocumentOpenActivity",
                "Rejected unsupported URI scheme: ${extractedUri?.scheme ?: "null"}"
            )
            null
        }
        incomingFlags = intent.flags
        openRequestNonce++
    }
}
