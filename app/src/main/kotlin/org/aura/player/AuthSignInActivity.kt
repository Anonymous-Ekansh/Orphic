package org.aura.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aura.core.AuthStore
import org.aura.core.AuthVerificationResult
import org.aura.core.CookieTools
import org.aura.core.InnerTubeAuthClient
import org.json.JSONObject
import org.json.JSONTokener
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Isolated WebView sign-in activity for optional YouTube Music account connection.
 *
 * Security boundaries:
 * - No `@JavascriptInterface` native bridge is registered.
 * - Read-only `evaluateJavascript` extracts optional `VISITOR_DATA` / `DATASYNC_ID` tokens on `youtube.com`.
 * - File/content access and mixed content are disabled; navigation is restricted to HTTPS Google/YouTube hosts.
 * - Verified sessions are encrypted immediately into `AuthStore` (separate from `listening.json`).
 */
class AuthSignInActivity : ComponentActivity(), KoinComponent {
    private val authStore by inject<AuthStore>()
    private val authClient by inject<InnerTubeAuthClient>()
    private var webView: WebView? = null
    private var verifyJob: Job? = null
    private var probeJob: Job? = null
    @Volatile private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Orphic)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))

        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0b0c0e"))
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        }
        val closeButton = TextView(this).apply {
            text = "Close"
            setTextColor(Color.parseColor("#a6a8ae"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { finishCancelled() }
        }
        val titleView = TextView(this).apply {
            text = "Sign in to YouTube Music"
            setTextColor(Color.parseColor("#fafaf9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val spinnerBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(40))
        }
        val spinner = ProgressBar(this).apply {
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#b6ff3b"))
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }
        spinnerBox.addView(spinner)
        header.addView(closeButton)
        header.addView(titleView)
        header.addView(spinnerBox)

        val banner = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#fafaf9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#27292d"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16), dp(4), dp(16), dp(8))
            }
        }

        val view = createSignInWebView { nextTitle, isChecking, error ->
            runOnUiThread {
                titleView.text = nextTitle
                spinner.visibility = if (isChecking) View.VISIBLE else View.GONE
                banner.text = error.orEmpty()
                banner.visibility = if (error.isNullOrBlank()) View.GONE else View.VISIBLE
            }
        }
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        webView = view

        root.addView(header)
        root.addView(banner)
        root.addView(view)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val active = webView
                if (active != null && active.canGoBack() && spinner.visibility != View.VISIBLE) {
                    active.goBack()
                } else {
                    finishCancelled()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createSignInWebView(
        onStatus: (String, Boolean, String?) -> Unit,
    ): WebView {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        var capturedVisitor: String? = null
        var capturedSyncId: String? = null
        var lastAttemptedCookie: String? = null

        fun readMergedCookies(currentUrl: String?): String? {
            cookieManager.flush()
            val origins = linkedSetOf(
                "https://music.youtube.com",
                "https://www.youtube.com",
                "https://youtube.com",
            )
            currentUrl?.let { raw ->
                val uri = runCatching { Uri.parse(raw) }.getOrNull()
                val host = uri?.host?.lowercase()
                if (uri?.scheme == "https" && host != null && (host == "youtube.com" || host.endsWith(".youtube.com"))) {
                    origins.add("https://$host")
                }
            }
            val headers = origins.mapNotNull { cookieManager.getCookie(it) }
            val merged = CookieTools.merge(headers)
            return merged.takeIf { it.isNotEmpty() }?.let(CookieTools::format)
        }

        fun tryVerify(cookie: String) {
            if (finished || verifyJob?.isActive == true) return
            if (cookie == lastAttemptedCookie) return
            if (!CookieTools.hasAuthCookie(cookie)) return
            lastAttemptedCookie = cookie
            onStatus("Checking account…", true, null)
            verifyJob = lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    authClient.verifySession(
                        cookie = cookie,
                        visitorData = capturedVisitor,
                        dataSyncId = capturedSyncId,
                    )
                }
                if (finished) return@launch
                when (result) {
                    is AuthVerificationResult.Verified -> {
                        val saved = runCatching {
                            withContext(Dispatchers.IO) { authStore.save(result.session) }
                        }
                        if (saved.isSuccess) {
                            finished = true
                            setResult(RESULT_OK)
                            finish()
                        } else {
                            lastAttemptedCookie = null
                            onStatus("Sign in to YouTube Music", false, "Couldn’t store your session securely on this device.")
                        }
                    }
                    is AuthVerificationResult.Rejected -> {
                        lastAttemptedCookie = null
                        onStatus("Sign in to YouTube Music", false, result.message)
                    }
                }
            }
        }

        fun extractTokensAndVerify(view: WebView, url: String?) {
            val isYouTube = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
                ?.lowercase()
                ?.let { it == "youtube.com" || it.endsWith(".youtube.com") } == true
            if (!isYouTube || finished) return
            probeJob?.cancel()
            probeJob = lifecycleScope.launch {
                repeat(12) { attempt ->
                    if (finished) return@launch
                    view.evaluateJavascript(
                        """(function(){try{var c=window.ytcfg;if(c&&c.get){return JSON.stringify({v:c.get('VISITOR_DATA')||null,d:c.get('DATASYNC_ID')||null});}}catch(e){}return null;})()""",
                    ) { jsonResult ->
                        parseConfigSnippet(jsonResult)?.let { (v, d) ->
                            if (v != null) capturedVisitor = v
                            if (d != null) capturedSyncId = d
                        }
                    }
                    if (attempt >= 1) {
                        val cookie = readMergedCookies(view.url ?: url)
                        if (cookie != null && CookieTools.hasAuthCookie(cookie)) {
                            tryVerify(cookie)
                            if (verifyJob?.isActive == true || finished) return@launch
                        }
                    }
                    delay(450L)
                }
            }
        }

        return WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0b0c0e"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }
            cookieManager.setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    return uri.scheme != "https" || !CookieTools.isAllowedSignInHost(uri.host)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    extractTokensAndVerify(view, url)
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (view != null) extractTokensAndVerify(view, url)
                }
            }
            loadUrl(SIGN_IN_URL)
        }
    }

    private fun parseConfigSnippet(raw: String?): Pair<String?, String?>? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val inner = runCatching {
            JSONTokener(raw).nextValue() as? String
        }.getOrNull() ?: return null
        val obj = runCatching { JSONObject(inner) }.getOrNull() ?: return null
        val v = obj.optString("v").takeIf { CookieTools.cleanToken(it) != null }
        val d = CookieTools.normalizeDataSyncId(obj.optString("d"))
        return v to d
    }

    private fun finishCancelled() {
        if (finished) return
        finished = true
        setResult(RESULT_CANCELED)
        finish()
    }

    override fun onDestroy() {
        probeJob?.cancel()
        verifyJob?.cancel()
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val SIGN_IN_URL =
            "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"

        /** Clears YouTube/Google session cookies without logging the user out of Spotify. */
        fun clearSignInCookies() {
            val cookieManager = CookieManager.getInstance()
            val origins = listOf(
                "https://music.youtube.com",
                "https://www.youtube.com",
                "https://youtube.com",
                "https://accounts.google.com",
            )
            for (origin in origins) {
                val raw = cookieManager.getCookie(origin) ?: continue
                raw.split(';').forEach { part ->
                    val name = part.substringBefore('=').trim()
                    if (name.isNotEmpty()) {
                        cookieManager.setCookie(origin, "$name=; Max-Age=0; Path=/; Secure")
                        cookieManager.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.youtube.com; Secure")
                        cookieManager.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.google.com; Secure")
                    }
                }
            }
            cookieManager.flush()
        }
    }
}
