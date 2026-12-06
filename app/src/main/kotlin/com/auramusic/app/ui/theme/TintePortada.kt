package com.auramusic.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext

/**
 * Tinte de fondo sacado de una portada o foto (idea tomada de SimpMusic): un
 * color de la imagen con saturación, oscurecido lo justo para que el texto
 * blanco se lea (contraste ≥ 4.5:1). Sin imagen, con [activo] en false o con un
 * tema claro (el texto es oscuro y no se leería), es el fondo del tema (Monet).
 * Cambia con una transición suave.
 *
 * Rendimiento (medido en un ZTE Blade A31 Lite): el reproductor se compone de
 * nuevo cada vez que se abre, y antes el tinte empezaba en el color base y se
 * animaba 600 ms hasta el de la portada justo durante la apertura. Ahora el color
 * de cada portada se recuerda ([ColorPortada.recordado]) y se empieza en él: al reabrir
 * no hay que calcular ni animar nada. Quien lo use debe leer el State al DIBUJAR
 * (drawBehind), no al componer, para que la animación no recomponga la pantalla.
 * Con [animar] en false el color cambia de golpe (p. ej. el reproductor oculto: su
 * fundido de 600 ms pedía fotogramas que nadie veía).
 */
@Composable
fun rememberTintePortada(url: String?, activo: Boolean = true, animar: Boolean = true): State<Color> {
    val base = MaterialTheme.colorScheme.background
    val contexto = LocalContext.current
    val temaOscuro = base.luminance() < 0.5f
    val usaPortada = activo && temaOscuro && !url.isNullOrBlank()
    var objetivo by remember { mutableStateOf(if (usaPortada) ColorPortada.recordado(url) ?: base else base) }
    LaunchedEffect(url, activo, base) {
        // 1.4.4: el color sale de ColorPortada (el mismo que usa el visor de letras), ya
        // oscurecido lo justo para que el texto blanco se lea.
        objetivo = if (!usaPortada) base else ColorPortada.deLaUrl(contexto, url!!) ?: base
    }
    // Algo más lento que el cambio de portada: el color acompaña sin distraer.
    return animateColorAsState(objetivo, if (animar) tween(600, easing = Movimiento.Estandar) else snap(), label = "tintePortada")
}

