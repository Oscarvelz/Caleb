package com.oscarvelz.caleb

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.*
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Caleb para Android: un shell fino alrededor de la app web, cargada en vivo desde
 * GitHub Pages para que cada mejora web llegue sola. El almacenamiento del WebView es propio:
 * las fotos de la lista viven en este teléfono, en esta app, y en ningún servidor.
 *
 * La web habla con el shell por window.CalebNative (detectado por presencia; en el
 * navegador ese objeto no existe y la puerta de login avisa que funciona en la app):
 *  - version()
 *  - openInstagramLogin(): abre IgLoginActivity, donde la persona entra en la pantalla
 *    oficial de Instagram y el shell lee SU lista con SU sesión. La contraseña nunca
 *    pasa por esta app: la recibe solo Instagram en su propia página.
 */
class MainActivity : Activity() {
    internal lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var frame: FrameLayout
    private lateinit var statusBg: View
    private val home = "https://oscarvelz.github.io/Caleb/"
    private val prefs by lazy { getSharedPreferences("caleb-shell", MODE_PRIVATE) }
    private var fileCb: ValueCallback<Array<Uri>>? = null
    @Volatile private var trusted = false
    @Volatile private var pageReady = false
    private var lastBack = 0L

    companion object {
        private const val RQ_FILES = 7
        private const val RQ_IG = 8
        private const val REPO_RELEASES = "https://api.github.com/repos/Oscarvelz/Caleb/releases?per_page=30"
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false

        root = FrameLayout(this)
        frame = FrameLayout(this)
        web = WebView(this)
        statusBg = View(this)
        frame.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(statusBg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.TOP))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            frame.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            statusBg.layoutParams = (statusBg.layoutParams as FrameLayout.LayoutParams).apply { height = bars.top }
            WindowInsets.CONSUMED
        }
        setContentView(root)
        statusBg.setBackgroundColor(Color.parseColor("#F7F3EC"))
        root.setBackgroundColor(Color.parseColor("#F7F3EC"))

        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            // Sin caché HTTP: Pages sirve max-age de 10 minutos y el WebView repetía la
            // versión vieja tras cada publicación web. El service worker de la propia
            // web guarda su copia para abrir sin conexión.
            cacheMode = WebSettings.LOAD_NO_CACHE
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false; allowContentAccess = true
            setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = true
            userAgentString = "$userAgentString CalebAndroid/${BuildConfig.VERSION_NAME}"
        }
        ServiceWorkerController.getInstance().serviceWorkerWebSettings.apply {
            cacheMode = WebSettings.LOAD_NO_CACHE; allowContentAccess = true; allowFileAccess = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        web.addJavascriptInterface(Bridge(), "CalebNative")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (isApp(r.url)) return false
                openOutside(r.url); return true
            }
            /* La página recoge la lectura con fetch a /Caleb/buzon/<id> y el shell
               responde con el archivo del buzón (propuesta de Gro, 2026-11-30):
               el cuerpo entero viaja como respuesta de red, sin pasar por el
               puente en pedazos. Cada pedido queda anotado en la bitácora. */
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val u = r.url
                if (u.host == "oscarvelz.github.io" && (u.path ?: "").startsWith("/Caleb/buzon/")) {
                    val id = (u.path ?: "").removePrefix("/Caleb/buzon/")
                    val f = java.io.File(filesDir, "buzon/lectura-$id.json")
                    if (f.exists()) {
                        Buzon.anotar(filesDir, "shell: la página pidió la lectura $id por fetch; se sirve el archivo (${f.length()} bytes)")
                        return WebResourceResponse("application/json", "utf-8", f.inputStream())
                    }
                    Buzon.anotar(filesDir, "shell: la página pidió la lectura $id por fetch pero el archivo no está")
                    return WebResourceResponse("application/json", "utf-8", 404, "Not Found", null, java.io.ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }
            override fun onPageStarted(v: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                trusted = url != null && isApp(Uri.parse(url)); pageReady = false
            }
            override fun onPageFinished(v: WebView, url: String?) {
                trusted = url != null && isApp(Uri.parse(url)); pageReady = trusted
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (!r.isForMainFrame) return
                v.loadDataWithBaseURL(home, "<html><head><meta name=viewport content='width=device-width'></head>" +
                    "<body style=\"background:#F7F3EC;color:#211D1F;font:18px sans-serif;padding:32px;line-height:1.5\">" +
                    "<p>Caleb necesita internet la primera vez que abre; después funciona sin conexión.</p>" +
                    "<p><a style=\"color:#8A6524\" href=\"$home\">Intentar de nuevo</a></p></body></html>", "text/html", "utf-8", null)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null); fileCb = cb
                return try { startActivityForResult(p.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), RQ_FILES); true }
                catch (e: Exception) { fileCb = null; false }
            }
            override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, msg: Message): Boolean {
                val probe = WebView(this@MainActivity)
                var done = false
                fun take(pv: WebView, u: Uri?): Boolean {
                    if (u == null || u.scheme == "about" || done) return true
                    done = true
                    if (isApp(u)) web.loadUrl(u.toString()) else openOutside(u)
                    pv.post { pv.stopLoading(); pv.destroy() }
                    return true
                }
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(pv: WebView, r: WebResourceRequest): Boolean = take(pv, r.url)
                    override fun onPageStarted(pv: WebView, url: String?, favicon: android.graphics.Bitmap?) { take(pv, url?.let { Uri.parse(it) }) }
                }
                (msg.obj as WebView.WebViewTransport).webView = probe
                msg.sendToTarget()
                return true
            }
        }
        web.setDownloadListener { url, _, _, _, _ ->
            if (url.startsWith("http")) openOutside(Uri.parse(url))
        }
        // 1.0.2: la primera apertura de Caleb en varios teléfonos cayó en la ventana en que
        // Pages aún servía la página provisional, y el WebView la guarda en su caché HTTP
        // (max-age de 10 minutos que cerrar la app no limpia). Se limpia esa caché una sola
        // vez; las fotos y datos viven en localStorage y no se tocan.
        if (!prefs.getBoolean("cachefix-1102", false)) {
            web.clearCache(true)
            prefs.edit().putBoolean("cachefix-1102", true).apply()
        }
        if (state != null) web.restoreState(state) else web.loadUrl(home)
        Buzon.anotar(filesDir, "shell: MainActivity abierta" + if (state != null) " (recreada)" else "")
        checkUpdate()
    }

    /* La entrega de la lectura es el buzón (ver Buzon.kt): IgLoginActivity escribe
       el JSON en filesDir/buzon y la página lo recoge por el puente en pedazos y
       acusa recibo. Nada viaja por el Intent de resultado ni por llamadas
       gigantes a la página: esos dos canales se perdían en silencio (1.0.6 a
       1.0.9) y la foto nueva nunca se guardaba. */

    private fun isApp(u: Uri): Boolean {
        val s = u.scheme ?: return false
        if (s == "blob" || s == "data" || s == "about") return true
        return s == "https" && u.host == "oscarvelz.github.io" && ((u.path ?: "") == "/Caleb" || (u.path ?: "").startsWith("/Caleb/"))
    }

    private fun openOutside(u: Uri) {
        try {
            val i = if (u.scheme == "intent") Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME).apply { selector = null; component = null }
                    else Intent(Intent.ACTION_VIEW, u)
            startActivity(i.addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: Exception) {
            Toast.makeText(this, "Ninguna app puede abrir este enlace.", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rq: Int, rc: Int, d: Intent?) {
        when (rq) {
            RQ_FILES -> {
                val cd = d?.clipData
                val res: Array<Uri>? = if (rc != RESULT_OK) null
                    else if (cd != null) Array(cd.itemCount) { cd.getItemAt(it).uri }
                    else WebChromeClient.FileChooserParams.parseResult(rc, d)
                fileCb?.onReceiveValue(res); fileCb = null
            }
            RQ_IG -> {
                // El dato no viene en el Intent: ya está en el buzón y la página
                // lo recoge sola. Aquí solo queda constancia en la bitácora.
                Buzon.anotar(filesDir, "shell: volvió la pantalla de lectura (resultado $rc)")
            }
            else -> super.onActivityResult(rq, rc, d)
        }
    }

    /* ---------- el puente ---------- */

    inner class Bridge {
        @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME

        @JavascriptInterface fun openInstagramLogin() { openInstagramLogin("") }

        @JavascriptInterface fun openInstagramLogin(data: String?) {
            if (!trusted) return
            // La web puede mandar {"checkLost":[...]}: quienes salieron en la última
            // comparación, para comprobar si su cuenta sigue existiendo en Instagram.
            IgLoginActivity.pendingCheckLost = data ?: ""
            runOnUiThread { startActivityForResult(Intent(this@MainActivity, IgLoginActivity::class.java), RQ_IG) }
        }

        @JavascriptInterface fun buzon(): String = Buzon.listar(filesDir)

        @JavascriptInterface fun pedazo(id: String, i: Int): String = Buzon.pedazo(filesDir, id, i)

        @JavascriptInterface fun acuse(id: String, largo: Int): Boolean = Buzon.acuse(filesDir, id, largo)

        @JavascriptInterface fun unfollow(username: String) {
            if (!trusted) return
            val name = username.trim().lowercase()
            if (name.isBlank()) return
            IgLoginActivity.pendingUnfollow = name
            Buzon.anotar(filesDir, "shell: la página pidió dejar de seguir a @$name")
            runOnUiThread { startActivityForResult(Intent(this@MainActivity, IgLoginActivity::class.java), RQ_IG) }
        }

        @JavascriptInterface fun resultados(): String = Buzon.listar(filesDir, "resultado")

        @JavascriptInterface fun resultado(id: String): String = Buzon.contenido(filesDir, "resultado", id)

        @JavascriptInterface fun acuseResultado(id: String, largo: Int): Boolean = Buzon.acuse(filesDir, "resultado", id, largo)

        @JavascriptInterface fun anotar(texto: String) { Buzon.anotar(filesDir, "página: $texto") }

        @JavascriptInterface fun bitacora(): String = Buzon.bitacora(filesDir)

        @JavascriptInterface fun atRoot(msg: String) {
            runOnUiThread { leaveOnSecondBack(msg.ifBlank { "Toca atrás otra vez para cerrar Caleb" }) }
        }
    }

    /* ---------- atrás ---------- */

    private fun leaveOnSecondBack(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastBack < 2000) finish()
        else { lastBack = now; Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!pageReady) { plainBack(); return }
        web.evaluateJavascript("(function(){try{return window.CalebBack?window.CalebBack():'none'}catch(e){return 'none'}})()") { r ->
            if (r == null || r.contains("none")) plainBack()
        }
    }

    private fun plainBack() {
        if (web.canGoBack()) web.goBack() else leaveOnSecondBack("Toca atrás otra vez para cerrar Caleb")
    }

    /* ---------- actualización del shell ---------- */

    private fun checkUpdate() = Thread {
        try {
            val c = java.net.URL(REPO_RELEASES).openConnection() as java.net.HttpURLConnection
            c.setRequestProperty("Accept", "application/vnd.github+json"); c.connectTimeout = 8000; c.readTimeout = 8000
            val list = JSONArray(c.inputStream.bufferedReader().readText())
            var best = BuildConfig.VERSION_CODE
            var url: String? = null
            for (i in 0 until list.length()) {
                val r = list.getJSONObject(i)
                if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
                val n = r.getString("tag_name").takeIf { it.startsWith("android-") }?.substringAfter("android-")?.toIntOrNull() ?: continue
                if (n <= best) continue
                val assets = r.getJSONArray("assets")
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name") == "Caleb.apk" } ?: continue
                best = n; url = apk.getString("browser_download_url")
            }
            val found = url ?: return@Thread
            val askedAt = prefs.getLong("asked-$best", 0L)
            if (System.currentTimeMillis() - askedAt < 86_400_000L) return@Thread
            runOnUiThread {
                prefs.edit().putLong("asked-$best", System.currentTimeMillis()).apply()
                AlertDialog.Builder(this).setTitle("Nueva versión de Caleb")
                    .setMessage("Hay una versión nueva de la app. ¿Instalarla ahora? Tus fotos guardadas se quedan como están.")
                    .setPositiveButton("Instalar") { _, _ -> install(found) }.setNegativeButton("Después", null).show()
            }
        } catch (_: Exception) {}
    }.start()

    private fun install(url: String) {
        Toast.makeText(this, "Descargando la actualización…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val pi = packageManager.packageInstaller
                val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
                pi.openSession(id).use { s ->
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection; c.instanceFollowRedirects = true
                    c.inputStream.use { inp -> s.openWrite("caleb.apk", 0, -1).use { out -> inp.copyTo(out); s.fsync(out) } }
                    val back = Intent(this, MainActivity::class.java).setAction("caleb.INSTALL")
                    val pend = PendingIntent.getActivity(this, 1, back, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    s.commit(pend.intentSender)
                }
            } catch (e: Exception) { runOnUiThread { Toast.makeText(this, "No se pudo actualizar: ${e.message}", Toast.LENGTH_LONG).show() } }
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == "caleb.INSTALL") {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION") val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirm != null) startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> {}
                else -> Toast.makeText(this, "La actualización no se instaló: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""), Toast.LENGTH_LONG).show()
            }
            return
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
}
