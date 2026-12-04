package com.musichub.vk

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** Native view hierarchy: Android 17 can draw a black WebView when hosted by Compose. */
class VkBrowserActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MUSIC = "music"
        const val EXTRA_TOKEN = "token"
        private const val MUSIC_URL = "https://vk.com/audio"
    }

    private var webView: WebView? = null
    private var completed = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val music = intent.getBooleanExtra(EXTRA_MUSIC, false)
        val startUrl = if (music) MUSIC_URL else VkApi.OAUTH_URL
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val back = Button(this).apply { text = "Назад"; setOnClickListener { goBack() } }
        val title = TextView(this).apply {
            text = if (music) "ВК Музыка · тест" else "Вход во ВКонтакте"
            textSize = 17f
            setPadding(12, 0, 8, 0)
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val browser = Button(this).apply {
            text = "Браузер"
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(startUrl))) }
                    .onFailure { Toast.makeText(this@VkBrowserActivity, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show() }
            }
        }
        header.addView(back)
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        header.addView(browser)
        root.addView(header)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 4))
        val web = WebView(this).apply {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.userAgentString = if (music) {
                val chrome = Regex("Chrome/([0-9.]+)").find(settings.userAgentString)?.groupValues?.get(1) ?: "120.0.0.0"
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
            } else settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\S+\s"""), "")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!music && completeIfCallback(request.url.toString())) return true
                    return request.url.scheme != "https"
                }
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (!music) completeIfCallback(url)
                }
                override fun onPageFinished(view: WebView, url: String) { CookieManager.getInstance().flush() }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) Toast.makeText(this@VkBrowserActivity, "Страница не загрузилась: ${error.description}", Toast.LENGTH_LONG).show()
                }
            }
        }
        webView = web
        root.addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        web.loadUrl(startUrl)
    }

    private fun completeIfCallback(url: String): Boolean {
        val token = vkOAuthToken(url) ?: return false
        if (!completed) {
            completed = true
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_TOKEN, token))
            finish()
        }
        return true
    }

    private fun goBack() {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else finish()
    }

    override fun onDestroy() {
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }
}
