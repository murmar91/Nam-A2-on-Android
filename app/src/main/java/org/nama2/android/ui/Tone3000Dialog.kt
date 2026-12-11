package org.nama2.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import org.nama2.android.tone.ModelDownload
import org.nama2.android.tone.TagCategory
import org.nama2.android.tone.ModelImportException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nama2.android.R
import org.nama2.android.T

/** Ponte JS → app per i download "blob:" (il browser integrato non li può scaricare da solo). */
private class BlobBridge(private val onData: (ByteArray) -> Unit, private val onFail: (String) -> Unit) {
    @JavascriptInterface
    fun data(base64: String) {
        if (base64.length > ModelDownload.MAX_BYTES * 2) { onFail(T.s(R.string.file_too_large)); return }
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) onFail(T.s(R.string.downloaded_file_empty)) else onData(bytes)
    }

    @JavascriptInterface
    fun fail(message: String) = onFail(message)
}

/**
 * Tag della pagina del profilo, come li mostra il sito (collegamenti verso le pagine dei tag). Pagina senza tag = elenco vuoto.
 * Si legge solo il testo dei collegamenti: nessun dato esce dall'app.
 */
private const val TAGS_SCRIPT = "(function(){var o=[];document.querySelectorAll('a[href*=\"/tags/\"],a[href*=\"tags=\"],a[href*=\"tag=\"]')" +
    ".forEach(function(a){var t=(a.textContent||'').trim();if(t&&t.length<40&&o.indexOf(t)<0)o.push(t);});return JSON.stringify(o);})()"

/** Immagine del profilo: quella che la pagina dichiara per le anteprime (og:image / twitter:image). Solo https. */
private const val IMAGE_SCRIPT = "(function(){var m=document.querySelector('meta[property=\"og:image\"],meta[name=\"og:image\"],meta[name=\"twitter:image\"],meta[property=\"twitter:image\"]');" +
    "var u=m?m.getAttribute('content'):'';return u||'';})()"

private fun parseImageUrl(js: String?): String? {
    val u = runCatching { org.json.JSONTokener(js ?: "").nextValue() as? String }.getOrNull()?.trim() ?: return null
    return u.takeIf { it.startsWith("https://", ignoreCase = true) && it.length < 600 }
}

/** Miniatura JPEG (lato massimo 256 px) dell'immagine scaricata; null se non è un'immagine leggibile. */
private fun makeThumbnail(bytes: ByteArray): ByteArray? {
    if (bytes.isEmpty() || bytes.size > 12 * 1024 * 1024) return null
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    if (o.outWidth <= 0 || o.outHeight <= 0) return null
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 256) sample *= 2
    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scale = 256f / maxOf(bmp.width, bmp.height)
    val out = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
    val bos = java.io.ByteArrayOutputStream()
    out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, bos)
    return bos.toByteArray()
}

private fun parseTags(js: String?): List<String> {
    // evaluateJavascript restituisce una stringa JSON che contiene a sua volta il JSON dell'elenco
    val inner = runCatching { org.json.JSONTokener(js ?: "").nextValue() as? String }.getOrNull() ?: return emptyList()
    val arr = runCatching { org.json.JSONArray(inner) }.getOrNull() ?: return emptyList()
    return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
}

private fun blobScript(url: String): String {
    val safe = url.replace("\\", "\\\\").replace("'", "\\'")
    return "(function(){var x=new XMLHttpRequest();x.open('GET','$safe');x.responseType='blob';" +
        "x.onload=function(){var r=new FileReader();r.onloadend=function(){" +
        "var s=String(r.result||'');NamBridge.data(s.substring(s.indexOf(',')+1));};r.readAsDataURL(x.response);};" +
        "x.onerror=function(){NamBridge.fail('');};x.send();})();"
}

/**
 * Finestra a tutto schermo con il sito TONE3000. Appena parte un download (file .nam o .zip che
 * lo contiene) il file viene scaricato con la sessione del browser e caricato sullo slot [slot].
 * Se lo zip contiene più modelli (o IR) si salva l'intera cartella nella libreria, col nome del profilo.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Tone3000Dialog(host: PlayerHost, slot: Int) {
    val t = LocalNeu.current
    val scope = rememberCoroutineScope()
    val main = remember { Handler(Looper.getMainLooper()) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // il ponte JS accetta dati solo per un download "blob:" partito da qui (non da una pagina qualsiasi)
    var awaitingBlob by remember { mutableStateOf(false) }
    // categorie strumento ricavate dai tag della pagina da cui parte il download (vuote se il sito non ne mostra)
    var pageCategories by remember { mutableStateOf<Set<org.nama2.android.tone.LibCategory>>(emptySet()) }

    // indirizzo dell'immagine del profilo, letto dalla pagina da cui parte il download
    var pageImageUrl by remember { mutableStateOf<String?>(null) }

    val close: () -> Unit = { host.tone3000Slot = -1 }

    val finish: (ByteArray, String) -> Unit = { bytes, name ->
        try {
            val found = ModelDownload.extract(bytes, name)
            val imgUrl = pageImageUrl
            val cats = pageCategories
            scope.launch {
                // l'immagine del profilo (se la pagina ne ha una) si scarica senza cookie; se non riesce si importa senza
                val image = imgUrl?.let { u ->
                    withContext(Dispatchers.IO) { runCatching { makeThumbnail(ModelDownload.fetch(u, null, { null }, null)) }.getOrNull() }
                }
                if (found.size == 1) {
                    if (found[0].ir) host.importIr(slot, found[0].name, found[0].bytes, cats, image) else host.importModel(slot, found[0].name, found[0].bytes, cats, image)
                } else {
                    // più file nello stesso download: si tiene l'intera cartella, col nome del profilo
                    host.importProfile(slot, ModelDownload.profileName(name), found, cats, image)
                }
                close()
            }
        } catch (e: ModelImportException) {
            status = e.message
        }
        busy = false
    }
    val fail: (String) -> Unit = { msg -> status = msg; busy = false }

    val startDownload: (String, String?, String?, String?) -> Unit = { url, userAgent, disposition, referer ->
        if (!busy) {
            busy = true
            status = T.s(R.string.downloading_model)
            if (url.startsWith("blob:")) {
                awaitingBlob = true
                web?.evaluateJavascript(blobScript(url), null)
            } else {
                val cookies = CookieManager.getInstance()
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching { ModelDownload.fetch(url, userAgent, { u -> cookies.getCookie(u) }, referer) }
                    }
                    r.fold(
                        { bytes -> finish(bytes, ModelDownload.fileName(disposition, url)) },
                        { e -> fail((e as? ModelImportException)?.message ?: T.s(R.string.download_failed)) },
                    )
                }
            }
        }
    }

    // la tastiera non deve coprire i campi di accesso del sito
    val view = LocalView.current
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    DisposableEffect(Unit) { onDispose { web?.destroy(); web = null } }

    Dialog(
        onDismissRequest = {
            val w = web
            if (w != null && w.canGoBack()) w.goBack() else close()
        },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(t.bg).systemBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    NeuCardTitle(if ((slot == org.nama2.android.PNAM_FX_SLOT || slot == org.nama2.android.PNAM_FX2_SLOT)) T.s(R.string.tone3000_pnam_pedal) else "TONE3000 → NAM ${slot + 1}", maxLines = 1)
                    // lo stato dello scarico (o l'errore) prende il posto della spiegazione, sempre su due righe: comparendo non
                    // sposta la pagina del sito
                    val s = status
                    NeuText(
                        s ?: if ((slot == org.nama2.android.PNAM_FX_SLOT || slot == org.nama2.android.PNAM_FX2_SLOT)) T.s(R.string.pick_pnam_tap_download_file) else T.s(R.string.pick_profile_tap_download_file, slot + 1),
                        size = 11, alpha = if (s != null) 1f else 0.7f, color = if (s != null && !busy) ClipRed else t.ink, maxLines = 2, minLines = 2,
                    )
                }
                SmallButton("✕", T.s(R.string.close)) { close() }
            }
            // la barra di caricamento c'è sempre (invisibile a pagina caricata): a ogni pagina il sito non scende e risale
            androidx.compose.material3.LinearProgressIndicator(
                progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().shownIf(progress in 1..99),
            )
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        addJavascriptInterface(
                            BlobBridge(
                                onData = { b -> main.post { if (awaitingBlob) { awaitingBlob = false; finish(b, (web?.title.orEmpty().substringBefore(" | ").substringBefore(" – ").trim().ifEmpty { "modello" }) + ".nam") } } },
                                onFail = { m -> main.post { if (awaitingBlob) { awaitingBlob = false; fail(m.ifBlank { T.s(R.string.download_failed) }) } } },
                            ),
                            "NamBridge",
                        )
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                        }
                        webViewClient = object : WebViewClient() {
                            // solo https: niente intent://, file://, http://
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                request.url.scheme?.lowercase() != "https"
                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { if (!busy) status = null }
                        }
                        setDownloadListener { url, userAgent, contentDisposition, _, _ ->
                            val ref = this.url
                            // prima i tag della pagina (per la categoria chitarra/basso/altro), poi lo scarico
                            evaluateJavascript(TAGS_SCRIPT) { r ->
                                pageCategories = TagCategory.classify(parseTags(r))
                                evaluateJavascript(IMAGE_SCRIPT) { im ->
                                    pageImageUrl = parseImageUrl(im)
                                    startDownload(url, userAgent, contentDisposition, ref)
                                }
                            }
                        }
                        loadUrl(host.tone3000Url)
                        web = this
                    }
                },
            )
        }
    }
}
