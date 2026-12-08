package org.nama2.android.playalong

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.max
import org.nama2.android.R
import org.nama2.android.T

/**
 * Base da YouTube per il play-along, solo con il player incorporato ufficiale (IFrame Player API) in una WebView.
 * Il regolamento di YouTube non consente di estrarre o elaborare l'audio: non passa dal motore, quindi niente
 * tonalità, forma d'onda e mix con gli effetti. Restano i comandi che l'API ufficiale offre: play/pausa, salti,
 * posizione, velocità (0,25–2×), volume, e il loop A‑B realizzato con seekTo.
 */
class YouTubeController(private val context: Context, private val onMessage: (String) -> Unit) {
    var videoId by mutableStateOf<String?>(null); private set
    var ready by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var position by mutableDoubleStateOf(0.0); private set
    var duration by mutableDoubleStateOf(0.0); private set
    var rate by mutableFloatStateOf(1f); private set
    var volume by mutableIntStateOf(100); private set
    var loopA by mutableStateOf<Double?>(null); private set
    var loopB by mutableStateOf<Double?>(null); private set
    var loopOn by mutableStateOf(false); private set
    var skipStep by mutableIntStateOf(5); private set
    var error by mutableStateOf<String?>(null); private set
    var rates by mutableStateOf(DEFAULT_RATES); private set
    /** Ultime righe di diagnosi del lettore (rete, console della pagina, eventi): servono a capire perché non parte. */
    var detail by mutableStateOf(""); private set

    /** Pagina YouTube attiva al posto dei brani locali. */
    val active: Boolean get() = videoId != null

    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var pageLoaded = false
    private var pending: String? = null
    private var pendingStart = 0
    private val notes = ArrayDeque<String>()
    private val watchdog = Runnable {
        if (videoId != null && !ready && error == null) {
            error = T.s(R.string.youtube_player_isnt_responding)
            note("Nessuna risposta dopo ${WATCHDOG_MS / 1000} s")
            onMessage(error!!)
        }
    }

    private fun note(line: String) = main.post {
        notes.addLast(line.take(160))
        while (notes.size > 14) notes.removeFirst()
        detail = notes.joinToString("\n")
    }

    private fun startWatchdog() { main.removeCallbacks(watchdog); main.postDelayed(watchdog, WATCHDOG_MS) }

    // ------------------------------------------------------------------------------------ WebView

    /** La WebView resta viva anche se la pagina Player viene lasciata: la musica non si interrompe. */
    @SuppressLint("SetJavaScriptEnabled")
    fun view(ctx: Context): WebView {
        web?.let { w -> (w.parent as? ViewGroup)?.removeView(w); return w }
        val w = WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            addJavascriptInterface(Bridge(), "NamYt")
            // il lettore incorporato di YouTube vive in un iframe di un altro dominio: senza cookie di terze parti
            // (spenti di default nelle WebView) può non avviarsi
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    note("JS: ${m.message()} (riga ${m.lineNumber()})")
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                // il lettore resta sulla sua pagina: solo https e solo host di YouTube (niente link verso altrove)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    val ok = u.scheme == "https" && (u.host?.endsWith("youtube.com") == true || u.host?.endsWith("youtube-nocookie.com") == true)
                    if (!ok) note("Bloccato: ${u.host}")
                    return !ok
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    pageLoaded = true
                    note("Pagina caricata")
                    pending?.let { id -> pending = null; js("namLoad('$id',$pendingStart)") }
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, err: WebResourceError) {
                    note("Rete: ${request.url.host}${request.url.path?.take(30).orEmpty()} → ${err.errorCode} ${err.description}")
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
                    val h = request.url.host.orEmpty()
                    if (h.endsWith("youtube.com") || h.endsWith("youtube-nocookie.com") || h.endsWith("google.com"))
                        note("HTTP ${resp.statusCode}: $h${request.url.path?.take(30).orEmpty()}")
                }
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    note("Processo della WebView terminato")
                    error = T.s(R.string.androids_web_component_stopped_try)
                    web = null; pageLoaded = false
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.destroy()
                    return true
                }
            }
            loadDataWithBaseURL(ORIGIN, PAGE, "text/html", "utf-8", null)
        }
        web = w
        return w
    }

    private fun js(code: String) {
        val w = web ?: return
        main.post { w.evaluateJavascript(code, null) }
    }

    // ------------------------------------------------------------------------------------ comandi

    /** Apre un link incollato; false se non è un link YouTube riconosciuto. */
    fun open(link: String): Boolean {
        val id = YouTubeLink.videoId(link) ?: return false
        videoId = id
        error = null; ready = false; playing = false; position = 0.0; duration = 0.0
        loopA = null; loopB = null; loopOn = false
        pendingStart = YouTubeLink.startSeconds(link)
        notes.clear(); detail = ""
        note("Video $id")
        if (pageLoaded) js("namLoad('$id',$pendingStart)") else pending = id
        startWatchdog()
        return true
    }

    /** Ricarica il lettore da zero (stesso video). */
    fun retry() {
        val id = videoId ?: return
        error = null; ready = false; playing = false
        notes.clear(); detail = ""
        note("Nuovo tentativo")
        pending = id; pageLoaded = false
        val w = web
        if (w == null) release() else w.loadDataWithBaseURL(ORIGIN, PAGE, "text/html", "utf-8", null)
        startWatchdog()
    }

    /** Apre il video nell'app di YouTube (o nel browser): per quando il lettore incorporato non parte. */
    fun openExternally() {
        val id = videoId ?: return
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://youtu.be/$id" + if (pendingStart > 0) "?t=$pendingStart" else ""))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(i) } catch (e: Exception) { onMessage(T.s(R.string.no_app_can_open_link)) }
    }

    /** Lascia YouTube e torna ai brani locali. */
    fun close() {
        main.removeCallbacks(watchdog)
        js("namCmd('stop')")
        videoId = null; ready = false; playing = false; error = null
        loopA = null; loopB = null; loopOn = false
    }

    fun togglePlay() = js(if (playing) "namCmd('pause')" else "namCmd('play')")
    fun pause() { if (playing) js("namCmd('pause')") }
    fun seek(seconds: Double) {
        val t = seconds.coerceIn(0.0, max(0.0, duration))
        position = t
        js("namSeek($t)")
    }
    fun skip(direction: Int) = seek(position + direction * skipStep)
    fun chooseSkipStep(s: Int) { skipStep = s }
    fun chooseRate(r: Float) { rate = r; js("namRate($r)") }
    fun chooseVolume(v: Int) { volume = v.coerceIn(0, 100); js("namVol($volume)") }

    fun markA() { loopA = position; if (loopB != null && loopB!! <= position) loopB = null; updateLoopOn() }
    fun markB() { if (loopA != null && position > loopA!!) { loopB = position; updateLoopOn(); loopOn = true } }
    fun goToA() { loopA?.let { seek(it) } }
    fun toggleLoop() { if (loopA != null && loopB != null) loopOn = !loopOn }
    fun clearLoop() { loopA = null; loopB = null; loopOn = false }
    private fun updateLoopOn() { if (loopA == null || loopB == null) loopOn = false }

    fun release() {
        web?.let { w -> (w.parent as? ViewGroup)?.removeView(w); w.destroy() }
        web = null; pageLoaded = false
    }

    // ------------------------------------------------------------------------------------ pagina → app

    /** Chiamato dai thread della WebView: tutto passa dal thread principale. */
    private inner class Bridge {
        @JavascriptInterface fun onLog(msg: String) { note(msg) }
        @JavascriptInterface fun onReady(dur: Double, vol: Int, rs: String) = main.post {
            main.removeCallbacks(watchdog)
            ready = true; error = null; duration = dur; volume = vol
            val list = rs.split(',').mapNotNull { it.toFloatOrNull() }
            if (list.isNotEmpty()) rates = list
        }
        @JavascriptInterface fun onState(state: Int) = main.post {
            note("Stato del lettore: $state")
            playing = state == 1
            buffering = state == 3
            if (state == 0) playing = false // finito
        }
        @JavascriptInterface fun onTime(pos: Double, dur: Double) = main.post {
            position = pos
            if (dur > 0) duration = dur
            val a = loopA; val b = loopB
            if (loopOn && a != null && b != null && playing && pos >= b) { position = a; js("namSeek($a)") }
        }
        @JavascriptInterface fun onRate(r: Double) = main.post { rate = r.toFloat() }
        @JavascriptInterface fun onError(code: Int) = main.post {
            note("Errore del lettore: $code")
            main.removeCallbacks(watchdog)
            error = when (code) {
                2 -> T.s(R.string.link_not_valid)
                5 -> T.s(R.string.this_video_cant_be_played)
                100 -> T.s(R.string.video_not_found_or_made)
                101, 150 -> T.s(R.string.owner_doesnt_allow_playing_this)
                152, 153 -> T.s(R.string.youtube_rejected_embedded_player_error, code)
                else -> T.s(R.string.youtube_error_0, code)
            }
            playing = false
            onMessage(error!!)
        }
    }

    companion object {
        val DEFAULT_RATES = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        /** Origine con cui la pagina si presenta a YouTube (richiesta dai suoi termini per i lettori incorporati). */
        const val ORIGIN = "https://org.nama2.android/"
        private const val WATCHDOG_MS = 12_000L

        private val PAGE = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;inset:0;width:100%;height:100%}</style></head>
<body><div id="p"></div>
<script>
var player=null,wanted=null,created=null,startAt=0,timer=null,apiOk=false,isReady=false;
function log(m){ try{NamYt.onLog(String(m));}catch(e){} }
window.onerror=function(m,s,l){ log('Errore JS: '+m+' (riga '+l+')'); };
function make(){
  created=wanted;
  log('Creo il lettore per '+created);
  player=new YT.Player('p',{width:'100%',height:'100%',videoId:created,
    host:'https://www.youtube-nocookie.com',
    playerVars:{playsinline:1,autoplay:1,controls:0,rel:0,modestbranding:1,fs:0,iv_load_policy:3,disablekb:1,origin:'${ORIGIN.trimEnd('/')}',start:startAt},
    events:{
      onReady:function(){ isReady=true; log('Lettore pronto');
        NamYt.onReady(player.getDuration()||0,player.getVolume(),(player.getAvailablePlaybackRates()||[1]).join(','));
        if(wanted!==created){ player.loadVideoById({videoId:wanted,startSeconds:startAt}); } else { try{player.playVideo();}catch(e){} }
        timer=setInterval(function(){ if(player&&player.getCurrentTime)NamYt.onTime(player.getCurrentTime(),player.getDuration()||0); },100); },
      onStateChange:function(e){ NamYt.onState(e.data); },
      onPlaybackRateChange:function(e){ NamYt.onRate(e.data); },
      onError:function(e){ NamYt.onError(e.data); }
    }});
}
function namLoad(id,start){
  log('Richiesta video '+id);
  wanted=id; startAt=start||0;
  if(isReady){ player.loadVideoById({videoId:id,startSeconds:startAt}); }
  else if(apiOk&&!player){ make(); }
}
function namCmd(c){ if(!isReady)return; if(c==='play')player.playVideo(); else if(c==='pause')player.pauseVideo(); else if(c==='stop')player.stopVideo(); }
function namSeek(t){ if(isReady)player.seekTo(t,true); }
function namRate(r){ if(isReady)player.setPlaybackRate(r); }
function namVol(v){ if(isReady)player.setVolume(v); }
function onYouTubeIframeAPIReady(){
  log('API di YouTube caricata');
  apiOk=true;
  if(wanted&&!player){ make(); }
}
</script><script src="https://www.youtube.com/iframe_api" onerror="log('Script iframe_api non raggiungibile')"></script></body></html>
""".trimIndent()
    }
}
