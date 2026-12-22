package com.auramusic.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.auramusic.app.domain.model.AppSettings
import com.auramusic.app.domain.model.TemaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Tema «Personalizado»: una foto de la persona como fondo de las pantallas principales. */
class FotoFondo(val imagen: ImageBitmap, val velo: Float)

val LocalFotoFondo = staticCompositionLocalOf<FotoFondo?> { null }
private val LocalEsquemaOpaco = staticCompositionLocalOf<ColorScheme?> { null }

private const val LADO_MAXIMO = 1920

fun archivoFondo(contexto: Context) = File(contexto.filesDir, "fondo.jpg")

/** Guarda una copia reducida y derecha de la foto elegida; false si no se pudo leer. */
suspend fun guardarFondo(contexto: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        fun abrir() = contexto.contentResolver.openInputStream(uri) ?: error("sin acceso")
        val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        abrir().use { BitmapFactory.decodeStream(it, null, medidas) }
        var muestra = 1
        while (max(medidas.outWidth, medidas.outHeight) / muestra > LADO_MAXIMO) muestra *= 2
        val leida = abrir().use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = muestra })
        } ?: error("no es una imagen")
        // Las fotos de cámara traen el giro aparte.
        val giro = abrir().use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
        val derecha = if (giro == 0f) leida else Bitmap.createBitmap(
            leida, 0, 0, leida.width, leida.height, Matrix().apply { postRotate(giro) }, true)
        val temporal = File(contexto.filesDir, "fondo.tmp")
        temporal.outputStream().use { derecha.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        check(temporal.renameTo(archivoFondo(contexto)))
    }.onFailure { Log.w("Fondo", "No se pudo guardar la foto: ${it.javaClass.simpleName}") }.isSuccess
}

/**
 * La foto lista para pintar. El difuminado se calcula UNA vez sobre una copia pequeña
 * (no cuesta nada al dibujar y sirve en cualquier Android). El velo sale solo de lo
 * clara que sea la foto, para que el texto blanco se lea.
 */
private fun preparar(archivo: File, difuminado: Int): FotoFondo? {
    // Difuminada acaba en 270 px de ancho: se lee ya reducida (menos memoria y menos espera).
    val opciones = BitmapFactory.Options()
    if (difuminado > 0) {
        val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(archivo.path, medidas)
        var muestra = 1
        while (medidas.outWidth / (muestra * 2) >= 270) muestra *= 2
        opciones.inSampleSize = muestra
    }
    val original = BitmapFactory.decodeFile(archivo.path, opciones) ?: return null
    val lista = if (difuminado <= 0) original else {
        val ancho = 270.coerceAtMost(original.width)
        val pequena = Bitmap.createScaledBitmap(
            original, ancho, max(1, original.height * ancho / original.width), true)
        desenfocar(pequena, max(1, (difuminado * 14f / 100f).roundToInt()))
    }
    val muestra = Bitmap.createScaledBitmap(lista, 24, 48, true)
    val pixeles = IntArray(24 * 48).also { muestra.getPixels(it, 0, 24, 0, 0, 24, 48) }
    val luces = pixeles.map {
        (0.299f * (it shr 16 and 255) + 0.587f * (it shr 8 and 255) + 0.114f * (it and 255)) / 255f
    }.sorted()
    // La cuarta parte más clara manda: un cielo blanco a media foto también cuenta.
    val clara = luces[luces.size * 3 / 4]
    return FotoFondo(lista.asImageBitmap(), ((clara - 0.2f) * 0.9f).coerceIn(0f, 0.65f))
}

/** Desenfoque de caja en tres pasadas (se parece a uno gaussiano). */
private fun desenfocar(origen: Bitmap, radio: Int): Bitmap {
    val w = origen.width
    val h = origen.height
    var a = IntArray(w * h).also { origen.getPixels(it, 0, w, 0, 0, w, h) }
    var b = IntArray(w * h)
    fun pasada(largo: Int, lineas: Int, paso: Int, salto: Int) {
        val n = radio * 2 + 1
        for (l in 0 until lineas) {
            val base = l * salto
            var r = 0; var g = 0; var az = 0
            fun px(i: Int) = a[base + i.coerceIn(0, largo - 1) * paso]
            for (i in -radio..radio) px(i).let { r += it shr 16 and 255; g += it shr 8 and 255; az += it and 255 }
            for (i in 0 until largo) {
                b[base + i * paso] = -0x1000000 or (r / n shl 16) or (g / n shl 8) or (az / n)
                val entra = px(i + radio + 1); val sale = px(i - radio)
                r += (entra shr 16 and 255) - (sale shr 16 and 255)
                g += (entra shr 8 and 255) - (sale shr 8 and 255)
                az += (entra and 255) - (sale and 255)
            }
        }
        a = b.also { b = a }
    }
    repeat(3) { pasada(w, h, 1, w); pasada(h, w, w, 1) }
    return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
}

/** Pinta la foto recortada a pantalla completa, con su velo. Sin foto no hace nada. */
@Composable
fun Modifier.fondoFoto(): Modifier {
    val foto = LocalFotoFondo.current ?: return this
    return this.drawBehind {
        val img = foto.imagen
        val escala = max(size.width / img.width, size.height / img.height)
        val ancho = (size.width / escala).roundToInt().coerceIn(1, img.width)
        val alto = (size.height / escala).roundToInt().coerceIn(1, img.height)
        drawImage(
            img, srcOffset = IntOffset((img.width - ancho) / 2, (img.height - alto) / 2),
            srcSize = IntSize(ancho, alto),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
        )
        drawRect(Color.Black.copy(alpha = foto.velo))
    }
}

/**
 * El tema de la app. Con «Personalizado» y una foto guardada, el fondo y las barras de
 * arriba quedan transparentes para que se vea; si no hay foto, es el Oscuro tal cual.
 */
@Composable
fun TemaConFoto(ajustes: AppSettings, content: @Composable () -> Unit) {
    val contexto = LocalContext.current
    val personalizado = ajustes.tema == TemaApp.PERSONALIZADO
    var foto by remember { mutableStateOf<FotoFondo?>(null) }
    LaunchedEffect(personalizado, ajustes.fondoVersion, ajustes.fondoDifuminado) {
        foto = if (!personalizado) null else withContext(Dispatchers.Default) {
            runCatching { preparar(archivoFondo(contexto), ajustes.fondoDifuminado) }.getOrNull()
        }
    }
    AuraMusicTheme(tema = ajustes.tema) {
        val opaco = MaterialTheme.colorScheme
        CompositionLocalProvider(LocalFotoFondo provides foto, LocalEsquemaOpaco provides opaco) {
            MaterialTheme(
                colorScheme = if (foto == null) opaco
                    else opaco.copy(background = Color.Transparent, surface = Color.Transparent),
                typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content
            )
        }
    }
}

/** Para lo que va encima o no lleva foto (reproductor, artista, álbum): el fondo de siempre. */
@Composable
fun ConFondoOpaco(content: @Composable () -> Unit) {
    val esquema = LocalEsquemaOpaco.current ?: MaterialTheme.colorScheme
    MaterialTheme(colorScheme = esquema, typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes, content = content)
}
