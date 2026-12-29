package com.animo.app.youtube

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.animo.app.AppLog
import com.animo.app.net.webview.WindowSlot
import com.animo.app.net.webview.currentWindowHost
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Playback fallback for videos the InnerTube `player` call refuses.
 *
 * YouTube's public apps API answers "Sign in to confirm you're not a bot" for an increasing share
 * of videos and IPs — on Android that gate can also depend on the OkHttp TLS/HTTP fingerprint,
 * while YouTube's own Chromium network stack in the System WebView is treated as a real browser.
 * So when [YoutubeClient.playerInfo] fails, this loads the mobile watch page in the same kind of
 * throw-away, fully invisible System WebView the transport ladder already uses (1 px, transparent,
 * attached to the activity decor while it loads — no app UI is rendered in it and no JavaScript
 * bridge is registered) and, from that page's origin, runs the VISIONOS player request with the
 * page's visitor id (`X-Goog-Visitor-Id`). The answer carries plain `googlevideo` URLs (up to
 * 1080p) that go straight to the native Media3 player — the WebView never shows the video.
 *
 * If that request is refused too, the page's own player is nudged to start and the signed
 * `googlevideo.com/videoplayback` URLs it requests are captured instead, merged into the watch
 * page's format table by itag. Bounded by [timeoutMs], one WebView per resolve, destroyed in
 * `finally`, and every failure degrades to "no fallback" so the caller shows the original API error.
 */
class YoutubeWebResolver(
    context: Context,
    private val client: OkHttpClient,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {

    private val appContext: Context = context.applicationContext ?: context

    suspend fun resolve(videoId: String): YoutubeStreamInfo? {
        val info = withContext(Dispatchers.IO) { fetchWatchInfo(videoId) }
        val (pageStream, captured) = captureFromWebView(videoId, info)
        pageStream?.let { return it }
        if (captured.isEmpty()) return null
        val streamInfo = if (info != null) {
            YoutubeParsers.mergeCapturedUrls(info, captured)
        } else {
            YoutubeParsers.synthesizeCaptured(
                videoId = videoId,
                title = EMPTY,
                author = EMPTY,
                lengthSeconds = 0,
                thumbnailUrl = null,
                captured = captured,
            )
        }
        return streamInfo.takeIf { it.formats.isNotEmpty() }
    }

    /** The watch page's embedded player response, with format metadata but unsigned URLs. */
    private fun fetchWatchInfo(videoId: String): YoutubeStreamInfo? = runCatching {
        // A cookieless watch request can be answered with a bot-check page; one homepage hit
        // puts YouTube's visitor cookies into the shared cookie jar first.
        runCatching {
            val home = Request.Builder()
                .url("https://www.youtube.com/")
                .header("User-Agent", YoutubeClient.WEB_UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            client.newCall(home).execute().use { response -> response.body?.close() }
        }
        val request = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId&hl=en")
            .header("User-Agent", YoutubeClient.WEB_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val html = response.body?.string().orEmpty()
            val root = YoutubeParsers.extractPlayerResponse(html) ?: return@use null
            YoutubeParsers.parsePlayer(root, videoId, allowCiphered = true)
        }
    }.onFailure { AppLog.w("youtube: watch page fetch failed", it) }.getOrNull()

    /**
     * Loads the mobile watch page in an invisible WebView and returns either the VISIONOS player
     * response fetched from the page's Chromium origin (plain signed URLs, up to 1080p — the
     * reliable path), or the signed googlevideo URLs captured from the web player's own media
     * requests when that response is refused as well.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun captureFromWebView(
        videoId: String,
        info: YoutubeStreamInfo?,
    ): Pair<YoutubeStreamInfo?, Map<Int, CapturedUrl>> = withContext(Dispatchers.Main.immediate) {
        val captured = ConcurrentHashMap<Int, CapturedUrl>()
        val pageStream = AtomicReference<YoutubeStreamInfo?>(null)
        val visRefused = AtomicBoolean(false)
        val webView = try {
            newWebView()
        } catch (error: Throwable) {
            AppLog.w("youtube: webview unavailable for fallback", error)
            return@withContext (null to emptyMap<Int, CapturedUrl>())
        }
        val slot = WindowSlot(webView)
        try {
            runCatching { slot.attach(currentWindowHost()) }
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val url = request?.url?.toString() ?: return null
                    if (!url.contains("googlevideo.com/videoplayback")) return null
                    parseCaptured(url)?.let { (itag, hit) -> captured.putIfAbsent(itag, hit) }
                    return null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url == null || url.startsWith("about:")) return
                    view?.evaluateJavascript(PROBE_JS) { raw ->
                        AppLog.d("youtube: watch page probe=${raw?.take(180)}")
                    }
                    view?.evaluateJavascript(visionosFetchJs(videoId), null)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: android.webkit.WebResourceError?,
                ) {
                    AppLog.w(
                        "youtube: webview error ${error?.errorCode} main=${request?.isForMainFrame} ${request?.url?.host}",
                    )
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?,
                ): Boolean = true
            }
            webView.loadUrl("https://m.youtube.com/watch?v=$videoId&autoplay=1&hl=en")
            withTimeoutOrNull(timeoutMs) {
                var ticks = 0
                while (pageStream.get() == null && !hasPlayableSet(captured, info)) {
                    if (visRefused.get()) break
                    if (ticks % 2 == 0) {
                        runCatching {
                            webView.evaluateJavascript("window.__ytVis||''") { raw ->
                                if (pageStream.get() != null) return@evaluateJavascript
                                val payload = decodeJsString(raw) ?: return@evaluateJavascript
                                val root = runCatching {
                                    Json.parseToJsonElement(payload) as? JsonObject
                                }.getOrNull() ?: return@evaluateJavascript
                                if (root.containsKey("error")) {
                                    AppLog.w("youtube: web fetch failed ${root.toString().take(160)}")
                                    visRefused.set(true)
                                    return@evaluateJavascript
                                }
                                val parsed = runCatching {
                                    YoutubeParsers.parsePlayer(root, videoId)
                                }
                                val stream = parsed.getOrNull()
                                if (stream != null && stream.formats.isNotEmpty() &&
                                    stream.playback(null, false) != null
                                ) {
                                    pageStream.set(stream)
                                    AppLog.d(
                                        "youtube: web fetch player response OK (${stream.formats.size} formats)",
                                    )
                                } else {
                                    AppLog.w(
                                        "youtube: web fetch player refused: " +
                                            (parsed.exceptionOrNull()?.message ?: "no formats"),
                                    )
                                    visRefused.set(true)
                                }
                            }
                        }
                    }
                    // The page player sometimes waits for a gesture before fetching media; a muted
                    // play() from page JS is allowed by the WebSettings flag above.
                    if (ticks % 4 == 0) {
                        runCatching { webView.evaluateJavascript(NUDGE_PLAY_JS, null) }
                    }
                    ticks++
                    delay(POLL_MS)
                }
            }
            AppLog.d(
                "youtube: web fallback done fetch=${pageStream.get() != null} itags=${captured.keys.sorted()}",
            )
        } catch (error: Throwable) {
            AppLog.w("youtube: web fallback failed", error)
        } finally {
            runCatching { slot.detach() }
            release(webView)
        }
        pageStream.get() to captured.toMap()
    }

    /**
     * Runs the VISIONOS player request from inside the loaded m.youtube.com page, so it rides the
     * WebView's Chromium network stack and shared browser cookies. It fetches the watch page's
     * visitor id first (`X-Goog-Visitor-Id`), then stores a trimmed player response (only the
     * fields [YoutubeParsers.parsePlayer] reads) in `window.__ytVis`.
     */
    private fun visionosFetchJs(videoId: String): String =
        "(async function(){try{" +
            "var r=await fetch('https://m.youtube.com/watch?v=$videoId&hl=en',{credentials:'include'});" +
            "var html=await r.text();" +
            "var m=Array.from(html.matchAll(/\"VISITOR_DATA\":\"([^\"]+)\"/g)).map(function(x){return x[1]});" +
            "var visitor=m.sort(function(a,b){return b.length-a.length})[0]||'';" +
            "var ua='${YoutubeClient.VISIONOS_UA}';" +
            "var body={context:{client:{clientName:'VISIONOS',clientVersion:'${YoutubeClient.VISIONOS_VERSION}'," +
            "deviceMake:'Apple',deviceModel:'RealityDevice17,1',userAgent:ua,osName:'visionOS'," +
            "osVersion:'26.5.23O471',hl:'en',timeZone:'UTC',utcOffsetMinutes:0}},videoId:'$videoId'," +
            "playbackContext:{contentPlaybackContext:{html5Preference:'HTML5_PREF_WANTS'}}," +
            "contentCheckOk:true,racyCheckOk:true};" +
            "var pr=await fetch('https://www.youtube.com/youtubei/v1/player?prettyPrint=false'," +
            "{method:'POST',credentials:'include',headers:{'content-type':'application/json'," +
            "'X-YouTube-Client-Name':'101','X-YouTube-Client-Version':'${YoutubeClient.VISIONOS_VERSION}'," +
            "'X-Goog-Visitor-Id':visitor,'Origin':'https://www.youtube.com'},body:JSON.stringify(body)});" +
            "var d=await pr.json();var ps=d.playabilityStatus||{};" +
            "if(ps.status!=='OK'){window.__ytVis=JSON.stringify({playabilityStatus:ps});return;}" +
            "var pick=function(f){return {itag:f.itag,url:f.url,mimeType:f.mimeType,height:f.height," +
            "width:f.width,qualityLabel:f.qualityLabel,fps:f.fps,averageBitrate:f.averageBitrate," +
            "bitrate:f.bitrate,contentLength:f.contentLength}};" +
            "var sd=d.streamingData||{};var vd=d.videoDetails||{};" +
            "var th=((vd.thumbnail||{}).thumbnails||[]).slice(-1);" +
            "window.__ytVis=JSON.stringify({playabilityStatus:{status:ps.status}," +
            "videoDetails:{videoId:vd.videoId,title:vd.title,author:vd.author,channelId:vd.channelId," +
            "lengthSeconds:vd.lengthSeconds,isLive:vd.isLive,isLiveContent:vd.isLiveContent," +
            "thumbnail:{thumbnails:th}},streamingData:{formats:(sd.formats||[]).map(pick)," +
            "adaptiveFormats:(sd.adaptiveFormats||[]).map(pick),hlsManifestUrl:sd.hlsManifestUrl}});" +
            "}catch(e){window.__ytVis=JSON.stringify({error:String(e)})}})()"

    /** `evaluateJavascript` returns a JSON-encoded string; unwrap one layer. */
    private fun decodeJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null" || raw == "\"null\"") return null
        return runCatching { Json.parseToJsonElement(raw).jsonPrimitive.content }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(): WebView {
        runCatching { CookieManager.getInstance().setAcceptCookie(true) }
        val webView = WebView(appContext)
        // The System WebView's own UA, minus the `wv` marker: the Chromium engine keeps its real
        // version/platform client hints, matching this UA exactly, while the page no longer sees
        // an embedded-browser marker. A hardcoded desktop or mismatched Chrome version is what
        // gets the page bot-challenged.
        val baseUa = runCatching { WebSettings.getDefaultUserAgent(appContext) }
            .getOrNull()
            ?.replace("; wv", "")
            ?.takeIf { it.isNotBlank() }
            ?: MOBILE_UA
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = baseUa
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = false
            blockNetworkImage = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true) }
        webView.setBackgroundColor(Color.TRANSPARENT)
        webView.visibility = View.GONE
        webView.isFocusable = false
        webView.isClickable = false
        webView.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean = true
            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean = true
            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?,
            ): Boolean {
                result?.cancel()
                return true
            }
        }
        return webView
    }

    private fun release(webView: WebView) {
        runCatching {
            webView.stopLoading()
            webView.webViewClient = WebViewClient()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.removeAllViews()
            webView.destroy()
        }
    }

    private fun parseCaptured(url: String): Pair<Int, CapturedUrl>? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val itag = uri.getQueryParameter("itag")?.toIntOrNull() ?: return null
        val mime = uri.getQueryParameter("mime").orEmpty()
        return itag to CapturedUrl(url = stripRangeParams(url), mimeType = mime)
    }

    /**
     * Drops per-request range parameters (`range`, `rn`, `rbuf`): the signed URL stays valid for
     * the whole file and ExoPlayer issues its own `Range` header requests. Every other parameter
     * (`expire`, `sig`, `n`, `ip`, `lsig`, …) is what makes the URL playable and is kept verbatim.
     */
    private fun stripRangeParams(url: String): String {
        val queryStart = url.indexOf('?')
        if (queryStart < 0) return url
        val base = url.substring(0, queryStart)
        val query = url.substring(queryStart + 1)
        val kept = query.split('&').filterNot { part ->
            val key = part.substringBefore('=')
            key == "range" || key == "rn" || key == "rbuf"
        }
        return if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")
    }

    /**
     * Enough to start playing: a muxed rendition, or one video-only plus one audio-only track.
     * Metadata from the watch page classifies formats; unknown itags fall back to mime + a small
     * table of long-lived muxed itags.
     */
    private fun hasPlayableSet(
        captured: Map<Int, CapturedUrl>,
        info: YoutubeStreamInfo?,
    ): Boolean {
        if (captured.isEmpty()) return false
        val formats = info?.formats.orEmpty()
        var videoOnly = false
        var audioOnly = false
        for ((itag, hit) in captured) {
            val format = formats.firstOrNull { it.itag == itag }
            val kind = when {
                format != null -> when {
                    format.audioOnly -> 2
                    format.videoOnly -> 1
                    else -> 0
                }
                hit.mimeType.startsWith("audio/") -> 2
                itag in MUXED_ITAGS -> 0
                else -> 1
            }
            when (kind) {
                0 -> return true
                1 -> videoOnly = true
                2 -> audioOnly = true
            }
        }
        return videoOnly && audioOnly
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        const val POLL_MS = 250L
        const val EMPTY = ""

        /** Long-lived muxed (video+audio) itags, used when page metadata is unavailable. */
        val MUXED_ITAGS = setOf(17, 18, 22, 37, 38, 43, 44, 45, 46, 59, 78, 82, 83, 84, 85)

        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        /** title | playabilityStatus | reason | format counts + keys — for fallback diagnostics. */
        const val PROBE_JS: String =
            "(function(){try{" +
                "var r=window.ytInitialPlayerResponse||{};var p=r.playabilityStatus||{};var sd=r.streamingData||{};" +
                "var f=(sd.formats||[]).length;var a=(sd.adaptiveFormats||[]).length;" +
                "var all=(sd.formats||[]).concat(sd.adaptiveFormats||[]);" +
                "var keys=all.length?Object.keys(all[0]).join(','):'';" +
                "return (document.title||'')+' | '+(p.status||'')+' | '+(p.reason||'')+' | f='+f+' a='+a+' | '+keys" +
                "}catch(e){return 'probe-error'}})()"

        /** Asks the watch page's player to start (muted, so autoplay policy allows it). */
        const val NUDGE_PLAY_JS: String =
            "(function(){try{" +
                "var p=document.getElementById('movie_player');" +
                "if(p&&p.playVideo){try{p.mute&&p.mute()}catch(e){}p.playVideo()}" +
                "var v=document.querySelector('video');" +
                "if(v){try{v.muted=true}catch(e){}var r=v.play();if(r&&r.catch)r.catch(function(){})}" +
                "}catch(e){}})()"
    }
}
