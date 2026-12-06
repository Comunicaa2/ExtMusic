package com.auramusic.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.ColorUtils
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Color de una portada para teñir el fondo (ExtMusic 1.4.4): UN solo cálculo para el
 * reproductor, las letras, la colección y el artista, así la misma canción da el mismo
 * color en todas partes.
 *
 * Idea: el tono que más ocupa, no el «swatch» más oscuro. Se cuentan los píxeles con color
 * (se ignoran los casi negros, blancos y grises), cada uno pesa lo que de colorido es, y se
 * elige el tono con más peso en una ventana de 3 cubos de 10°. Después se ajusta en HSL a un
 * rango vistoso y se oscurece lo justo para que el texto blanco se lea (contraste ≥ 4,5).
 * Una portada sin color (en blanco y negro, casi toda negra o blanca) da un gris azulado
 * oscuro, no el color de un detalle suelto.
 */
internal object ColorPortada {
    private const val CUBOS = 36
    private const val CROMA_MIN = 0.12      // por debajo es gris
    private const val BRILLO_MIN = 30       // por debajo es casi negro (0..255)
    private const val COBERTURA_MIN = 0.08  // con menos de esto de color, la portada es neutra
    private const val CONTRASTE_TEXTO = 4.5
    private const val PESO_PIEL = 0.35

    /** Colores ya calculados por portada (las últimas 64): reabrir no repite el cálculo. */
    private val recordados = android.util.LruCache<String, Color>(64)

    /** El color ya calculado de [url], o null si aún no se ha calculado. */
    fun recordado(url: String?): Color? = if (url.isNullOrBlank()) null else recordados.get(url)

    /**
     * El color de la portada [url] (la pide a Coil a 128 px, como siempre), o null si no
     * cargó. Lo usan el reproductor, las letras, la colección y el artista: la misma
     * portada da el mismo color en todas partes.
     */
    suspend fun deLaUrl(contexto: Context, url: String): Color? {
        recordado(url)?.let { return it }
        return withContext(Dispatchers.Default) {
            val peticion = ImageRequest.Builder(contexto).data(url).size(128).allowHardware(false).build()
            val bitmap = (contexto.imageLoader.execute(peticion) as? SuccessResult)
                ?.drawable?.let { it as? BitmapDrawable }?.bitmap
            bitmap?.let { Color(calcular(it)).also { c -> recordados.put(url, c) } }
        }
    }

    /** Color de arriba del degradado (ARGB opaco). */
    fun calcular(b: Bitmap): Int {
        val ancho = b.width
        val alto = b.height
        val paso = max(1, max(ancho, alto) / 64) // ~64 muestras por lado
        val peso = DoubleArray(CUBOS)
        val sat = DoubleArray(CUBOS)
        val vx = DoubleArray(CUBOS)
        val vy = DoubleArray(CUBOS)
        var total = 0
        var conColor = 0
        var sumaL = 0.0
        val fila = IntArray(ancho)
        var y = 0
        while (y < alto) {
            b.getPixels(fila, 0, ancho, 0, y, ancho, 1)
            var x = 0
            while (x < ancho) {
                val c = fila[x]
                x += paso
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val bl = c and 255
                val mx = max(r, max(g, bl))
                val mn = min(r, min(g, bl))
                total++
                sumaL += (mx + mn) / 510.0
                val croma = (mx - mn) / 255.0
                if (mx < BRILLO_MIN || croma < CROMA_MIN) continue
                conColor++
                val tono = tonoDe(r, g, bl, mx, mn)
                val cubo = ((tono / 360.0) * CUBOS).toInt().coerceIn(0, CUBOS - 1)
                val brillo = mx / 255.0
                val satHsv = croma / brillo
                // La piel (naranja suave) ocupa mucho de las fotos y no es «el color» de la
                // portada: pesa un tercio. Si no hay otro color, igual gana.
                val w = if (tono in 8.0..42.0 && satHsv in 0.20..0.62 && brillo in 0.35..0.98) croma * PESO_PIEL else croma
                peso[cubo] += w
                sat[cubo] += w * satHsv // saturación HSV ponderada
                val rad = Math.toRadians(tono)
                vx[cubo] += w * cos(rad)
                vy[cubo] += w * sin(rad)
            }
            y += paso
        }
        if (total == 0) return neutro(0.1)
        if (conColor < total * COBERTURA_MIN) return neutro(sumaL / total)

        // Ventana de 3 cubos vecinos con más peso.
        var mejor = 0
        var mejorPeso = -1.0
        for (i in 0 until CUBOS) {
            val p = peso[(i + CUBOS - 1) % CUBOS] + peso[i] + peso[(i + 1) % CUBOS]
            if (p > mejorPeso) { mejorPeso = p; mejor = i }
        }
        var sx = 0.0; var sy = 0.0; var ss = 0.0; var sp = 0.0
        for (d in -1..1) {
            val k = (mejor + d + CUBOS) % CUBOS
            sx += vx[k]; sy += vy[k]; ss += sat[k]; sp += peso[k]
        }
        if (sp <= 0.0) return neutro(sumaL / total)
        var tono = Math.toDegrees(atan2(sy, sx))
        if (tono < 0) tono += 360.0
        val saturacion = (ss / sp * 1.15).coerceIn(0.50, 0.85)
        return oscurecerParaTexto(ColorUtils.HSLToColor(floatArrayOf(tono.toFloat(), saturacion.toFloat(), 0.36f)))
    }

    /** Gris azulado oscuro; algo más claro si la portada es clara. */
    private fun neutro(luzMedia: Double): Int {
        val l = (0.16 + 0.18 * luzMedia).coerceIn(0.18, 0.30)
        return ColorUtils.HSLToColor(floatArrayOf(215f, 0.14f, l.toFloat()))
    }

    private fun tonoDe(r: Int, g: Int, b: Int, mx: Int, mn: Int): Double {
        val d = (mx - mn).toDouble()
        val h = when (mx) {
            r -> ((g - b) / d) % 6.0
            g -> (b - r) / d + 2.0
            else -> (r - g) / d + 4.0
        } * 60.0
        return if (h < 0) h + 360.0 else h
    }

    /** Baja el brillo hasta que el blanco tenga contraste suficiente encima. */
    private fun oscurecerParaTexto(argb: Int): Int {
        var c = argb or (0xFF shl 24)
        var paso = 0
        while (ColorUtils.calculateContrast(android.graphics.Color.WHITE, c) < CONTRASTE_TEXTO && paso < 14) {
            c = ColorUtils.blendARGB(c, android.graphics.Color.BLACK, 0.08f)
            paso++
        }
        return c
    }
}
