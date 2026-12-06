package com.auramusic.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Escribe un backup sin tocar el archivo elegido mientras se genera. Hasta la 1.4.2
 * el destino se abría (y se vaciaba) antes de generar el contenido: si algo fallaba
 * o Android cerraba la app, la copia anterior quedaba en 10 bytes.
 *
 * Y desde la 1.4.4 nunca se escribe sobre un archivo que ya tiene contenido
 * ([DestinoOcupado]): el selector deja elegir uno sin preguntar.
 *
 * 1. Todo va a un temporal de la caché, que se lee entero (gzip comprueba su CRC).
 * 2. Solo entonces se abre el destino y se copian los bytes.
 * 3. Se relee el destino y se compara.
 *
 * Queda un hueco: si la app muere durante la copia final, el archivo nuevo puede
 * quedar cortado. Las copias anteriores no se tocan. Si un destino (nube) no dice su
 * tamaño se intenta leer su primer byte; si tampoco se puede, se escribe como antes.
 */
object EscrituraRespaldo {
    private const val TAG = "Respaldo"
    private const val PREFIJO = "respaldo-"
    private const val SUFIJO = ".tmp"

    /** El archivo elegido ya tiene contenido: no se sobrescribe. */
    class DestinoOcupado : IOException("El archivo elegido ya tiene contenido")

    private enum class Destino { VACIO, OCUPADO, NO_SE_SABE }

    /** [generar] escribe el contenido sin comprimir; aquí se comprime con gzip. */
    fun escribir(contexto: Context, destino: Uri, generar: (OutputStream) -> Unit) {
        // Antes de generar nada, y fuera del try: un archivo ocupado no se toca.
        val estado = estadoDestino(contexto, destino)
        if (estado == Destino.OCUPADO) throw DestinoOcupado()
        var temporal: File? = null
        var destinoAbierto = false
        try {
            // Restos de una exportación que no terminó (la app se cerró a mitad).
            contexto.cacheDir.listFiles { f -> f.name.startsWith(PREFIJO) && f.name.endsWith(SUFIJO) }
                ?.forEach { it.delete() }
            val listo = File.createTempFile(PREFIJO, SUFIJO, contexto.cacheDir).also { temporal = it }
            GZIPOutputStream(listo.outputStream()).use(generar)
            GZIPInputStream(listo.inputStream()).use { huella(it) }   // falla si no se puede leer entero
            val esperada = listo.inputStream().use { huella(it) }

            val salida = contexto.contentResolver.openOutputStream(destino, "wt")
                ?: throw IOException("No se pudo abrir el archivo de destino")
            destinoAbierto = true
            salida.use { s ->
                listo.inputStream().use { it.copyTo(s) }
                aDisco(s)
            }

            // Algunos destinos (nube) no dejan releer: entonces no hay con qué comparar.
            val escrita = runCatching { contexto.contentResolver.openInputStream(destino)?.use { huella(it) } }
                .onFailure { Log.w(TAG, "No se pudo releer la copia: ${it.javaClass.simpleName}") }
                .getOrNull()
            if (escrita != null && escrita != esperada) throw IOException("La copia guardada no coincide")
        } catch (e: Throwable) {
            // Si seguro era nuevo, lo que haya es un parcial de ahora: se borra.
            if (estado == Destino.VACIO) borrarDocumento(contexto, destino)
            else if (!destinoAbierto) borrarSiEstaVacio(contexto, destino)
            throw e
        } finally {
            temporal?.delete()
        }
    }

    // Vale el tamaño que dé el descriptor o la ficha del documento: con que uno diga
    // que hay algo, está ocupado.
    private fun estadoDestino(contexto: Context, destino: Uri): Destino {
        val descriptor = runCatching {
            contexto.contentResolver.openFileDescriptor(destino, "r")?.use { it.statSize }
        }.getOrNull()?.takeIf { it >= 0 }
        val ficha = runCatching {
            contexto.contentResolver.query(destino, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
            }
        }.getOrNull()?.takeIf { it >= 0 }
        val tamanos = listOfNotNull(descriptor, ficha)
        return when {
            tamanos.isEmpty() -> if (seLeeAlgo(contexto, destino)) Destino.OCUPADO else Destino.NO_SE_SABE
            tamanos.any { it > 0 } -> Destino.OCUPADO
            else -> Destino.VACIO
        }
    }

    private fun seLeeAlgo(contexto: Context, destino: Uri): Boolean = runCatching {
        contexto.contentResolver.openInputStream(destino)?.use { it.read() >= 0 } == true
    }.getOrDefault(false)

    // Que los bytes lleguen al almacenamiento antes de dar la copia por hecha. Una
    // tubería (algunas nubes) no se puede sincronizar: se queda como está.
    private fun aDisco(salida: OutputStream) {
        salida.flush()
        if (salida is FileOutputStream) runCatching { salida.fd.sync() }
            .onFailure { Log.w(TAG, "Sin sincronizar a disco: ${it.javaClass.simpleName}") }
    }

    private fun borrarDocumento(contexto: Context, destino: Uri) {
        runCatching {
            if (DocumentsContract.isDocumentUri(contexto, destino)) {
                DocumentsContract.deleteDocument(contexto.contentResolver, destino)
            }
        }
    }

    // El selector crea el archivo antes de que la app escriba: si era nuevo y no se
    // llegó a abrir, no se deja un backup vacío. Uno con contenido no se toca nunca.
    private fun borrarSiEstaVacio(contexto: Context, destino: Uri) {
        runCatching {
            val vacio = contexto.contentResolver.openFileDescriptor(destino, "r")?.use { it.statSize == 0L } == true
            if (vacio && DocumentsContract.isDocumentUri(contexto, destino)) {
                DocumentsContract.deleteDocument(contexto.contentResolver, destino)
            }
        }
    }

    private fun huella(entrada: InputStream): String {
        val resumen = MessageDigest.getInstance("SHA-256")
        val bloque = ByteArray(64 * 1024)
        while (true) {
            val n = entrada.read(bloque)
            if (n < 0) break
            resumen.update(bloque, 0, n)
        }
        return resumen.digest().joinToString("") { "%02x".format(it) }
    }
}
