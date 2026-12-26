package com.nexus.player.share

import com.nexus.player.R
import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.Configuration
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import com.nexus.player.MainActivity
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val MAX_REDIRECTS = 4
private const val DOUBLE_TAP_SEEK_S = 10

/**
 * Entry point for "Share → Nexus Player" (SPEC §25). Media links and files go to [MainActivity];
 * YouTube and Facebook page links play here in their official embeds. No stream extraction.
 */
class ShareActivity : Activity() {
    private var web: WebView? = null
    private var fullscreen: View? = null
    private var link: String? = null
    private var area: FrameLayout? = null
    private var reload: (() -> Unit)? = null // Facebook only: its plugin lays itself out once, at load
    private var speed = 1f
    private var startAt = 0.0
    private var aspect = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        ShareShortcut.used(this)
        @Suppress("DEPRECATION")
        val file = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        // content:// only: a file:// path from another app could point into our own private storage.
        if (file != null && file.scheme == "content") return native(file, intent.type, intent)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        when (val target = ShareLink.parse(text)) {
            null -> {
                Toast.makeText(this, "Nothing to play: no link or video in what was shared", Toast.LENGTH_LONG).show()
                finish()
            }
            is ShareTarget.Direct -> native(Uri.parse(target.url), null, intent)
            is ShareTarget.YouTube -> embed(target, "https://youtu.be/${target.videoId}")
            is ShareTarget.Facebook ->
                if (!ShareLink.isFacebookShortLink(target.url)) embed(target, target.url)
                else thread {
                    val full = redirectOf(target.url)
                    runOnUiThread { if (!isDestroyed && getIntent() === intent) embed(ShareTarget.Facebook(full), full) }
                }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class) // MainActivity is opt-in
    private fun native(uri: Uri, type: String?, source: Intent) {
        startActivity(
            Intent(Intent.ACTION_VIEW, null, this, MainActivity::class.java)
                .setDataAndType(uri, type?.takeIf { it.startsWith("video/") || it.startsWith("audio/") })
                .putExtra("title", source.getStringExtra(Intent.EXTRA_SUBJECT))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    /**
     * Follows a Facebook short link's redirects without reading any page. Facebook redirects plain clients
     * but answers browser-like agents (Android's default "Dalvik/… Android") with an error or login wall.
     */
    private fun redirectOf(url: String): String {
        var current = url
        runCatching {
            repeat(MAX_REDIRECTS) {
                val c = URL(current).openConnection() as HttpURLConnection
                val location = try {
                    c.instanceFollowRedirects = false
                    c.setRequestProperty("User-Agent", "NexusPlayer")
                    c.connectTimeout = 5_000
                    c.readTimeout = 5_000
                    c.getHeaderField("Location")
                } finally {
                    c.disconnect()
                }
                val next = location?.let { ShareLink.canonicalFacebook(URL(URL(current), it).toString()) }
                if (next == null || next == current) return current
                current = next
            }
        }
        return current
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun embed(target: ShareTarget, original: String) {
        link = original
        web?.destroy()
        speed = 1f
        startAt = 0.0
        aspect = 0f
        val view = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                // Tapping through (logo, "watch on …") leaves for the real app instead of browsing inside ours.
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (!r.isForMainFrame) return false
                    open(r.url)
                    return true
                }

                override fun onPageFinished(v: WebView, url: String) {
                    if (target !is ShareTarget.Facebook) return
                    v.evaluateJavascript(ShareLink.facebookScript(startAt, speed), null)
                    watchAspect(v)
                }
            }
        }
        web = view
        // Double-tap the left or right third to seek. YouTube's own player already does this.
        if (target is ShareTarget.Facebook) {
            val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (e.x < view.width / 3f) seek(-DOUBLE_TAP_SEEK_S)
                    else if (e.x > view.width * 2 / 3f) seek(DOUBLE_TAP_SEEK_S)
                    return true
                }
            })
            view.setOnTouchListener { _, e -> taps.onTouchEvent(e); false }
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // Controls sit below the player, never over it (YouTube terms forbid overlays).
        val holder = FrameLayout(this).apply { addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)) }
        area = holder
        val bar = LinearLayout(this).apply row@{
            setBackgroundColor(Color.parseColor("#14100D"))
            fun button(label: String, onClick: (Button) -> Unit) = Button(this@ShareActivity).apply {
                text = label
                isAllCaps = false
                typeface = resources.getFont(R.font.fraunces_text_600)
                minHeight = (48 * resources.displayMetrics.density).toInt()
                setTextColor(Color.parseColor("#F2A541"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { onClick(this) }
                this@row.addView(this, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            button("-10s") { seek(-DOUBLE_TAP_SEEK_S) }
            button("Speed 1×") {
                speed = ShareLink.nextSpeed(speed)
                it.text = "Speed ${speed.toString().removeSuffix(".0")}×"
                web?.evaluateJavascript("window.nxRate&&nxRate($speed)", null)
            }
            button("+10s") { seek(DOUBLE_TAP_SEEK_S) }
            button("Open app") { link?.let { open(Uri.parse(it)) } }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(holder, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, callback: CustomViewCallback) {
                fullscreen = v
                column.visibility = View.GONE
                root.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }

            override fun onHideCustomView() {
                fullscreen?.let(root::removeView)
                fullscreen = null
                column.visibility = View.VISIBLE
            }
        }
        setContentView(root)
        val origin = "https://$packageName"
        reload = null
        when (target) {
            is ShareTarget.YouTube -> view.loadDataWithBaseURL(origin, ShareLink.embedHtml(target, origin), "text/html", "utf-8", null)
            is ShareTarget.Facebook -> {
                val load = { view.loadUrl(ShareLink.facebookEmbedUrl(target.url), mapOf("Referer" to origin)) }
                reload = load
                load()
            }
            is ShareTarget.Direct -> error("direct links play natively")
        }
    }

    private fun seek(seconds: Int) {
        web?.evaluateJavascript("window.nxSeek&&nxSeek($seconds)", null)
    }

    /** The plugin zooms to the view's width, so size the view to the video's own shape once it is known. */
    private fun watchAspect(view: WebView, tries: Int = 20) {
        view.evaluateJavascript("(function(){var e=document.querySelector('video');return e&&e.videoHeight?e.videoWidth/e.videoHeight:0})()") { r ->
            if (view !== web) return@evaluateJavascript
            val found = r.toFloatOrNull() ?: 0f
            if (found <= 0f) {
                if (tries > 0) view.postDelayed({ if (view === web) watchAspect(view, tries - 1) }, 500)
            } else if (aspect == 0f) {
                aspect = found
                resize()
            }
        }
    }

    /** Fits the view to the screen and, if that changed its size, reloads at the same position. */
    private fun resize() {
        val view = web ?: return
        val holder = area ?: return
        val load = reload ?: return
        holder.post {
            val (w, h) = ShareLink.fit(holder.width, holder.height, aspect)
            if (view !== web || (w == view.width && h == view.height)) return@post
            view.evaluateJavascript("(function(){var e=document.querySelector('video');return e?e.currentTime:0})()") { r ->
                if (view !== web) return@evaluateJavascript
                startAt = r.toDoubleOrNull() ?: 0.0
                view.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
                view.post(load)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Wait for the rotated layout before measuring.
        area?.let { holder -> holder.post { holder.post { resize() } } }
    }

    private fun open(uri: Uri) {
        if (uri.scheme != "https" && uri.scheme != "http") return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            .onFailure { Toast.makeText(this, "No app can open this link", Toast.LENGTH_LONG).show() }
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
    }

    // No background playback for embeds (YouTube terms).
    override fun onPause() {
        web?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
