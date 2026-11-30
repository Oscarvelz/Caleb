package com.oscarvelz.caleb

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * La puerta de la cuenta propia.
 *
 * La persona entra en la página oficial de Instagram (www.instagram.com) dentro de esta
 * pantalla. Su contraseña la recibe solo Instagram: esta app no la lee, no la guarda y no
 * la envía a ningún servidor. La sesión (cookies) queda en el WebView de esta app, en su
 * teléfono.
 *
 * Cuando la persona toca «Ya entré: leer mis seguidores», un guion corre DENTRO de la
 * página de Instagram ya abierta, con su sesión, y lee su propia lista de seguidores y
 * seguidos página a página, con pausas de más de un segundo entre páginas. El resultado
 * vuelve a MainActivity y de ahí a la web de Caleb, que lo guarda solo en el
 * almacenamiento local de la app.
 */
class IgLoginActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private var reading = false

    companion object {
        const val EXTRA_DATA = "igdata"
        private const val LOGIN_URL = "https://www.instagram.com/accounts/login/"
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#F7F3EC")) }

        val title = TextView(this).apply {
            text = "Entra a tu Instagram. Tu contraseña solo la recibe Instagram; esta app no la ve ni la guarda."
            setPadding(40, 36, 40, 20); textSize = 15f; setTextColor(Color.parseColor("#211D1F"))
        }
        root.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        web = WebView(this)
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        status = TextView(this).apply {
            text = ""; setPadding(40, 8, 40, 8); textSize = 14f; setTextColor(Color.parseColor("#7A7076")); gravity = Gravity.CENTER
        }
        root.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(24, 8, 24, 36) }
        val cancel = Button(this).apply { text = "Cancelar" }
        val read = Button(this).apply { text = "Ya entré: leer mis seguidores" }
        bar.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(read, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        cancel.setOnClickListener { setResult(RESULT_CANCELED); finish() }
        read.setOnClickListener { if (!reading) startRead() }

        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false; allowContentAccess = true
        }
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(IgBridge(), "IgBridge")
        web.webViewClient = object : WebViewClient() {}
        web.webChromeClient = WebChromeClient()
        if (state != null) web.restoreState(state) else web.loadUrl(LOGIN_URL)
    }

    private fun startRead() {
        reading = true
        status.text = "Leyendo tu lista con tu sesión. Puede tardar un poco en cuentas grandes…"
        web.evaluateJavascript(READER_JS, null)
    }

    inner class IgBridge {
        @JavascriptInterface fun onData(json: String) {
            runOnUiThread {
                reading = false
                val back = Intent().putExtra(EXTRA_DATA, json)
                setResult(RESULT_OK, back)
                Toast.makeText(this@IgLoginActivity, "Lista leída.", Toast.LENGTH_SHORT).show()
                finish()
            }
        }

        @JavascriptInterface fun onError(msg: String) {
            runOnUiThread {
                reading = false
                status.text = "No se pudo leer: $msg. Revisa que ya hayas entrado y vuelve a tocar el botón."
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }
}

/* El guion de lectura: corre en la página de Instagram, con la sesión de la persona.
   Lee SOLO su propia cuenta: primero quién es (current_user) y después sus dos listas,
   página a página, con pausa entre páginas para no pedir de golpe. */
private const val READER_JS = """
(async () => {
  try {
    const H = {'x-ig-app-id':'936619743392459'};
    const meRes = await fetch('https://www.instagram.com/api/v1/accounts/current_user/?edit=true', {credentials:'include', headers:H});
    if (!meRes.ok) throw new Error('HTTP ' + meRes.status + ' en tu cuenta. ¿Ya entraste?');
    const me = await meRes.json();
    const user = me.user || me;
    const pk = user.pk || user.id;
    const username = user.username || '';
    if (!pk) throw new Error('No se encontró tu cuenta. ¿Ya entraste?');
    async function list(kind) {
      let out = [], maxId = '';
      for (let page = 0; page < 300; page++) {
        const url = 'https://www.instagram.com/api/v1/friendships/' + pk + '/' + kind + '/?count=50' + (maxId ? '&max_id=' + encodeURIComponent(maxId) : '');
        const r = await fetch(url, {credentials:'include', headers:H});
        if (!r.ok) throw new Error('HTTP ' + r.status + ' leyendo tu lista');
        const j = await r.json();
        (j.users || []).forEach(u => out.push({username: u.username, full_name: u.full_name || ''}));
        if (!j.next_max_id) break;
        maxId = j.next_max_id;
        await new Promise(res => setTimeout(res, 1100));
      }
      return out;
    }
    const followers = await list('followers');
    const following = await list('following');
    window.IgBridge.onData(JSON.stringify({username: username, followers: followers, following: following}));
  } catch (e) {
    window.IgBridge.onError(String((e && e.message) || e));
  }
})()
"""
