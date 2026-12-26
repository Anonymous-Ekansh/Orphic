package org.aura.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.*
import android.widget.*
import org.aura.core.YouTubeVideo

/** YouTube owns playback and controls. This activity never passes a video URI to Media3. */
class VideoActivity : Activity() {
    private lateinit var video: YouTubeVideo
    private lateinit var frame: FrameLayout
    private var player: WebView? = null
    private var fullView: View? = null
    private var fullscreen: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        video = YouTubeVideo.fromId(intent.getStringExtra("videoId").orEmpty()) ?: return finish()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                insets
            }
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        })
        bar.addView(Button(this).apply {
            text = "Open in YouTube ↗"
            setOnClickListener { open(Uri.parse(video.watchUrl)) }
        })
        root.addView(bar, MATCH_PARENT, WRAP_CONTENT)
        frame = FrameLayout(this)
        root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun open(uri: Uri) {
        if (uri.scheme != "https") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onStart() {
        super.onStart()
        if (!::frame.isInitialized) return
        frame.post {
            if (isFinishing || isDestroyed || !frame.isShown || player != null) return@post
            val minSize = 200 * resources.displayMetrics.density
            if (frame.width < minSize || frame.height < minSize || WebView.getCurrentWebViewPackage() == null) {
                open(Uri.parse(video.watchUrl))
                finish()
                return@post
            }
            val web = WebView(this)
            player = web
            web.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    open(request.url)
                    return true
                }
            }
            web.webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    if (fullscreen != null) return callback.onCustomViewHidden()
                    fullscreen = callback
                    fullView = view
                    window.addContentView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                }

                override fun onHideCustomView() = exitFullscreen()
            }
            frame.addView(web, MATCH_PARENT, MATCH_PARENT)
            web.loadUrl(video.embedUrl, mapOf("Referer" to "https://$packageName"))
        }
    }

    private fun exitFullscreen() {
        val callback = fullscreen ?: return
        fullscreen = null
        fullView?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        fullView = null
        callback.onCustomViewHidden()
    }

    override fun onPause() {
        player?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        player?.onResume()
    }

    override fun onStop() {
        exitFullscreen()
        player?.let {
            frame.removeView(it)
            it.destroy()
        }
        player = null
        super.onStop()
    }
}
