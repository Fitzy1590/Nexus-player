package com.nexus.player.share

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** What a shared piece of text plays as (SPEC §25). Pure JVM so it is unit-testable. */
sealed interface ShareTarget {
    /** YouTube page link: official IFrame embed. */
    data class YouTube(val videoId: String, val startSeconds: Int) : ShareTarget
    /** Facebook video or Reel page link: official embedded video plugin. */
    data class Facebook(val url: String) : ShareTarget
    /** Anything else is handed to the native player as a media URL. */
    data class Direct(val url: String) : ShareTarget
}

object ShareLink {
    private val URL = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    private val TIME = Regex("""(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?""")

    fun parse(text: String?): ShareTarget? {
        val url = URL.find(text.orEmpty())?.value?.trimEnd('.', ',', ')', '!') ?: return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return ShareTarget.Direct(url)
        val host = uri.host?.lowercase() ?: return null
        return when {
            host == "youtu.be" || isDomain(host, "youtube.com") -> youtube(uri, host) ?: ShareTarget.Direct(url)
            host == "fb.watch" || isDomain(host, "facebook.com") -> ShareTarget.Facebook(url)
            else -> ShareTarget.Direct(url)
        }
    }

    private fun isDomain(host: String, domain: String) = host == domain || host.endsWith(".$domain")

    private fun youtube(uri: URI, host: String): ShareTarget.YouTube? {
        val query = uri.rawQuery.orEmpty().split('&').associate {
            it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
        }
        val path = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val id = when {
            host == "youtu.be" -> path.firstOrNull()
            path.firstOrNull() == "watch" -> query["v"]
            path.firstOrNull() in setOf("shorts", "live", "embed") -> path.getOrNull(1)
            else -> null
        }?.takeIf { VIDEO_ID.matches(it) } ?: return null
        return ShareTarget.YouTube(id, seconds(query["t"] ?: query["start"]))
    }

    /** `90`, `90s`, `1m30s`, `1h2m3s`; anything else is 0. */
    private fun seconds(t: String?): Int {
        val m = TIME.matchEntire(t.orEmpty()) ?: return 0
        val (h, min, s) = m.destructured
        return (h.toIntOrNull() ?: 0) * 3600 + (min.toIntOrNull() ?: 0) * 60 + (s.toIntOrNull() ?: 0)
    }

    /** `facebook.com/share/…` and `fb.watch` are short links; the embed plugin needs the address they redirect to. */
    fun isFacebookShortLink(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.host.equals("fb.watch", true) || uri.path.orEmpty().startsWith("/share/")
    }

    /**
     * The address the video plugin accepts, from a redirect [location]: tracking parameters dropped
     * (except the `v` video id), login walls unwrapped. Null when it leaves Facebook or is only the wall.
     */
    fun canonicalFacebook(location: String): String? {
        val uri = runCatching { URI(location) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.scheme != "https" || !isDomain(host, "facebook.com")) return null
        val query = uri.rawQuery.orEmpty().split('&')
        if (uri.path.orEmpty().startsWith("/login")) {
            val next = query.firstOrNull { it.startsWith("next=") } ?: return null
            return runCatching { URLDecoder.decode(next.substringAfter('='), "UTF-8") }.getOrNull()?.let(::canonicalFacebook)
        }
        val id = query.filter { q -> listOf("v=", "story_fbid=", "id=").any(q::startsWith) }.joinToString("&")
        return "https://$host${uri.rawPath}" + if (id.isEmpty()) "" else "?$id"
    }

    fun facebookEmbedUrl(url: String): String =
        "https://www.facebook.com/plugins/video.php?show_text=false&autoplay=true&href=" + URLEncoder.encode(url, "UTF-8")

    val EMBED_SPEEDS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

    fun nextSpeed(speed: Float): Float = EMBED_SPEEDS.firstOrNull { it > speed } ?: EMBED_SPEEDS.first()

    /** Largest box of [aspect] (width / height) inside the area; the whole area while the aspect is unknown. */
    fun fit(areaWidth: Int, areaHeight: Int, aspect: Float): Pair<Int, Int> = when {
        aspect <= 0f || areaHeight <= 0 -> areaWidth to areaHeight
        areaWidth > areaHeight * aspect -> (areaHeight * aspect).toInt() to areaHeight
        else -> areaWidth to (areaWidth / aspect).toInt()
    }

    /**
     * Run inside the Facebook plugin page, which is loaded as the top document so its `<video>` is reachable.
     * Starts it with sound and keeps the chosen speed; `nxSeek` / `nxRate` match the YouTube page's.
     */
    fun facebookScript(startSeconds: Double, speed: Float): String =
        """(function(){
var rate=$speed, start=$startSeconds, tries=0;
function v(){return document.querySelector('video')}
window.nxSeek=function(d){var e=v(); if(e) e.currentTime=Math.max(0,e.currentTime+d)};
window.nxRate=function(r){rate=r; var e=v(); if(e) e.playbackRate=r};
var t=setInterval(function(){var e=v(); if(++tries>40) clearInterval(t); if(!e) return; clearInterval(t);
e.addEventListener('playing',function(){e.playbackRate=rate});
function go(){if(start>0) e.currentTime=start; e.muted=false; e.playbackRate=rate; e.play()}
if(e.readyState>0) go(); else {e.addEventListener('loadedmetadata',go,{once:true}); e.play()}},250);
})()"""

    /** [appOrigin] is the Referer YouTube requires from a WebView: `https://<applicationId>`. */
    fun embedHtml(target: ShareTarget.YouTube, appOrigin: String): String {
        val src = "https://www.youtube.com/embed/${target.videoId}?autoplay=1&playsinline=1&start=${target.startSeconds}&enablejsapi=1&origin=$appOrigin"
            .replace("&", "&amp;")
        return """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000}iframe{border:0;width:100%;height:100%}</style>
<iframe id="p" src="$src" referrerpolicy="strict-origin-when-cross-origin" allow="autoplay; encrypted-media; fullscreen" allowfullscreen></iframe>
<script src="https://www.youtube.com/iframe_api"></script>
<script>var p,rate=1;function onYouTubeIframeAPIReady(){p=new YT.Player('p',{events:{onReady:function(){p.setPlaybackRate(rate);p.playVideo()}}})}
function nxSeek(d){if(p&&p.seekTo)p.seekTo(Math.max(0,p.getCurrentTime()+d),true)}
function nxRate(r){rate=r;if(p&&p.setPlaybackRate)p.setPlaybackRate(r)}</script>"""
    }
}
