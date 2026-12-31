package ar.com.flowupdater.tv

import android.content.Context
import android.os.Build
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray

/**
 * Navega APKMirror por código (WebView real, con JS) para encontrar la
 * última versión de Flow y, después, el link de descarga real del bundle
 * .apkm. Confirmado con un smoke test en dispositivo real: esta cadena no
 * dispara ningún desafío de Cloudflare — si algún día empieza a aparecer
 * uno, onChallenge() es el único lugar que hay que revisar.
 *
 * Cada versión trae una o más variantes (31/12/2026: la 4.115.2 vino solo
 * "arm64-v8a, Android 10+" y "armeabi-v7a, Android 12L+", cuando la 4.114.4
 * era una sola "arm64-v8a + armeabi-v7a, Android 8.1+"). Se elige la
 * variante que este aparato puede instalar; si ninguna le sirve, se baja a
 * la versión anterior de la lista, hasta encontrar una que sí. Así un TV box
 * de 32 bits con Android 9 se queda en la última que le anda en vez de
 * bajar una que Android rechaza al instalar.
 */
class ApkMirrorClient(private val context: Context, private val container: FrameLayout) : ApkSourceClient {

    override val name = "APKMirror"

    companion object {
        private const val GROUP_URL =
            "https://www.apkmirror.com/apk/cablevision-fibertel/flow-android-tv-android-tv/"
        private const val MAX_RELEASES = 10

        private const val ROWS_JS =
            "JSON.stringify([...document.querySelectorAll('.variants-table .table-row')].map(function(r){" +
                "var a=r.querySelector('a[href*=\"-android-apk-download/\"]');" +
                "return a?[r.innerText.replace(/\\s+/g,' '),a.getAttribute('href')]:null}).filter(Boolean))"

        /** "Android 8.1+", "Android 10+", "Android 12L+" → nivel de API mínimo. */
        fun minSdkOf(text: String): Int? {
            val m = Regex("""Android (\d+)(?:\.(\d+))?(L)?\+""").find(text) ?: return null
            val major = m.groupValues[1].toInt()
            val minor = m.groupValues[2].toIntOrNull() ?: 0
            val l = m.groupValues[3].isNotEmpty()
            return when {
                major <= 4 -> 19
                major == 5 -> if (minor >= 1) 22 else 21
                major == 6 -> 23
                major == 7 -> if (minor >= 1) 25 else 24
                major == 8 -> if (minor >= 1) 27 else 26
                major == 9 -> 28
                major == 10 -> 29
                major == 11 -> 30
                major == 12 -> if (l) 32 else 31
                else -> major + 20
            }
        }

        /**
         * Puntaje de una variante para este aparato: -1 si no se puede
         * instalar; más alto cuanto mejor encaja con la arquitectura
         * principal (un arm64 prefiere la de 64 bits, pero también le sirve
         * la de 32).
         */
        fun score(text: String, abis: List<String>, sdk: Int): Int {
            val min = minSdkOf(text)
            if (min != null && min > sdk) return -1
            if (Regex("""\b(universal|noarch)\b""").containsMatchIn(text)) return 1
            val idx = abis.indexOfFirst { text.contains(it) }
            if (idx < 0) {
                // Sin arquitectura reconocible: no descartarla (puede ser un cambio del sitio).
                return if (Regex("""arm64-v8a|armeabi-v7a|x86""").containsMatchIn(text)) -1 else 0
            }
            return 100 - idx
        }
    }

    private var releaseUrl: String? = null
    private var variantUrl: String? = null
    private var note: String? = null

    override val lastNote: String? get() = note

    override fun checkLatestVersion(callback: ApkSourceClient.VersionCallback) {
        releaseUrl = null
        variantUrl = null
        note = null
        val abis = Build.SUPPORTED_ABIS.toList()
        val sdk = Build.VERSION.SDK_INT
        val wv = WebViewUtil.newWebView(context, container)
        var releases: List<String> = emptyList()
        var current = -1
        var newest: String? = null
        var newestMin: Int? = null
        var done = false
        val visto = HashSet<String>()

        fun nextRelease(view: WebView) {
            current++
            if (current >= releases.size) {
                done = true
                callback.onError(
                    "Ninguna de las últimas versiones de Flow es para este aparato " +
                        "(Android ${Build.VERSION.RELEASE}, ${abis.firstOrNull() ?: "?"})"
                )
                return
            }
            view.loadUrl("https://www.apkmirror.com" + releases[current])
        }

        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (done || !visto.add(url)) return
                view.evaluateJavascript("document.title") { rawTitle ->
                    val title = WebViewUtil.unescapeJs(rawTitle)
                    if (WebViewUtil.isChallenge(title)) {
                        done = true
                        callback.onError("Apareció una verificación en APKMirror")
                        return@evaluateJavascript
                    }
                    if (url == GROUP_URL) {
                        view.evaluateJavascript("document.documentElement.outerHTML") { rawHtml ->
                            val html = WebViewUtil.unescapeJs(rawHtml)
                            releases = Regex("""href="(/apk/[^"]*flow-android-tv[^"]*-release/)"""")
                                .findAll(html).map { it.groupValues[1] }.distinct().take(MAX_RELEASES).toList()
                            if (releases.isEmpty()) {
                                done = true
                                callback.onError("No encontré la página de la última versión (¿cambió el sitio?)")
                            } else {
                                nextRelease(view)
                            }
                        }
                        return@evaluateJavascript
                    }
                    val version = Regex("""Flow Android TV ([0-9.]+)""").find(title)?.groupValues?.get(1)
                    if (version == null) {
                        done = true
                        callback.onError("No pude leer la versión desde: $title")
                        return@evaluateJavascript
                    }
                    view.evaluateJavascript(ROWS_JS) { rawRows ->
                        val rows = try {
                            val arr = JSONArray(WebViewUtil.unescapeJs(rawRows))
                            (0 until arr.length()).map { arr.getJSONArray(it).let { r -> r.getString(0) to r.getString(1) } }
                        } catch (e: Exception) {
                            emptyList()
                        }
                        if (newest == null) {
                            newest = version
                            newestMin = rows.mapNotNull { minSdkOf(it.first) }.minOrNull()
                        }
                        val best = rows.map { it to score(it.first, abis, sdk) }
                            .filter { it.second >= 0 }.maxByOrNull { it.second }?.first
                        if (rows.isNotEmpty() && best == null) {
                            nextRelease(view)
                            return@evaluateJavascript
                        }
                        done = true
                        releaseUrl = url
                        // Sin tabla de variantes (¿cambió el sitio?): como antes, la primera.
                        variantUrl = best?.second?.let { if (it.startsWith("http")) it else "https://www.apkmirror.com$it" }
                        if (version != newest) {
                            val pide = newestMin?.let { " (pide Android ${androidName(it)} o más, o es para otro tipo de procesador)" } ?: ""
                            note = "La $newest de Flow no es para este aparato$pide: te ofrezco la última que sí anda."
                        }
                        callback.onVersion(version)
                    }
                }
            }
        }
        wv.loadUrl(GROUP_URL)
    }

    private fun androidName(sdk: Int): String = when (sdk) {
        21 -> "5"; 22 -> "5.1"; 23 -> "6"; 24 -> "7"; 25 -> "7.1"; 26 -> "8"; 27 -> "8.1"; 28 -> "9"
        29 -> "10"; 30 -> "11"; 31 -> "12"; 32 -> "12L"; else -> (sdk - 20).toString()
    }

    override fun downloadLatest(callback: ApkSourceClient.DownloadCallback) {
        val startUrl = variantUrl ?: releaseUrl
        if (startUrl == null) {
            callback.onError("Primero hay que buscar la versión")
            return
        }
        val wv = WebViewUtil.newWebView(context, container)
        var step = if (variantUrl != null) 1 else 0
        wv.setDownloadListener { url, _, _, mimeType, _ ->
            callback.onFileUrl(url, mimeType)
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript("document.documentElement.outerHTML") { rawHtml ->
                    val html = WebViewUtil.unescapeJs(rawHtml)
                    if (WebViewUtil.isChallenge(html)) {
                        callback.onChallenge("Verificación de APKMirror en pantalla, resolvela con el control remoto")
                        return@evaluateJavascript
                    }
                    val next = when (step) {
                        0 -> Regex("""href="([^"]*-android-apk-download/)"""").find(html)?.groupValues?.get(1)
                        1 -> Regex("""href="([^"]*/download/\?key=[^"]*)"""").find(html)?.groupValues?.get(1)
                        else -> null
                    }
                    if (next != null) {
                        step++
                        val nextUrl = if (next.startsWith("http")) next else "https://www.apkmirror.com$next"
                        view.loadUrl(nextUrl)
                    }
                    // si next da null en el paso 2 (página con el token), esperamos:
                    // el archivo real dispara setDownloadListener solo.
                }
            }
        }
        wv.loadUrl(startUrl)
    }
}
