package com.oscarvelz.caleb

import java.io.File

/**
 * El buzón de lecturas (diseño de Hark, 2026-11-30): la entrega de la lectura
 * ya no viaja por Intents ni por llamadas gigantes a la página, dos canales que
 * se perdían en silencio. La lectura se escribe en un archivo dentro de
 * filesDir/buzon; la página lo recoge en pedazos por el puente y solo cuando
 * confirma que lo guardó (acuse con el largo exacto) el shell borra el archivo.
 * Si algo falla, el archivo sigue ahí y la página lo reintenta sola.
 *
 * La bitácora vive en un archivo del shell, no en el localStorage de la página:
 * los dos lados anotan (Kotlin directo; la página por CalebNative.anotar) y la
 * página la muestra en Conectar. Ningún paso puede fallar sin dejar rastro.
 */
object Buzon {
    const val PEDAZO = 65536

    private fun dir(base: File): File = File(base, "buzon").apply { mkdirs() }
    private fun logFile(base: File): File = File(dir(base), "bitacora.txt")
    private fun fileFor(base: File, id: String): File = File(dir(base), "lectura-$id.json")
    private fun fileFor(base: File, kind: String, id: String): File = File(dir(base), "$kind-$id.json")

    /** Escribe la lectura de forma atómica (temporal + rename). Devuelve el id. */
    fun escribir(base: File, json: String): String = escribir(base, json, "lectura")

    /** Escribe un paquete de una clase ("lectura", "resultado") en el buzón. */
    fun escribir(base: File, json: String, kind: String): String {
        val id = System.currentTimeMillis().toString()
        val tmp = File(dir(base), "$kind-$id.tmp")
        tmp.writeText(json)
        tmp.renameTo(fileFor(base, kind, id))
        anotar(base, "shell: $kind $id escrito en el buzón, ${json.length} caracteres")
        return id
    }

    /** "id:pedazos,id:pedazos" de las lecturas esperando recogida. */
    fun listar(base: File): String = listar(base, "lectura")

    /** "id:pedazos,id:pedazos" de los paquetes de una clase esperando recogida. */
    fun listar(base: File, kind: String): String {
        val out = StringBuilder()
        dir(base).listFiles { f -> f.name.startsWith("$kind-") && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            ?.forEach { f ->
                val id = f.name.removePrefix("$kind-").removeSuffix(".json")
                val chars = try { f.length() } catch (_: Exception) { 0L }
                val n = contarPedazos(base, kind, id)
                if (out.isNotEmpty()) out.append(",")
                out.append(id).append(":").append(n).append(":").append(chars)
            }
        return out.toString()
    }

    private fun contarPedazos(base: File, id: String): Int = contarPedazos(base, "lectura", id)

    private fun contarPedazos(base: File, kind: String, id: String): Int {
        val f = fileFor(base, kind, id)
        if (!f.exists()) return 0
        val len = f.readText().length
        return if (len == 0) 0 else (len + PEDAZO - 1) / PEDAZO
    }

    /** Pedazo i (en caracteres) de la lectura id; "" si no existe. */
    fun pedazo(base: File, id: String, i: Int): String = pedazo(base, "lectura", id, i)

    /** Pedazo i (en caracteres) del paquete kind/id; "" si no existe. */
    fun pedazo(base: File, kind: String, id: String, i: Int): String {
        val f = fileFor(base, kind, id)
        if (!f.exists()) return ""
        val text = f.readText()
        val from = i * PEDAZO
        if (from >= text.length) return ""
        return text.substring(from, minOf(from + PEDAZO, text.length))
    }

    /** El contenido entero de un paquete chico (un resultado); "" si no existe. */
    fun contenido(base: File, kind: String, id: String): String {
        val f = fileFor(base, kind, id)
        return if (!f.exists()) "" else try { f.readText() } catch (_: Exception) { "" }
    }

    /** Largo en caracteres de la lectura id; -1 si no existe. */
    fun largo(base: File, id: String): Int {
        val f = fileFor(base, id)
        return if (!f.exists()) -1 else f.readText().length
    }

    /** La página confirma que guardó el paquete: solo con el largo exacto se borra. */
    fun acuse(base: File, id: String, largoDeclarado: Int): Boolean = acuse(base, "lectura", id, largoDeclarado)

    /** Acuse de un paquete de cualquier clase: solo con el largo exacto se borra. */
    fun acuse(base: File, kind: String, id: String, largoDeclarado: Int): Boolean {
        val f = fileFor(base, kind, id)
        if (!f.exists()) { anotar(base, "shell: acuse de $kind $id pero el archivo ya no está"); return false }
        val real = f.readText().length
        return if (real == largoDeclarado) {
            f.delete()
            anotar(base, "shell: acuse de $kind $id correcto ($real caracteres); archivo borrado")
            true
        } else {
            anotar(base, "shell: acuse de $kind $id con largo $largoDeclarado pero el archivo tiene $real; no se borra")
            false
        }
    }

    @Synchronized fun anotar(base: File, texto: String) {
        try {
            val f = logFile(base)
            val hora = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            f.appendText("$hora $texto\n")
            // La bitácora se mantiene corta: las últimas ~300 líneas.
            val lines = f.readLines()
            if (lines.size > 300) f.writeText(lines.takeLast(300).joinToString("\n") + "\n")
        } catch (_: Exception) {}
    }

    fun bitacora(base: File): String {
        val f = logFile(base)
        if (!f.exists()) return ""
        return try { f.readText().takeLast(6000) } catch (_: Exception) { "" }
    }
}
