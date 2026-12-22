package com.nexus.player.share

import android.annotation.SuppressLint
import android.app.Activity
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

/**
 * Entry point for "Share → Nexus Player" (SPEC §25). Media links and files go to [MainActivity];
 * YouTube and Facebook page links play here in their official embeds. No stream extraction.
 */
class ShareActivity : Activity() {
    private var web: WebView? = null
    private var fullscreen: View? = null
    private var link: String? = null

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
                    runOnUiThread { if (!isDestroyed) embed(ShareTarget.Facebook(full), full) }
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

    @SuppressLint("SetJavaScriptEnabled")
    private fun embed(target: ShareTarget, original: String) {
        link = original
        web?.destroy()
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
            }
        }
        web = view
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // The button sits below the player, never over it (YouTube terms forbid overlays).
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(Button(this@ShareActivity).apply {
                text = "Not playing? Open in original app"
                isAllCaps = false
                minHeight = (48 * resources.displayMetrics.density).toInt()
                setTextColor(Color.parseColor("#00F2FE"))
                setBackgroundColor(Color.parseColor("#0F172A"))
                setOnClickListener { link?.let { open(Uri.parse(it)) } }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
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
        view.loadDataWithBaseURL(origin, ShareLink.embedHtml(target, origin), "text/html", "utf-8", null)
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
