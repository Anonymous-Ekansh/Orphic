package org.aura.player

import android.annotation.SuppressLint
import android.content.res.ColorStateList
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
import org.aura.core.SpotifyAuthStore
import org.aura.core.SpotifyConnectClient
import org.aura.core.SpotifyCookieTools
import org.aura.core.SpotifyVerificationResult
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Isolated WebView sign-in activity for optional Spotify account connection.
 *
 * Mirrors [AuthSignInActivity]'s exact security model:
 * - No `@JavascriptInterface` native bridge is registered.
 * - File/content access and mixed content are disabled.
 * - Navigation is restricted to HTTPS Spotify and supported SSO hosts.
 * - Verified sessions are encrypted immediately into `SpotifyAuthStore` (separate from `listening.json`).
 */
class SpotifySignInActivity : ComponentActivity(), KoinComponent {
    private val spotifyAuthStore by inject<SpotifyAuthStore>()
    private val spotifyConnect by inject<SpotifyConnectClient>()
    private var webView: WebView? = null
    private var verifyJob: Job? = null
    private var probeJob: Job? = null
    @Volatile private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Orphic)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))

        val dp = { v: Int ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0b0c0e"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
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
            text = "Sign in to Spotify"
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
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#b6ff3b"))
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
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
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
        var lastAttemptedSpDc: String? = null

        fun readSpDc(currentUrl: String?): String? {
            cookieManager.flush()
            val origins = linkedSetOf(
                "https://open.spotify.com",
                "https://accounts.spotify.com",
                "https://spotify.com",
            )
            currentUrl?.let { raw ->
                val uri = runCatching { Uri.parse(raw) }.getOrNull()
                val host = uri?.host?.lowercase()
                if (uri?.scheme == "https" && host != null && (host == "spotify.com" || host.endsWith(".spotify.com"))) {
                    origins.add("https://$host")
                }
            }
            val headers = origins.mapNotNull { cookieManager.getCookie(it) }
            return SpotifyCookieTools.extractSpDc(headers)
        }

        fun tryVerify(spDc: String) {
            if (finished || verifyJob?.isActive == true) return
            if (spDc == lastAttemptedSpDc) return
            lastAttemptedSpDc = spDc
            onStatus("Checking account…", true, null)
            verifyJob = lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    spotifyConnect.verifySession(spDc)
                }
                if (finished) return@launch
                when (result) {
                    is SpotifyVerificationResult.Verified -> {
                        val saved = runCatching {
                            withContext(Dispatchers.IO) { spotifyAuthStore.save(result.session) }
                        }
                        if (saved.isSuccess) {
                            finished = true
                            setResult(RESULT_OK)
                            finish()
                        } else {
                            lastAttemptedSpDc = null
                            onStatus("Sign in to Spotify", false, "Couldn’t store your session securely on this device.")
                        }
                    }
                    is SpotifyVerificationResult.Rejected -> {
                        lastAttemptedSpDc = null
                        onStatus("Sign in to Spotify", false, result.message)
                    }
                }
            }
        }

        fun pollForSession(view: WebView, url: String?) {
            val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }?.lowercase()
            val isSpotify = host == "open.spotify.com" || host == "accounts.spotify.com" || host?.endsWith(".spotify.com") == true
            if (!isSpotify || finished) return
            probeJob?.cancel()
            probeJob = lifecycleScope.launch {
                repeat(12) {
                    if (finished) return@launch
                    val spDc = readSpDc(view.url ?: url)
                    if (spDc != null) {
                        tryVerify(spDc)
                        if (verifyJob?.isActive == true || finished) return@launch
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
                    return uri.scheme != "https" || !SpotifyCookieTools.isAllowedSignInHost(uri.host)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    pollForSession(view, url)
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (view != null) pollForSession(view, url)
                }
            }
            loadUrl(SIGN_IN_URL)
        }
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
            "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

        /** Clears Spotify session cookies without logging the user out of YouTube Music. */
        fun clearSignInCookies() {
            val cookieManager = CookieManager.getInstance()
            val origins = listOf(
                "https://open.spotify.com",
                "https://accounts.spotify.com",
                "https://spotify.com",
            )
            for (origin in origins) {
                val raw = cookieManager.getCookie(origin) ?: continue
                raw.split(';').forEach { part ->
                    val name = part.substringBefore('=').trim()
                    if (name.isNotEmpty()) {
                        cookieManager.setCookie(origin, "$name=; Max-Age=0; Path=/; Secure")
                        cookieManager.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.spotify.com; Secure")
                    }
                }
            }
            cookieManager.flush()
        }
    }
}
