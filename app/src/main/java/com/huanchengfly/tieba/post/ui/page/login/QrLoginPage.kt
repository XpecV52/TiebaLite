package com.huanchengfly.tieba.post.ui.page.login

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.withResumed
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.huanchengfly.tieba.post.R
import com.huanchengfly.tieba.post.api.passport.BaiduQrLogin
import com.huanchengfly.tieba.post.ui.widgets.compose.BackNavigationIcon
import com.huanchengfly.tieba.post.ui.widgets.compose.MyScaffold
import com.huanchengfly.tieba.post.ui.widgets.compose.Toolbar
import com.huanchengfly.tieba.post.utils.AccountUtil
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DecoderFactory
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.delay

@Destination
@Composable
fun QrLoginPage(navigator: DestinationsNavigator) {
    val account = AccountUtil.LocalAccount.current
    val haptic = LocalHapticFeedback.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(closing) {
        if (closing) lifecycle.withResumed { navigator.navigateUp() }
    }
    MyScaffold(
        topBar = {
            Toolbar(
                title = stringResource(R.string.title_qr_login),
                navigationIcon = { BackNavigationIcon { closing = true } }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            if (account == null) {
                Text(stringResource(R.string.text_login_first))
                return@Box
            }
            // 扫码结果只保留在当前页面，不能写入导航参数、日志或保存的页面状态。
            key(account.id) {
                var target by remember { mutableStateOf<String?>(null) }
                var error by remember { mutableStateOf<Int?>(null) }
                var proceed by remember { mutableStateOf(false) }
                val url = target
                val message = error
                when {
                    message != null -> ScanPrompt(
                        stringResource(message), stringResource(R.string.btn_qr_retry)
                    ) {
                        target = null
                        proceed = false
                        error = null
                    }
                    url == null -> LoginScanner(
                        onResult = { raw ->
                            target = BaiduQrLogin.parse(raw)
                            if (target == null) error = R.string.tip_qr_invalid
                            else haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onCameraError = { error = R.string.tip_qr_camera_unavailable }
                    )
                    !proceed -> ScanPrompt(
                        stringResource(R.string.tip_qr_confirm, account.nameShow ?: account.name),
                        stringResource(R.string.btn_qr_confirm)
                    ) { proceed = true }
                    else -> BaiduConfirmation(
                        url = url,
                        onClose = { closing = true },
                        onError = { error = R.string.tip_qr_error }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanPrompt(message: String, action: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(message, textAlign = TextAlign.Center)
        Button(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun LoginScanner(onResult: (String) -> Unit, onCameraError: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun canUseCamera() = ContextCompat.checkSelfPermission(
        context, Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED

    var allowed by remember { mutableStateOf(canUseCamera()) }
    var resumed by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
    }
    LaunchedEffect(Unit) {
        if (!allowed) permission.launch(Manifest.permission.CAMERA)
    }
    val scanner = remember {
        DecoratedBarcodeView(context).apply {
            setStatusText("")
            barcodeView.cameraSettings.isContinuousFocusEnabled = true
            barcodeView.marginFraction = 0.035
            decoderFactory = DecoderFactory { LoginQrDecoder(it) }
            barcodeView.addStateListener(object : CameraPreview.StateListener {
                override fun cameraError(error: Exception) = onCameraError()
                override fun previewSized() = Unit
                override fun previewStarted() = Unit
                override fun previewStopped() = Unit
                override fun cameraClosed() = Unit
            })
            decodeSingle { onResult(it.text) }
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    allowed = canUseCamera()
                    resumed = true
                }
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (allowed) {
        var showHint by remember { mutableStateOf(false) }
        if (resumed) {
            DisposableEffect(scanner) {
                scanner.resume()
                onDispose { scanner.pause() }
            }
            LaunchedEffect(scanner) {
                showHint = false
                delay(4000L)
                showHint = true
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory = { scanner }, modifier = Modifier.fillMaxSize())
            Text(
                stringResource(R.string.tip_qr_scan),
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 48.dp)
            )
            if (showHint) {
                Text(
                    stringResource(R.string.tip_qr_distance),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = 64.dp)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(12.dp)
                )
            }
        }
    } else {
        ScanPrompt(stringResource(R.string.tip_qr_camera), stringResource(R.string.title_settings)) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BaiduConfirmation(url: String, onClose: () -> Unit, onError: () -> Unit) {
    val account = AccountUtil.LocalAccount.current ?: return
    val cookies = CookieManager.getInstance()
    var ready by remember(url) { mutableStateOf(false) }
    var loading by remember(url) { mutableStateOf(true) }
    var active by remember(url) { mutableStateOf(true) }
    val resources = LocalContext.current.resources
    val observerScript = remember(resources) {
        resources.openRawResource(R.raw.qr_login_completion).bufferedReader().use { it.readText() }
    }
    val supportsMessages = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }

    fun close(view: WebView) {
        if (!active || !BaiduQrLogin.isAllowedNavigation(view.url.orEmpty())) return
        active = false
        onClose()
    }

    fun fail() {
        if (!active) return
        active = false
        onError()
    }

    DisposableEffect(url) {
        onDispose { active = false }
    }
    LaunchedEffect(url, loading) {
        if (loading) {
            delay(20_000L)
            if (loading) fail()
        }
    }
    LaunchedEffect(url) {
        // 仅向固定的百度域名同步当前账号，避免切换账号后使用上一次的网页会话。
        val origin = "https://wappass.baidu.com/"
        val current = AccountUtil.parseCookie(cookies.getCookie(origin).orEmpty())["BDUSS"]
        if (account.bduss.isBlank() || !BaiduQrLogin.isAllowedNavigation(url)) fail()
        else if (current == account.bduss) ready = true
        else cookies.setCookie(origin, AccountUtil.getBdussCookie(account.bduss) + "; Secure") {
            if (active) {
                if (it) ready = true else fail()
            }
        }
    }
    if (!ready) {
        Text(stringResource(R.string.text_please_wait))
        return
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        cacheMode = WebSettings.LOAD_NO_CACHE
                    }
                    // 百度有时仅在原页面短暂提示登录成功，地址不会变化。
                    if (supportsMessages) {
                        WebViewCompat.addWebMessageListener(
                            this, "TiebaLiteQrResult", BaiduQrLogin.allowedOrigins
                        ) { view, message, _, mainFrame, _ ->
                            if (mainFrame && message.type == WebMessageCompat.TYPE_STRING &&
                                message.data == "confirmed"
                            ) close(view)
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onCloseWindow(window: WebView) = close(window)
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView, request: WebResourceRequest
                        ): Boolean {
                            val blocked = !BaiduQrLogin.isAllowedNavigation(request.url.toString())
                            if (blocked && request.isForMainFrame) fail()
                            return blocked
                        }

                        @Deprecated("Required for Android 5 and 6")
                        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                            // 旧接口无法区分子框架，交给主文档回调及加载超时判断是否报错。
                            return !BaiduQrLogin.isAllowedNavigation(url)
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            if (!active) return
                            if (!BaiduQrLogin.isAllowedNavigation(url)) {
                                view.stopLoading()
                                fail()
                            } else {
                                loading = true
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            if (!active || view.url != url || !BaiduQrLogin.isAllowedNavigation(url)) return
                            loading = false
                            view.evaluateJavascript(observerScript, null)
                        }

                        override fun onReceivedHttpError(
                            view: WebView, request: WebResourceRequest, response: WebResourceResponse
                        ) {
                            if (request.isForMainFrame) fail()
                        }

                        override fun onReceivedError(
                            view: WebView, request: WebResourceRequest, error: WebResourceError
                        ) {
                            if (request.isForMainFrame) fail()
                        }

                        @Deprecated("Required for Android 5")
                        override fun onReceivedError(
                            view: WebView, errorCode: Int, description: String?, failingUrl: String?
                        ) {
                            fail()
                        }
                    }
                    loadUrl(url)
                }
            },
            onRelease = {
                active = false
                if (supportsMessages) {
                    WebViewCompat.removeWebMessageListener(it, "TiebaLiteQrResult")
                }
                it.webChromeClient = null
                it.webViewClient = WebViewClient()
                it.stopLoading()
                it.destroy()
            }
        )
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}
