package com.huanchengfly.tieba.post

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.huanchengfly.tieba.post.api.passport.BaiduQrLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class QrLoginCompletionTest {
    @SuppressLint("SetJavaScriptEnabled")
    @Test
    fun transientSuccessTriggersOneCloseWithoutRedirect() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val script = context.resources.openRawResource(R.raw.qr_login_completion)
            .bufferedReader().use { it.readText() }
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        val events = LinkedBlockingQueue<String>()
        lateinit var page: WebView
        instrumentation.runOnMainSync {
            page = WebView(context).apply {
                settings.blockNetworkLoads = true
                settings.javaScriptEnabled = true
                WebViewCompat.addWebMessageListener(
                    this, "TiebaLiteQrResult", BaiduQrLogin.allowedOrigins
                ) { _, message, _, mainFrame, _ ->
                    if (mainFrame) events.add(message.data.orEmpty())
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript(script, null)
                        view.evaluateJavascript(
                            """
                            const tip = document.querySelector('p')
                            tip.innerText = '登录失败'
                            setTimeout(() => {
                                TiebaLiteQrResult.postMessage('before')
                                tip.innerText = '已登录成功'
                                setTimeout(() => {
                                    tip.innerText = '登录成功'
                                    setTimeout(() => TiebaLiteQrResult.postMessage('after'), 50)
                                }, 50)
                            }, 50)
                            """.trimIndent(), null
                        )
                    }
                }
                // 本地模拟页面，禁止网络请求，无需扫码或授权真实账号。
                loadDataWithBaseURL(
                    "https://wappass.baidu.com/wp/", "<p>确认登录</p>",
                    "text/html", "UTF-8", null
                )
            }
        }
        try {
            assertEquals("before", events.poll(10, TimeUnit.SECONDS))
            assertEquals("confirmed", events.poll(5, TimeUnit.SECONDS))
            assertEquals("after", events.poll(5, TimeUnit.SECONDS))
            assertTrue(events.isEmpty())
        } finally {
            instrumentation.runOnMainSync { page.destroy() }
        }
    }
}
