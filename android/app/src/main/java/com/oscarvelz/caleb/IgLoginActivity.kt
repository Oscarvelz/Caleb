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
        const val EXTRA_PATH = "igpath"
        private const val LOGIN_URL = "https://www.instagram.com/accounts/login/"
        @Volatile var pendingCheckLost: String = ""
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
        // La identidad sale de las cookies de la propia sesión (ds_user_id), leídas por el
        // shell: el endpoint current_user devuelve 400 desde el contexto web y ya no se usa.
        // El csrftoken de la cookie acompaña a las peticiones, como hace la propia web.
        val raw = CookieManager.getInstance().getCookie("https://www.instagram.com") ?: ""
        var pk = ""; var csrf = ""
        for (part in raw.split(";")) {
            val kv = part.trim().split("=", limit = 2)
            if (kv.size == 2) {
                if (kv[0] == "ds_user_id") pk = kv[1]
                if (kv[0] == "csrftoken") csrf = kv[1]
            }
        }
        if (pk.isBlank()) {
            status.text = "Todavía no se ve tu sesión. Termina de entrar a Instagram y vuelve a tocar el botón."
            return
        }
        reading = true
        status.text = "Leyendo tu lista con tu sesión. Puede tardar un poco en cuentas grandes…"
        // Nombre de vuelta: si la persona está parada en su perfil, la dirección lo trae
        // (instagram.com/<usuario>/). Va como respaldo del nombre que devuelva la API.
        var urlUser = ""
        try {
            val seg = android.net.Uri.parse(web.url ?: "").pathSegments
            val reserved = setOf("accounts", "explore", "reels", "direct", "stories", "p", "reel", "tv", "about", "developer", "legal", "web", "graphql", "api", "oauth", "emails", "session", "challenge", "nametag")
            if (seg.size == 1 && seg[0] !in reserved && seg[0].matches(Regex("[A-Za-z0-9._]+"))) urlUser = seg[0]
        } catch (e: Exception) {}
        var checkLost = "[]"
        try {
            val arr = org.json.JSONObject(pendingCheckLost.ifBlank { "{}" }).optJSONArray("checkLost")
            if (arr != null) checkLost = arr.toString()
        } catch (e: Exception) {}
        val js = READER_JS
            .replace("__PK__", pk)
            .replace("__CSRF__", csrf)
            .replace("__URLUSER__", urlUser)
            .replace("__CHECKLOST__", checkLost)
        web.evaluateJavascript(js, null)
    }

    inner class IgBridge {
        @JavascriptInterface fun onData(json: String) {
            runOnUiThread {
                reading = false
                // El paquete NO viaja dentro del Intent: con las fotos pasa de
                // 400 KB y el canal de resultados de Android tiene un tope cercano
                // (la cadena en memoria ocupa el doble), así que el resultado se
                // perdía entero y la otra pantalla nunca se enteraba. Viaja en un
                // archivo del propio almacenamiento de la app y el Intent solo
                // lleva la ruta.
                val back = try {
                    val f = java.io.File(cacheDir, "caleb-last-read.json")
                    f.writeText(json)
                    Intent().putExtra(EXTRA_PATH, f.absolutePath)
                } catch (e: Exception) {
                    Intent().putExtra(EXTRA_DATA, json)
                }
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
    const pk = '__PK__';
    const H = {'x-ig-app-id':'936619743392459', 'x-csrftoken':'__CSRF__'};
    let username = '';
    try {
      const infoRes = await fetch('https://www.instagram.com/api/v1/users/' + pk + '/info/', {credentials:'include', headers:H});
      if (infoRes.ok) { const info = await infoRes.json(); username = (info.user || {}).username || ''; }
    } catch (e) {}
    if (!username) username = '__URLUSER__';
    if (!username) {
      // Último respaldo: la foto de perfil de la propia página trae el usuario en su texto.
      const img = document.querySelector('img[alt*="profile picture"], img[alt*="foto del perfil"]');
      if (img) { const m = (img.getAttribute('alt') || '').match(/([A-Za-z0-9._]+)(?:'s profile picture|.*foto del perfil.*)/); if (m) username = m[1]; }
    }
    async function list(kind) {
      let out = [], maxId = '';
      for (let page = 0; page < 300; page++) {
        const url = 'https://www.instagram.com/api/v1/friendships/' + pk + '/' + kind + '/?count=50' + (maxId ? '&max_id=' + encodeURIComponent(maxId) : '');
        const r = await fetch(url, {credentials:'include', headers:H});
        if (!r.ok) throw new Error('HTTP ' + r.status + ' leyendo tu lista');
        const j = await r.json();
        (j.users || []).forEach(u => out.push({username: u.username, full_name: u.full_name || '', pic: u.profile_pic_url || ''}));
        if (!j.next_max_id) break;
        maxId = j.next_max_id;
        await new Promise(res => setTimeout(res, 1100));
      }
      return out;
    }
    const followers = await list('followers');
    const following = await list('following');
    const sleep = ms => new Promise(res => setTimeout(res, ms));
    // ¿Los que salieron siguen existiendo? La web de Caleb manda los nombres de la
    // última comparación; un 404 aquí significa que esa cuenta ya no aparece en
    // Instagram (desactivada, borrada o con otro nombre). Tope de 40, con pausas.
    const gone = [], stillThere = [];
    const checkLost = __CHECKLOST__;
    for (const name of checkLost.slice(0, 40)) {
      try {
        const r = await fetch('https://www.instagram.com/api/v1/users/web_profile_info/?username=' + encodeURIComponent(name), {credentials:'include', headers:H});
        if (r.status === 404) gone.push(name); else if (r.ok) stillThere.push(name);
      } catch (e) {}
      await sleep(600);
    }
    // Interacción real: quién aparece en los me gusta y comentarios de las últimas
    // publicaciones de la propia persona. Es lo único medible de «actividad» que
    // Instagram deja ver de su propia cuenta; lo demás no se inventa.
    let interactions = null;
    try {
      const feedRes = await fetch('https://www.instagram.com/api/v1/feed/user/' + pk + '/?count=8', {credentials:'include', headers:H});
      if (feedRes.ok) {
        const feed = await feedRes.json();
        const items = feed.items || [];
        const counts = {};
        for (const it of items) {
          const mid = it.pk || it.id;
          if (!mid) continue;
          try {
            const lk = await (await fetch('https://www.instagram.com/api/v1/media/' + mid + '/likers/', {credentials:'include', headers:H})).json();
            (lk.users || []).forEach(u => { if (u.username) counts[u.username] = (counts[u.username] || 0) + 1; });
          } catch (e) {}
          await sleep(500);
          try {
            const cm = await (await fetch('https://www.instagram.com/api/v1/media/' + mid + '/comments/?can_support_threading=true&permalink_enabled=false', {credentials:'include', headers:H})).json();
            (cm.comments || []).forEach(c => { const un = c.user && c.user.username; if (un) counts[un] = (counts[un] || 0) + 2; });
          } catch (e) {}
          await sleep(500);
        }
        interactions = {posts: items.length, counts: counts};
      }
    } catch (e) {}
    window.IgBridge.onData(JSON.stringify({username: username, followers: followers, following: following, deactivated: gone, stillThere: stillThere, interactions: interactions}));
  } catch (e) {
    window.IgBridge.onError(String((e && e.message) || e));
  }
})()
"""
