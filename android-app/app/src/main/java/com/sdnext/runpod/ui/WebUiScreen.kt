package com.sdnext.runpod.ui

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.HttpAuthHandler
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sdnext.runpod.data.GallerySaver
import com.sdnext.runpod.data.MainTab
import com.sdnext.runpod.data.WebUiProbeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

private val BLOB_CAPTURE_JS = """
    (function() {
      if (window.__sdnextBridgeInstalled) return;
      window.__sdnextBridgeInstalled = true;
      var origClick = HTMLAnchorElement.prototype.click;
      HTMLAnchorElement.prototype.click = function() {
        var href = this.href || "";
        var dl = this.getAttribute("download");
        if (dl !== null && (href.startsWith("blob:") || href.startsWith("data:"))) {
          var fname = dl || ("sdnext_" + Date.now() + ".png");
          if (href.startsWith("data:")) {
            window.SdNextBridge.saveBase64File(href, fname, "");
            return;
          }
          fetch(href).then(function(r) { return r.blob(); }).then(function(blob) {
            var reader = new FileReader();
            reader.onloadend = function() {
              window.SdNextBridge.saveBase64File(reader.result, fname, blob.type || "image/png");
            };
            reader.readAsDataURL(blob);
          }).catch(function() { origClick.apply(this, arguments); });
          return;
        }
        return origClick.apply(this, arguments);
      };
    })();
""".trimIndent()

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebUiScreen(
    state: MainUiState,
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val scope = rememberCoroutineScope()
    val url = state.resolvedWebUiUrl

    var filePathCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        filePathCallback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        filePathCallback = null
    }

    val downloadHttp = remember {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                javaScriptCanOpenWindowsAutomatically = true
            }
            addJavascriptInterface(object {
                @JavascriptInterface
                fun saveBase64File(dataUrl: String, fileName: String, mimeType: String?) {
                    Handler(Looper.getMainLooper()).post {
                        viewModel.saveBase64Download(dataUrl, fileName, mimeType)
                    }
                }
            }, "SdNextBridge")
        }
    }

    var loadedUrl by remember { mutableStateOf("") }
    var lastReloadToken by remember { mutableStateOf(-1) }
    var canGoBack by remember { mutableStateOf(false) }

    // Apply Desktop vs Mobile UA without destroying WebView state
    LaunchedEffect(state.config.desktopWebUiMode) {
        val desiredUa = if (state.config.desktopWebUiMode) DESKTOP_USER_AGENT else null
        if (webView.settings.userAgentString != desiredUa) {
            webView.settings.userAgentString = desiredUa
            webView.settings.textZoom = if (state.config.desktopWebUiMode) 90 else 100
            if (loadedUrl.isNotBlank() && state.webUiProbe == WebUiProbeState.READY) {
                webView.reload()
            }
        }
    }

    // Auto-fullscreen in landscape if enabled
    LaunchedEffect(isLandscape, state.config.autoHideBarInLandscape) {
        if (isLandscape && state.config.autoHideBarInLandscape) {
            viewModel.setFullscreen(true)
        } else if (!isLandscape) {
            viewModel.setFullscreen(false)
        }
    }

    DisposableEffect(webView, state.config.gradioAuth) {
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, pageUrl: String?) {
                super.onPageFinished(view, pageUrl)
                canGoBack = view?.canGoBack() == true
                view?.evaluateJavascript(BLOB_CAPTURE_JS, null)
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?
            ) {
                val auth = state.config.gradioAuth
                if (auth.contains(":")) {
                    val (u, p) = auth.split(":", limit = 2)
                    handler?.proceed(u, p)
                } else {
                    super.onReceivedHttpAuthRequest(view, handler, host, realm)
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                if (request?.isForMainFrame == true && errorResponse?.statusCode in listOf(502, 503, 504)) {
                    viewModel.startWebUiPolling()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    viewModel.startWebUiPolling()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val mimes = fileChooserParams?.acceptTypes
                    ?.filter { it.isNotBlank() }
                    ?.toTypedArray()
                    ?.ifEmpty { arrayOf("*/*") }
                    ?: arrayOf("*/*")
                fileChooserLauncher.launch(mimes)
                return true
            }
        }

        webView.setDownloadListener(DownloadListener { dlUrl, _, contentDisposition, mimeType, _ ->
            val fileName = URLUtil.guessFileName(dlUrl, contentDisposition, mimeType)
            if (dlUrl.startsWith("data:")) {
                viewModel.saveBase64Download(dlUrl, fileName, mimeType)
                return@DownloadListener
            }
            if (dlUrl.startsWith("blob:")) {
                val js = """
                    fetch("$dlUrl").then(r=>r.blob()).then(b=>{
                      var fr=new FileReader();
                      fr.onloadend=function(){window.SdNextBridge.saveBase64File(fr.result,"$fileName",b.type||"$mimeType");};
                      fr.readAsDataURL(b);
                    });
                """.trimIndent()
                webView.evaluateJavascript(js, null)
                return@DownloadListener
            }
            scope.launch(Dispatchers.IO) {
                val reqBuilder = Request.Builder().url(dlUrl)
                val cookies = CookieManager.getInstance().getCookie(dlUrl)
                if (!cookies.isNullOrBlank()) reqBuilder.header("Cookie", cookies)
                val auth = state.config.gradioAuth
                if (auth.contains(":")) {
                    val (u, p) = auth.split(":", limit = 2)
                    reqBuilder.header("Authorization", Credentials.basic(u, p))
                }
                runCatching {
                    downloadHttp.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val stream = resp.body?.byteStream() ?: error("Empty download")
                        GallerySaver.saveStream(context, stream, fileName, mimeType ?: "image/png").getOrThrow()
                    }
                }.onSuccess {
                    viewModel.emitToast("Saved $fileName to Pictures/SDNext")
                }.onFailure { err ->
                    viewModel.emitToast("Download failed: ${err.message}")
                }
            }
        })

        onDispose { }
    }

    // Load URL only when it changes or explicit reload is triggered
    LaunchedEffect(url, state.webUiProbe, state.webUiReloadToken) {
        if (url.isNotBlank() && (state.webUiProbe == WebUiProbeState.READY || state.webUiProbe == WebUiProbeState.AUTH_REQUIRED)) {
            if (loadedUrl != url || lastReloadToken != state.webUiReloadToken) {
                loadedUrl = url
                lastReloadToken = state.webUiReloadToken
                webView.loadUrl(url)
            }
        }
    }

    BackHandler(enabled = canGoBack || state.isWebUiFullscreen) {
        when {
            canGoBack -> webView.goBack()
            state.isWebUiFullscreen -> viewModel.setFullscreen(false)
        }
    }

    if (url.isBlank()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("No Active SD.Next Pod", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Launch a GPU pod from the Pods tab (or enter a direct pod URL) to open SD.Next right inside the app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = { viewModel.selectTab(MainTab.PODS) }) {
                    Text("Go to Pods")
                }
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = !state.isWebUiFullscreen) {
            Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        val activePod = state.activePod
                        Text(
                            activePod?.gpuDisplayName ?: "SD.Next WebUI",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        val costPart = activePod?.let { " • $${String.format("%.2f", it.costPerHr)}/hr" }.orEmpty()
                        Text(
                            "${state.webUiProbe.name}$costPart",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.webUiProbe == WebUiProbeState.READY) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { viewModel.openPodLogs() }) {
                            Icon(Icons.Default.Terminal, contentDescription = "Pod Logs")
                        }
                        IconButton(onClick = {
                            viewModel.updateConfig({ it.copy(desktopWebUiMode = !it.desktopWebUiMode) })
                        }) {
                            Icon(
                                if (state.config.desktopWebUiMode) Icons.Default.Computer else Icons.Default.Smartphone,
                                contentDescription = "Toggle Desktop Layout"
                            )
                        }
                        IconButton(onClick = { viewModel.forceReloadWebUi() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reload WebUI")
                        }
                        IconButton(onClick = { viewModel.setFullscreen(true) }) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen")
                        }
                        state.activePod?.takeIf { it.isRunning }?.let { pod ->
                            IconButton(onClick = { viewModel.stopPod(pod.id) }) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop Pod", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize()
            )

            // Booting / 502 overlay while pod installs dependencies & models
            if (state.webUiProbe != WebUiProbeState.READY && state.webUiProbe != WebUiProbeState.AUTH_REQUIRED) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            Text(
                                when (state.webUiProbe) {
                                    WebUiProbeState.UNREACHABLE -> "Connecting to RunPod Proxy..."
                                    else -> "Pod Booting & Initializing SD.Next..."
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        val podStatusPart = state.activePod?.let { "Pod: ${it.desiredStatus} • " }.orEmpty()
                        Text(
                            "${podStatusPart}Elapsed: ${state.bootElapsedSec}s • Auto-checking WebUI every 5s",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        state.currentPhaseSummary?.let { phase ->
                            Text(
                                phase,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        state.bootWarning?.let { warn ->
                            Surface(
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Text(
                                    warn,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        MiniBootLogBox(
                            lines = state.logLines,
                            isStreaming = state.isLogStreaming,
                            logStatus = state.logStatus,
                            logError = state.logError,
                            onExpandFullLogs = { viewModel.openPodLogs() },
                            onReconnect = { viewModel.reconnectLogs() },
                            height = if (isLandscape) 140.dp else 220.dp
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(onClick = { viewModel.forceReloadWebUi() }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Check Now")
                            }
                            OutlinedButton(onClick = { viewModel.openPodLogs() }) {
                                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Full Logs")
                            }
                            OutlinedButton(onClick = { viewModel.selectTab(MainTab.PODS) }) {
                                Icon(Icons.Default.Cloud, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pods")
                            }
                            state.activePod?.takeIf { it.isRunning }?.let { pod ->
                                OutlinedButton(onClick = { viewModel.stopPod(pod.id) }) {
                                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Stop", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            // Floating compact controls in Fullscreen / Landscape mode
            if (state.isWebUiFullscreen) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = { viewModel.openPodLogs() },
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        elevation = FloatingActionButtonDefaults.elevation(2.dp)
                    ) {
                        Icon(Icons.Default.Terminal, contentDescription = "Pod Logs")
                    }
                    SmallFloatingActionButton(
                        onClick = {
                            viewModel.updateConfig({ it.copy(desktopWebUiMode = !it.desktopWebUiMode) })
                        },
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        elevation = FloatingActionButtonDefaults.elevation(2.dp)
                    ) {
                        Icon(
                            if (state.config.desktopWebUiMode) Icons.Default.Computer else Icons.Default.Smartphone,
                            contentDescription = "Desktop/Mobile Layout"
                        )
                    }
                    SmallFloatingActionButton(
                        onClick = { viewModel.setFullscreen(false) },
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        elevation = FloatingActionButtonDefaults.elevation(2.dp)
                    ) {
                        Icon(Icons.Default.FullscreenExit, contentDescription = "Exit Fullscreen")
                    }
                }
            }
        }
    }
}
