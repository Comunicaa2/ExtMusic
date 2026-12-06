package com.auramusic.app.ui.components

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.TextUnit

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

private const val MS_POR_LETRA = 160L
private const val MARGEN_FIN_MS = 300L
private const val MIN_DURACION_MS = 400L

/** Cuánto dura el borde suave del relleno, en letras. */
private const val BORDE_EN_LETRAS = 1.5f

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
    modifier: Modifier = Modifier
) {
    val diseno = remember { arrayOfNulls<TextLayoutResult>(1) }
    val duracion = remember(texto, inicioMs, finMs) { duracionCantadaMs(texto.length, inicioMs, finMs) }
    val posActual by rememberUpdatedState(posMs)
    val latidoActual by rememberUpdatedState(latido)
    // El borde avanza como mucho ~6 letras por segundo: repintar cada 4.º latido del fondo
    // (~6/s, una letra por repintado) le quita tres cuartas partes del trabajo de dibujo al hilo
    // principal. Solo invalida cuando el valor cambia, no con cada latido.
    val medioLatido = remember { derivedStateOf { (latidoActual() / 4f).toInt() } }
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
                pintarRelleno(d, bordeEnLetras(pos + extra, inicioMs, duracion, texto.length), texto.length)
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
