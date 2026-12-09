package dev.nanochat

import android.graphics.Color
import android.net.http.SslError
import android.os.Build
import android.util.Base64
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream

/** No JS bridge, Android permissions, local file/content access or external navigation. */
@Composable
internal fun ArtifactPreview(
    name: String,
    html: String,
    onClose: () -> Unit,
    onExport: (() -> Unit)? = null,
) {
    var failed by remember(html) { mutableStateOf(false) }
    val encoded = remember(html) {
        val safePrefix = "<!doctype html><meta charset=\"utf-8\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"${ArtifactRenderer.POLICY}\">"
        // Apply our own policy even to an imported/restored preview. The internal HTML
        // does not need a base URL or any subresources.
        if (html.length > ArtifactRenderer.MAX_HTML_BYTES) null else {
            val bytes = (safePrefix + html).toByteArray(Charsets.UTF_8)
            if (bytes.size > ArtifactRenderer.MAX_HTML_BYTES + 1024) null
            else ArtifactPreviewRoute.documentUrl(Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
    }
    val fontScale = LocalDensity.current.fontScale
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxSize().safeDrawingPadding().semantics { paneTitle = "Podgląd artefaktu" },
            color = MaterialTheme.colorScheme.background,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Podgląd", style = MaterialTheme.typography.titleMedium)
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (onExport != null) TextButton(onClick = onExport) { Text("Eksportuj") }
                    TextButton(onClick = onClose) { Text("Zamknij") }
                }
                HorizontalDivider()
                if (encoded == null || failed) {
                    Box(Modifier.fillMaxWidth().weight(1f).padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(if (encoded == null) "Plik jest za duży do podglądu." else "Android WebView nie mógł otworzyć tego podglądu.")
                    }
                } else key(encoded) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        factory = { context ->
                            FrameLayout(context).apply {
                                try {
                                    val browser = WebView(context).also { web ->
                                        web.configureArtifactPreview(encoded) {
                                            post {
                                                if (getChildAt(0) === web) {
                                                    removeView(web)
                                                    web.destroy()
                                                    failed = true
                                                }
                                            }
                                        }
                                        web.settings.textZoom = (fontScale * 100).toInt().coerceIn(80, 260)
                                    }
                                    addView(browser, FrameLayout.LayoutParams(-1, -1))
                                    browser.loadUrl(encoded)
                                } catch (_: RuntimeException) {
                                    post { failed = true }
                                }
                            }
                        },
                        update = { container ->
                            (container.getChildAt(0) as? WebView)?.settings?.textZoom =
                                (fontScale * 100).toInt().coerceIn(80, 260)
                        },
                        onRelease = { container ->
                            (container.getChildAt(0) as? WebView)?.let { web ->
                                container.removeView(web)
                                web.stopLoading()
                                web.destroy()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
private fun WebView.configureArtifactPreview(documentUrl: String, onFailure: () -> Unit) {
    setBackgroundColor(Color.TRANSPARENT)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    settings.apply {
        javaScriptEnabled = false
        javaScriptCanOpenWindowsAutomatically = false
        allowFileAccess = false
        allowContentAccess = false
        allowFileAccessFromFileURLs = false
        allowUniversalAccessFromFileURLs = false
        domStorageEnabled = false
        databaseEnabled = false
        cacheMode = WebSettings.LOAD_NO_CACHE
        blockNetworkLoads = true
        blockNetworkImage = true
        loadsImagesAutomatically = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        mediaPlaybackRequiresUserGesture = true
        setSupportMultipleWindows(false)
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        useWideViewPort = true
        // Pages are sandboxed before this view sees them, and preview must not phone home.
        if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = false
        if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = false
    }
    // WebView versions may intercept the app's initial data: document too.
    // Let only this exact, in-memory main-frame load reach Chromium. Nothing else is fetched.
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        override fun shouldOverrideUrlLoading(view: WebView, url: String) = true
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (ArtifactPreviewRoute.allows(documentUrl, request.url.toString(), request.isForMainFrame, request.isRedirect)) return null
            return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) onFailure()
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            if (request.isForMainFrame) onFailure()
        }
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) { handler.cancel() }
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onFailure()
            return true
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
    }
    setDownloadListener { _, _, _, _, _ -> /* Offline preview never forwards downloads. */ }
}
