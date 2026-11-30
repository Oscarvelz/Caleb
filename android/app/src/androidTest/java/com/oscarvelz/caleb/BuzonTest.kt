package com.oscarvelz.caleb

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * La prueba que faltó toda la noche del fallo (pedida por Hark, 2026-11-30):
 * el camino completo shell → página se prueba en un emulador con un paquete
 * falso de ~500 KB, nombres con emoji y la actividad recreada a la mitad,
 * ANTES de pedirle otra instalación a Oscar.
 */
@RunWith(AndroidJUnit4::class)
class BuzonTest {

    private fun paqueteFalso(): String {
        val sb = StringBuilder()
        sb.append("{\"username\":\"cuenta_prueba\",\"followers\":[")
        for (i in 1..2600) {
            if (i > 1) sb.append(",")
            sb.append("{\"username\":\"seguidor_").append(i)
                .append("\",\"full_name\":\"Persona ").append(i).append(" 😀\",\"pic\":\"https://scontent.cdninstagram.com/v/t51.2885-19/foto_")
                .append(i).append(".jpg?stp=dst-jpg_s150x150&_nc_ht=scontent.cdninstagram.com&_nc_cat=100&_nc_ohc=abc123\"}")
        }
        sb.append("],\"following\":[")
        for (i in 1..300) {
            if (i > 1) sb.append(",")
            sb.append("{\"username\":\"seguido_").append(i).append("\",\"full_name\":\"Seguido ").append(i)
                .append("\",\"pic\":\"https://scontent.cdninstagram.com/v/t51.2885-19/foto_s").append(i).append(".jpg?x=1\"}")
        }
        sb.append("],\"deactivated\":[],\"stillThere\":[],\"interactions\":null}")
        return sb.toString()
    }

    @Test
    fun buzonRoundTrip() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val payload = paqueteFalso()
        assertTrue("el paquete falso debe pasar de 480 KB: ${payload.length}", payload.length > 480_000)
        val id = Buzon.escribir(ctx.filesDir, payload)
        val lista = Buzon.listar(ctx.filesDir)
        assertTrue("la lista del buzón nombra la lectura: $lista", lista.startsWith("$id:"))
        val chunks = lista.substringAfter(":").substringBefore(":").toInt()
        val sb = StringBuilder()
        for (i in 0 until chunks) sb.append(Buzon.pedazo(ctx.filesDir, id, i))
        assertEquals("los pedazos reensamblan el paquete entero", payload, sb.toString())
        assertFalse("un acuse con el largo mal no borra", Buzon.acuse(ctx.filesDir, id, payload.length + 1))
        assertTrue("el archivo sigue tras el acuse malo", File(ctx.filesDir, "buzon/lectura-$id.json").exists())
        assertTrue("el acuse con el largo exacto borra", Buzon.acuse(ctx.filesDir, id, payload.length))
        assertFalse("el archivo ya no está tras el acuse bueno", File(ctx.filesDir, "buzon/lectura-$id.json").exists())
        assertTrue("la bitácora cuenta los pasos", Buzon.bitacora(ctx.filesDir).contains("lectura $id escrito en el buzón"))
        // Los resultados de acciones viajan por el mismo buzón, con su clase.
        val res = "{\"type\":\"unfollow\",\"username\":\"seguido_1\",\"ok\":true,\"detail\":\"ok\"}"
        val rid = Buzon.escribir(ctx.filesDir, res, "resultado")
        assertTrue("la lista de resultados nombra el paquete", Buzon.listar(ctx.filesDir, "resultado").startsWith("$rid:"))
        assertEquals("el resultado se lee entero", res, Buzon.contenido(ctx.filesDir, "resultado", rid))
        assertTrue("el acuse del resultado borra", Buzon.acuse(ctx.filesDir, "resultado", rid, res.length))
        assertFalse("el resultado ya no está", File(ctx.filesDir, "buzon/resultado-$rid.json").exists())
    }

    @Test
    fun paginaRecogeDelBuzonTrasRecrear() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val payload = paqueteFalso()
        val id = Buzon.escribir(ctx.filesDir, payload)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            // La actividad se recrea a la mitad, como cuando Android la mata
            // durante la lectura larga: la lectura debe sobrevivir en el buzón.
            sc.recreate()
            val archivo = File(ctx.filesDir, "buzon/lectura-$id.json")
            val deadline = System.currentTimeMillis() + 120_000
            var recogida = false
            while (System.currentTimeMillis() < deadline) {
                if (!archivo.exists()) { recogida = true; break }
                Thread.sleep(2000)
            }
            assertTrue(
                "la lectura siguió en el buzón tras 120 s. Bitácora:\n" + Buzon.bitacora(ctx.filesDir),
                recogida
            )
            // La bitácora es la primera prueba: la escribe la propia página al
            // guardar, y no depende del estado en que quedó el WebView tras la
            // recreación (que puede dejar la vista restaurada en blanco, donde
            // ni el localStorage responde: así cayó la sonda de la corrida 13
            // con la recogida y el acuse ya hechos).
            val bit = Buzon.bitacora(ctx.filesDir)
            assertTrue("la bitácora muestra la foto guardada:\n$bit", bit.contains("foto guardada y verificada"))
            assertTrue("la bitácora muestra el acuse:\n$bit", bit.contains("acuse de la lectura $id: aceptado"))
            // Y la foto se confirma en el almacenamiento de una página recién
            // cargada, por sondeo y sin bloquear el hilo principal (el callback
            // de evaluateJavascript llega por ese mismo hilo).
            sc.onActivity { a -> a.runOnUiThread { a.web.loadUrl("https://oscarvelz.github.io/Caleb/") } }
            val crudo = java.util.concurrent.atomic.AtomicReference<String?>(null)
            var snaps = -1
            val limite = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < limite && snaps < 1) {
                sc.onActivity { a ->
                    a.web.evaluateJavascript(
                        "(function(){try{var s=JSON.parse(localStorage.getItem('caleb.v1')||'null');return s?String(s.snapshots.length):'0'}catch(e){return 'ERR:'+(e&&e.message)}})()"
                    ) { r -> crudo.set(r) }
                }
                Thread.sleep(1500)
                snaps = crudo.get()?.trim('"')?.toIntOrNull() ?: -1
            }
            assertTrue("la página no guardó la foto (snapshots=$snaps, crudo=${crudo.get()})", snaps >= 1)
            // Dejar de seguir: un resultado falso en el buzón debe quitar a la
            // persona de los seguidos de la última foto (300 → 299).
            val resJson = "{\"type\":\"unfollow\",\"username\":\"seguido_1\",\"ok\":true,\"detail\":\"ok\"}"
            val rid = Buzon.escribir(ctx.filesDir, resJson, "resultado")
            val resFile = File(ctx.filesDir, "buzon/resultado-$rid.json")
            val limite2 = System.currentTimeMillis() + 60_000
            var aplicado = false
            while (System.currentTimeMillis() < limite2 && !aplicado) {
                if (!resFile.exists()) {
                    sc.onActivity { a -> a.runOnUiThread { a.web.loadUrl("https://oscarvelz.github.io/Caleb/") } }
                    Thread.sleep(2500)
                    val crudo2 = java.util.concurrent.atomic.AtomicReference<String?>(null)
                    sc.onActivity { a ->
                        a.web.evaluateJavascript(
                            "(function(){try{var s=JSON.parse(localStorage.getItem('caleb.v1')||'null');var n=s&&s.snapshots.length?s.snapshots[s.snapshots.length-1]:null;return n?String((n.following||[]).length):'-1'}catch(e){return 'ERR'}})()"
                        ) { r -> crudo2.set(r) }
                    }
                    Thread.sleep(1500)
                    aplicado = (crudo2.get()?.trim('"')?.toIntOrNull() ?: -1) == 299
                }
                if (!aplicado) Thread.sleep(1500)
            }
            assertTrue("el resultado de dejar de seguir no se aplicó (seguidos != 299)", aplicado)
        }
    }
}
