package com.auramusic.app.ui.components

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.TextUnit
import com.auramusic.app.data.api.PalabrasDeLinea

/*
 * Línea de la letra que se va rellenando letra por letra (ExtMusic 1.4.4), como en las
 * letras de Kernl Music: lo ya cantado en blanco, lo que falta en gris y una transición
 * suave de ~1,5 letras en el borde.
 *
 * No hay datos por palabra: LRCLIB y KuGou solo dan la hora de inicio de cada línea. El
 * avance se calcula con el inicio de la línea y el de la siguiente (el visor ya mete un
 * «♫» cuando hay un silencio largo, así que la siguiente marca es el final real o el
 * estimado), con un tope de MS_POR_LETRA por letra para que una línea corta seguida de
 * un silencio no se rellene despacio.
 *
 * Rendimiento: el texto se mide una vez (el mismo Text de siempre, en gris) y el relleno
 * se DIBUJA encima con ese diseño ya medido, en su propia capa. La posición se lee dentro
 * del dibujo, así no recompone ni vuelve a medir.
 *
 * El relleno se repinta en los mismos fotogramas que el fondo que gira (`latido`, ~26 por
 * segundo, ya limitados a propósito para gastar poco en gama baja) y entre un tic de posición
 * y el siguiente avanza con el reloj. Si solo se repintara con cada tic (10 por segundo), esos
 * tics caerían entre los fotogramas del fondo y añadirían ~12 % de fotogramas: en el J7, +8 %
 * de CPU en el visor.
 */

// Lo que tarda una letra en cantarse, medido sobre las marcas de LRCLIB de líneas seguidas
// (80–95 ms por letra). Con 160 el relleno iba casi el doble de lento que la voz en las líneas
// con hueco largo hasta la siguiente (1.4.4: «totalmente desincronizada»).
private const val MS_POR_LETRA = 90L
private const val MARGEN_FIN_MS = 300L
private const val MIN_DURACION_MS = 400L

/** Cuánto dura el borde suave del relleno, en letras. */
private const val BORDE_EN_LETRAS = 1.0f

/**
 * Cuánto se adelanta el relleno con tiempos por palabra (1.4.5): el ojo da por tarde lo que se
 * enciende justo cuando suena, y entre el reloj del reproductor, el repintado y la salida del
 * audio siempre se pierden unas decenas de milisegundos.
 */
private const val ADELANTO_PALABRAS_MS = 120L

/**
 * Cada cuántos latidos del fondo (~26 por segundo) se repinta el relleno. En un móvil con memoria de
 * sobra, en cada uno (se desliza sin tirones); en uno modesto, cada 4.º (~6 por segundo), que fue lo
 * que midió en el J7 el menor gasto de CPU y de fotogramas.
 */
private const val MEMORIA_PARA_REPINTAR_SIEMPRE = 3_500_000_000L
private fun latidosPorRepintado(contexto: Context): Int {
    val info = ActivityManager.MemoryInfo()
    contexto.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
    return if (info.totalMem >= MEMORIA_PARA_REPINTAR_SIEMPRE) 1 else 4
}

/** Gris de las líneas que no suenan (el mismo del visor). */
private val Apagada = Color.White.copy(alpha = 0.35f)
private val Cantada = Color.White
private val SinColor = Color.White.copy(alpha = 0f)

/**
 * Lo que tarda en cantarse una línea de [letras] letras que empieza en [inicioMs] y cuya
 * siguiente marca es [finMs] (null: no hay otra, se estima como en el visor).
 */
internal fun duracionCantadaMs(letras: Int, inicioMs: Long, finMs: Long?): Long {
    val porTexto = letras * MS_POR_LETRA
    val hasta = if (finMs != null) finMs - inicioMs - MARGEN_FIN_MS
    else (1_500L + letras * 110L).coerceIn(3_000L, 7_000L)
    return minOf(porTexto, hasta).coerceAtLeast(MIN_DURACION_MS)
}

/**
 * Posición del borde del relleno, en letras: 0 al empezar la línea y `letras + BORDE_EN_LETRAS`
 * (todo en blanco, borde incluido) al terminar de cantarse. Antes de empezar o después, se
 * queda en los extremos.
 */
internal fun bordeEnLetras(posMs: Long, inicioMs: Long, duracionMs: Long, letras: Int): Float {
    val avance = ((posMs - inicioMs).toFloat() / duracionMs).coerceIn(0f, 1f)
    return avance * (letras + BORDE_EN_LETRAS)
}

/**
 * Las palabras de una línea con su posición en el texto (1.4.5, tiempos de LRCLIB): para cada
 * una, desde qué letra empieza, cuántas letras tiene sin el espacio, cuándo empieza y cuánto
 * se tarda en rellenarla (nunca más que lo que queda hasta la siguiente).
 */
internal class MapaPalabras(
    val inicioMs: LongArray, val desde: IntArray, val largo: IntArray, val duracionMs: LongArray
)

private const val MS_POR_LETRA_PALABRA = 110L
private const val MS_BASE_PALABRA = 200L

/** null si las palabras no son exactamente el texto de la línea: entonces se usa el cálculo estimado. */
internal fun mapaDePalabras(texto: String, p: PalabrasDeLinea?): MapaPalabras? {
    val ps = p?.palabras ?: return null
    if (ps.isEmpty()) return null
    val completo = ps.joinToString("") { it.texto }
    if (completo.trim() != texto.trim()) return null
    val margen = completo.length - completo.trimStart().length
    val n = ps.size
    val inicio = LongArray(n) { ps[it].inicioMs }
    val desde = IntArray(n); val largo = IntArray(n); val dur = LongArray(n)
    var acumulado = 0
    for (i in 0 until n) {
        desde[i] = (acumulado - margen).coerceAtLeast(0)
        largo[i] = ps[i].texto.trim().length
        acumulado += ps[i].texto.length
        val siguiente = if (i + 1 < n) inicio[i + 1] else p.finMs
        dur[i] = minOf(siguiente - inicio[i], largo[i] * MS_POR_LETRA_PALABRA + MS_BASE_PALABRA).coerceAtLeast(120L)
    }
    return MapaPalabras(inicio, desde, largo, dur)
}

/**
 * Borde del relleno (en letras) con tiempos por palabra: cada palabra se rellena desde que empieza
 * y, si la siguiente tarda en llegar (una pausa), el relleno se queda al final de la palabra
 * esperándola, ya entera en blanco (el borde suave sale de la palabra). La última, igual.
 */
internal fun bordeConPalabras(m: MapaPalabras, posMs: Long): Float {
    if (posMs < m.inicioMs[0]) return 0f
    var w = m.inicioMs.size - 1
    while (w > 0 && m.inicioMs[w] > posMs) w--
    val avance = ((posMs - m.inicioMs[w]).toFloat() / m.duracionMs[w]).coerceIn(0f, 1f)
    // La palabra termina con su borde ya fuera: se queda entera en blanco mientras espera a la siguiente.
    return m.desde[w] + avance * (m.largo[w] + BORDE_EN_LETRAS)
}

/**
 * La línea que suena, con el relleno letra por letra. [posMs] ya trae el retraso de letra
 * de Ajustes. Mismo texto y mismo estilo que la línea normal del visor (por eso TalkBack la
 * lee igual); solo cambia cómo se pinta.
 */
@Composable
internal fun TextoLetraPorLetra(
    texto: String,
    inicioMs: Long,
    finMs: Long?,
    posMs: () -> Long,
    latido: () -> Float,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    modifier: Modifier = Modifier,
    palabras: PalabrasDeLinea? = null
) {
    val contexto = LocalContext.current
    val mapa = remember(texto, palabras) { mapaDePalabras(texto, palabras) }
    val diseno = remember { arrayOfNulls<TextLayoutResult>(1) }
    val duracion = remember(texto, inicioMs, finMs) { duracionCantadaMs(texto.length, inicioMs, finMs) }
    val posActual by rememberUpdatedState(posMs)
    val latidoActual by rememberUpdatedState(latido)
    // Con poca memoria, repintar cada 4.º latido del fondo (~6/s, una letra por repintado) le quita tres
    // cuartas partes del trabajo de dibujo al hilo principal; con memoria de sobra, cada latido (más
    // fluido). Solo invalida cuando el valor cambia, no con cada latido.
    val porRepintado = remember { latidosPorRepintado(contexto) }
    val medioLatido = remember { derivedStateOf { (latidoActual() / porRepintado).toInt() } }
    // Última posición leída y cuándo cambió (para suavizar entre un tic y el siguiente).
    val ultima = remember { LongArray(2) }
    Box(modifier) {
        // El texto gris queda quieto en su propia capa...
        BasicText(
            text = texto,
            style = TextStyle(color = Apagada, fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Bold),
            onTextLayout = { diseno[0] = it }
        )
        // ...y el relleno va en otra encima (graphicsLayer = su propia capa de dibujo): cada
        // tic solo vuelve a grabar esta, no el texto gris. En el J7 dibujarlo todo junto
        // costaba ~4 s más de CPU por minuto.
        Box(
            Modifier.matchParentSize().graphicsLayer().drawBehind {
                val d = diseno[0] ?: return@drawBehind
                // Lee el latido AQUÍ (al dibujar): cada latido repinta, no recompone. La posición se
                // lee SIN suscribirse: si no, cada tic (10/s) repintaría por su cuenta, fuera de los
                // fotogramas del fondo, y sumaba ~14 % de fotogramas. Entre tics avanza el reloj.
                medioLatido.value
                val pos = Snapshot.withoutReadObservation { posActual() }
                val ahora = SystemClock.uptimeMillis()
                if (pos != ultima[0]) { ultima[0] = pos; ultima[1] = ahora }
                // La posición llega cada 100 ms; entre tics se avanza con el reloj (como mucho 100 ms).
                // Si lleva más de 250 ms sin cambiar (pausa, cargando), no se avanza nada.
                val desde = ahora - ultima[1]
                val extra = if (desde < 250L) desde.coerceAtMost(100L) else 0L
                val borde = mapa?.let { bordeConPalabras(it, pos + extra + ADELANTO_PALABRAS_MS) }
                    ?: bordeEnLetras(pos + extra, inicioMs, duracion, texto.length)
                pintarRelleno(d, borde, texto.length)
            }
        )
    }
}

private fun DrawScope.pintarRelleno(d: TextLayoutResult, borde: Float, letras: Int) {
    // Si el diseño medido no es el de este texto (cambió justo ahora), no se pinta nada.
    if (letras == 0 || d.layoutInput.text.text.length != letras || borde <= 0f) return
    // Escritura de derecha a izquierda: sin relleno gradual, se ilumina entera como antes.
    // alpha = 1f en todos los drawText: el diseño se midió con el gris al 35 % y, sin esto,
    // el relleno hereda esa transparencia y «lo cantado» sale casi igual de apagado.
    if (d.getParagraphDirection(0) == ResolvedTextDirection.Rtl) {
        drawText(d, color = Cantada, alpha = 1f)
        return
    }
    if (borde >= letras + BORDE_EN_LETRAS) {
        drawText(d, color = Cantada, alpha = 1f)
        return
    }
    val k = borde.toInt().coerceAtMost(letras - 1)
    val caja = d.getBoundingBox(k)
    val xBorde = caja.left + (borde - k) * caja.width
    val linea = d.getLineForOffset(k)
    val letrasEnLinea = (d.getLineEnd(linea) - d.getLineStart(linea)).coerceAtLeast(1)
    val anchoLetra = (d.getLineRight(linea) - d.getLineLeft(linea)) / letrasEnLinea
    val pincel = Brush.horizontalGradient(
        colors = listOf(Cantada, SinColor),
        startX = xBorde - BORDE_EN_LETRAS * anchoLetra,
        endX = xBorde
    )
    // Renglones de arriba: enteros en blanco; el del borde, con el degradado; los de
    // abajo, nada (siguen en gris).
    if (linea > 0) {
        clipRect(top = 0f, bottom = d.getLineTop(linea)) { drawText(d, color = Cantada, alpha = 1f) }
    }
    clipRect(top = d.getLineTop(linea), bottom = d.getLineBottom(linea)) {
        drawText(d, brush = pincel, alpha = 1f)
    }
}
