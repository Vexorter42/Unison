package com.musichub.vk

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Displays VK's own verification page and accepts its success token only from VK origins. */
class VkChallengeActivity : ComponentActivity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)
        if (url == null || !isTrustedVkChallenge(url) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root.addView(TextView(this).apply { text = "Подтверждение ВКонтакте"; textSize = 18f; setPadding(20, 16, 20, 16) })
        val view = WebView(this)
        web = view
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.allowFileAccess = false
        view.settings.allowContentAccess = false
        view.settings.userAgentString = view.settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\S+\s"""), "")
        installVkChallengeBridge(view) { token ->
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_SUCCESS, token))
            finish()
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !isTrustedVkChallenge(request.url.toString())
        }
        root.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        view.loadUrl(url)
    }

    override fun onDestroy() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "challenge_url"
        const val EXTRA_SUCCESS = "success_token"
    }
}

/** Hooks only VK origins; the result remains in memory and is never logged. */
internal fun installVkChallengeBridge(view: WebView, onSuccess: (String) -> Unit) {
    val origins = setOf("https://vk.com", "https://*.vk.com")
    WebViewCompat.addWebMessageListener(view, "unisonVkChallenge", origins) { _, message, sourceOrigin, _, _ ->
        val token = message.data
        if (isTrustedVkChallenge(sourceOrigin.toString()) && token != null && token.isNotBlank() && token.length <= 4096) onSuccess(token)
    }
    WebViewCompat.addDocumentStartJavaScript(view, VK_CHALLENGE_SCRIPT, origins)
}

private val VK_CHALLENGE_SCRIPT = """
            (() => {
              const original = window.fetch;
              window.fetch = async function(...args) {
                const response = await original.apply(this, args);
                try {
                  const target = new URL(args[0] instanceof Request ? args[0].url : String(args[0]), location.href);
                  if (target.protocol === 'https:' && target.hostname === 'api.vk.com' && target.pathname === '/method/captchaNotRobot.check') {
                    response.clone().json().then(data => {
                      if (data?.response?.status === 'OK' && typeof data.response.success_token === 'string') {
                        window.unisonVkChallenge.postMessage(data.response.success_token);
                      }
                    }).catch(() => {});
                  }
                } catch (_) {}
                return response;
              };
            })();
""".trimIndent()
