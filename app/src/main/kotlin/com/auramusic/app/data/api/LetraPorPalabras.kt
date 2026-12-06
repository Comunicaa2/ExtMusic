package com.auramusic.app.data.api

/*
 * Tiempos por palabra de la letra (ExtMusic 1.4.5).
 *
 * LRCLIB, además del .lrc (una hora por línea), manda un «lyricsfile» (YAML) con la hora en que
 * empieza cada palabra. El relleno letra por letra del visor lo usa cuando existe: una línea como
 * «Yeah, you can call me lover boy» tiene casi 2 s de silencio entre «Yeah,» y «you», y repartir
 * el avance parejo por toda la línea dejaba el relleno muy por delante de la voz. Sin este dato
 * (KuGou, letras descargadas, versiones sin palabras) el relleno sigue siendo estimado.
 *
 * No se usa ninguna biblioteca de YAML: solo se leen las claves text, start_ms y end_ms y todo lo
 * que no cuadre (comillas raras, texto en varias líneas, palabras que no suman la línea) se
 * descarta y esa línea cae al cálculo estimado.
 */

/** Una palabra con su texto tal como viene (con el espacio final) y cuándo empieza. */
data class PalabraLetra(val texto: String, val inicioMs: Long)

/** Las palabras de una línea y cuándo termina de cantarse la última. */
data class PalabrasDeLinea(val palabras: List<PalabraLetra>, val finMs: Long)

internal class LineaConPalabras(val texto: String, val inicioMs: Long, val palabras: PalabrasDeLinea)

private val VARIOS_ESPACIOS = Regex("\\s+")

internal fun normalizarLinea(s: String): String = s.trim().replace(VARIOS_ESPACIOS, " ")

private fun valorYaml(resto: String): String {
    val v = resto.trim()
    return when {
        v.length >= 2 && v.startsWith("'") && v.endsWith("'") -> v.substring(1, v.length - 1).replace("''", "'")
        v.length >= 2 && v.startsWith("\"") && v.endsWith("\"") ->
            v.substring(1, v.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        else -> v
    }
}

/** Líneas con palabras del lyricsfile; las que no se entienden no aparecen. */
internal fun leerLyricsfile(yaml: String): List<LineaConPalabras> {
    val res = ArrayList<LineaConPalabras>()
    var enLineas = false
    var sangriaLinea = -1
    var texto: String? = null
    var inicio = -1L
    var fin = -1L
    var enPalabras = false
    var palabraPendiente: String? = null
    var palabras = ArrayList<PalabraLetra>()

    fun cerrarLinea() {
        val t = texto
        if (t != null && inicio >= 0 && palabras.isNotEmpty()) {
            val ultimo = palabras.last().inicioMs
            res += LineaConPalabras(t, inicio, PalabrasDeLinea(palabras, if (fin > ultimo) fin else ultimo + 600L))
        }
        texto = null; inicio = -1L; fin = -1L; enPalabras = false; palabraPendiente = null
        palabras = ArrayList()
    }

    for (crudo in yaml.lineSequence()) {
        val t = crudo.trimStart()
        if (t.isEmpty()) continue
        if (!enLineas) { if (t.trimEnd() == "lines:") enLineas = true; continue }
        val sangria = crudo.length - t.length
        when {
            t.startsWith("- text:") -> {
                val v = valorYaml(t.removePrefix("- text:"))
                if (sangriaLinea < 0) sangriaLinea = sangria
                if (sangria <= sangriaLinea) { cerrarLinea(); texto = v } else palabraPendiente = v
            }
            t.startsWith("start_ms:") -> {
                val n = t.removePrefix("start_ms:").trim().toLongOrNull() ?: continue
                if (enPalabras) { palabraPendiente?.let { palabras += PalabraLetra(it, n) }; palabraPendiente = null }
                else inicio = n
            }
            t.startsWith("end_ms:") -> if (!enPalabras) fin = t.removePrefix("end_ms:").trim().toLongOrNull() ?: -1L
            t.trimEnd() == "words:" -> enPalabras = true
        }
    }
    cerrarLinea()
    return res
}

private fun coherente(c: LineaConPalabras): Boolean {
    val p = c.palabras.palabras
    if (p.isEmpty()) return false
    if (p.zipWithNext().any { (a, b) -> b.inicioMs < a.inicioMs }) return false
    // Las palabras pegadas tienen que dar exactamente la línea (menos espacios de los extremos).
    return p.joinToString("") { it.texto }.trim() == c.texto.trim()
}

/**
 * Pone a cada línea sincronizada sus palabras, buscando en [archivo] la línea con el mismo texto
 * y la hora más cercana (menos de 2 s). Sin archivo, o si algo no cuadra, devuelve las líneas
 * tal cual.
 */
internal fun ponerPalabras(lineas: List<LyricLine>, archivo: String?): List<LyricLine> {
    if (archivo.isNullOrBlank()) return lineas
    val delArchivo = runCatching { leerLyricsfile(archivo) }.getOrNull().orEmpty()
        .filter { coherente(it) }
    if (delArchivo.isEmpty()) return lineas
    val porTexto = delArchivo.groupBy { normalizarLinea(it.texto) }
    return lineas.map { l ->
        if (l.text.isBlank()) l
        else porTexto[normalizarLinea(l.text)]
            ?.filter { kotlin.math.abs(it.inicioMs - l.timeMs) <= 2_000L }
            ?.minByOrNull { kotlin.math.abs(it.inicioMs - l.timeMs) }
            ?.let { l.copy(palabras = it.palabras) } ?: l
    }
}
