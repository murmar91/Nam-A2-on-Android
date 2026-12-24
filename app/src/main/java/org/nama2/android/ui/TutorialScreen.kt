package org.nama2.android.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.nama2.android.R
import org.nama2.android.T
import java.io.ByteArrayInputStream

/** Dominio riservato da Android ai file dell'app dentro una WebView: non esce mai in rete. */
private const val TUTORIAL_HOST = "appassets.androidplatform.net"

/** Indirizzo della X dell'indice e di «Salta»: qui non si apre niente, si chiude il tutorial. */
private const val TUTORIAL_CLOSE = "chiudi"

/**
 * Tutorial (DECISIONI §7z57), sopra tutta l'app: l'indice dei capitoli, le pagine del capitolo scelto, e la X che torna
 * all'indice e da lì chiude. Le pagine sono in assets/tutorial, una copia per lingua, generate da docs/tutorial/generator.
 * [skip] = aperto da solo al primo accesso: «Salta» nell'indice e in ogni pagina lo chiude con un tocco.
 * Il tasto Indietro fa come la X. L'audio non si ferma.
 */
@Composable
internal fun TutorialScreen(skip: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val close by rememberUpdatedState(onClose)
    val bg = LocalNeu.current.bg
    // senza il componente WebView di Android (disattivato o in aggiornamento) il costruttore lancia un'eccezione: niente tutorial
    val web = remember { runCatching { tutorialWeb(context, bg.toArgb(), skip) { close() } }.getOrNull() }
    if (web == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    BackHandler { web.evaluateJavascript("indietro()") { inside -> if (inside != "true") close() } }
    Box(Modifier.fillMaxSize().background(bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        AndroidView(factory = { web }, modifier = Modifier.fillMaxSize(), onRelease = { it.destroy() })
    }
}

@SuppressLint("SetJavaScriptEnabled") // solo la pagina dell'app: ogni altro indirizzo è rifiutato
private fun tutorialWeb(context: Context, background: Int, skip: Boolean, close: () -> Unit): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(background)
    settings.javaScriptEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.textZoom = 100 // la pagina si adatta già allo schermo; con i caratteri ingranditi le scritte uscirebbero dai comandi
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
            tutorialFile(context, request.url)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.url.host == TUTORIAL_HOST && request.url.lastPathSegment == TUTORIAL_CLOSE) close()
            return true
        }

        // il processo delle pagine può morire per la memoria: senza «true» Android chiuderebbe anche l'app, con l'audio acceso
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            close()
            return true
        }
    }
    loadUrl("https://$TUTORIAL_HOST/assets/tutorial/${T.s(R.string.tutorial_page)}.html" + if (skip) "?salta" else "")
}

/** Un file di assets (la pagina o un font), o 404: dalla WebView del tutorial non parte nessuna richiesta di rete. */
private fun tutorialFile(context: Context, url: Uri): WebResourceResponse {
    val path = url.path.orEmpty()
    val stream = if (url.host == TUTORIAL_HOST && path.startsWith("/assets/")) {
        runCatching { context.assets.open(path.removePrefix("/assets/")) }.getOrNull()
    } else null
    return if (stream == null) WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    else if (path.endsWith(".html")) WebResourceResponse("text/html", "utf-8", stream)
    else WebResourceResponse("font/ttf", null, stream)
}
