package com.auramusic.app.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.auramusic.app.R
import com.auramusic.app.data.api.InnertubeClient
import com.auramusic.app.data.api.LyricsResult
import com.auramusic.app.data.db.SongDao
import com.auramusic.app.data.db.SongEntity
import com.auramusic.app.data.repository.RepositorioPreferencias
import com.auramusic.app.domain.model.codec
import com.auramusic.app.domain.model.formatoDescarga
import com.auramusic.app.domain.model.OrigenCancion
import com.auramusic.app.service.TrozosDataSource
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Descarga real con WorkManager (Bug 4 / D1). Corre en segundo plano (sobrevive al
 * cierre de la app), obtiene la URL con el mismo motor de la Fase 3 y escribe el
 * audio en la CACHÉ INTERNA privada (filesDir/downloads), invisible en el
 * explorador de archivos. Junto al audio guarda la letra de LRCLIB en un .lrc con
 * el mismo nombre, para que las letras funcionen OFFLINE (D1/D2). Al terminar deja
 * la canción con origen = LOCAL e isDownloaded = true para tratarla como local.
 */
@HiltWorker
class DescargaWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val innertube: InnertubeClient,
    private val songDao: SongDao,
    private val repositorioPreferencias: RepositorioPreferencias,
    private val fallos: RegistroFallosDescarga,
    private val descargasPerfil: com.auramusic.app.data.db.DescargaPerfilDao
) : CoroutineWorker(appContext, params) {

    /** Anota el fallo (menú ⋮ y aviso) y termina. Sin direcciones en el registro. */
    private fun fallar(videoId: String, nombre: String, causa: Throwable?): Result {
        val motivo = if (esFaltaDeEspacio(causa)) MotivoFallo.ESPACIO else MotivoFallo.OTRO
        android.util.Log.w("DescargaWorker", "Descarga fallida: ${causa?.javaClass?.simpleName ?: "sin URL"} ($motivo)")
        fallos.marcar(videoId, nombre, motivo)
        return Result.failure()
    }

    override suspend fun doWork(): Result {
        val videoId = inputData.getString(KEY_VIDEO_ID) ?: return Result.failure()
        val title   = inputData.getString(KEY_TITLE) ?: ""
        val artist  = inputData.getString(KEY_ARTIST) ?: ""
        val thumb   = inputData.getString(KEY_THUMB) ?: ""
        val durMs   = inputData.getLong(KEY_DURATION, 0L)

        val ajustes = repositorioPreferencias.ajustes.first()
        val calidad = ajustes.downloadQuality
        val formato = calidad.formatoDescarga

        // 1) URL del stream con el motor de F3, aplicando la calidad elegida.
        // El códec y el formato salen de la calidad (AudioQuality.codec), así un
        // .m4a es AAC y un .opus es Opus.
        var audioInfo = innertube.getAudioUrl(videoId, calidad, calidad.codec)
            ?: return fallar(videoId, title.ifBlank { videoId }, null)

        // 2) Destino: caché interna privada filesDir/downloads (no visible al usuario).
        val dir = carpetaDescargas(applicationContext)
        borrarParcialesViejos(dir)
        val archivoAudio = File(dir, "$videoId.${formato.extension}")

        // Mejora Y: notificación de progreso del sistema.
        val nm = NotificationManagerCompat.from(applicationContext)
        crearCanal()
        val notifId = videoId.hashCode()
        val nombre = title.ifBlank { videoId }
        val builder = NotificationCompat.Builder(applicationContext, CANAL_DESCARGAS)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(nombre)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, 0, true)
        notificar(nm, notifId, builder.build())

        // 3) Descarga en trozos de 2 MB, reportando progreso (WorkManager + notificación).
        // Una sola petición abierta va limitada por YouTube a ~la velocidad de
        // reproducción (~2 min por canción); en trozos acotados no hay límite.
        // Se escribe en un .part y solo se renombra al final, comprobado: si el
        // proceso muere a mitad no queda un archivo cortado con el nombre bueno,
        // y si falla no se pierde una descarga anterior de la misma canción.
        val archivoParcial = File(dir, "${archivoAudio.name}.part")
        try {
            val okhttp = OkHttpClient()
            val contexto = currentCoroutineContext()
            // Tamaño del archivo: el que anuncia YouTube (clen, medido igual al del
            // servidor en las tres calidades); si no viene, el del primer trozo.
            var total = audioInfo.archivo?.clen?.takeIf { it > 0 } ?: -1L
            if (total > TOPE_DESCARGA) throw RespuestaInvalida("Archivo de $total bytes, pasa del tope")
            var hechos = 0L
            var ultimoPct = -5
            var completoDeUnaVez = false   // el servidor ignoró el Range y mandó todo
            var direccionesNuevas = 0
            archivoParcial.outputStream().use { out ->
                while (total < 0 || hechos < total) {
                    contexto.ensureActive()
                    val hasta = hechos + TrozosDataSource.TAMANO_TROZO - 1
                    val pedido = Request.Builder().url(audioInfo.url)
                        .header("Range", "bytes=$hechos-$hasta").build()
                    val recibidos = okhttp.newCall(pedido).execute().use { resp ->
                        if (resp.code in CODIGOS_RECHAZO && direccionesNuevas < MAX_DIRECCIONES_NUEVAS) return@use RECHAZADA
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                        val cuerpo = resp.body ?: throw RespuestaInvalida("Respuesta sin cuerpo")
                        // Antes de escribir: el trozo tiene que ser el pedido (ver LimitesDescarga).
                        val tramo = revisarTramo(
                            resp.code, resp.header("Content-Range"), cuerpo.contentLength(),
                            hechos, hasta, total
                        )
                        total = tramo.total
                        completoDeUnaVez = tramo.completo
                        // Al saber el tamaño, antes de escribir: si no cabe, no se intenta.
                        if (hechos == 0L && total > 0 && dir.usableSpace < total + MARGEN_ESPACIO) throw SinEspacio()
                        val n = cuerpo.byteStream().use {
                            copiarConTope(it, out, tramo.maximo) { contexto.ensureActive() }
                        }
                        if (tramo.largo != null && n != tramo.largo)
                            throw IOException("Trozo cortado: $n de ${tramo.largo} bytes")
                        n
                    }
                    // YouTube entrega a veces direcciones que pasan la comprobación de 1 byte y
                    // rechazan los trozos grandes: se descarta y se pide otra, como al reproducir.
                    if (recibidos == RECHAZADA) {
                        direccionesNuevas++
                        innertube.olvidarUrl(videoId)
                        val nueva = innertube.getAudioUrl(videoId, calidad, calidad.codec, audioInfo.archivo)
                            ?: throw IOException("Sin otra dirección de audio")
                        // Con algo ya escrito solo se sigue si es el mismo archivo.
                        if (hechos > 0 && nueva.archivo != audioInfo.archivo)
                            throw IOException("La dirección nueva es de otro archivo")
                        audioInfo = nueva
                        if (hechos == 0L) total = nueva.archivo?.clen?.takeIf { it > 0 } ?: -1L
                        if (total > TOPE_DESCARGA) throw RespuestaInvalida("Archivo de $total bytes, pasa del tope")
                        continue
                    }
                    hechos += recibidos
                    if (total > 0) {
                        val pct = (hechos * 100 / total).toInt()
                        setProgress(workDataOf(KEY_PROGRESS to pct))
                        if (pct - ultimoPct >= 5) {   // throttle de la notificación
                            ultimoPct = pct
                            builder.setProgress(100, pct, false)
                            notificar(nm, notifId, builder.build())
                        }
                    }
                    // Con total conocido, un trozo vacío antes del final es una
                    // descarga cortada, no el final (AUD-001).
                    if (recibidos == 0L && total > 0 && hechos < total)
                        throw IOException("Descarga cortada en $hechos de $total bytes")
                    // Sin total conocido: un trozo incompleto (o vacío) es el final.
                    if (recibidos == 0L || (total < 0 && recibidos < TrozosDataSource.TAMANO_TROZO)) break
                    // Si el servidor ignoró el Range (200 con todo), ya está completo.
                    if (completoDeUnaVez || (total > 0 && hechos >= total)) break
                }
            }
            // Con total conocido tiene que coincidir exacto: ni menos (cortada)
            // ni más (bytes pegados de otra respuesta).
            if (total > 0 && hechos != total) throw IOException("Tamaño $hechos, se esperaba $total")
            if (hechos == 0L) throw IOException("Descarga vacía")
            if (!archivoParcial.renameTo(archivoAudio)) throw IOException("No se pudo guardar $archivoAudio")
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            // Cancelada (por el usuario o por WorkManager): no es un error ni se anota.
            archivoParcial.delete()
            nm.cancel(notifId)
            throw e
        } catch (e: Exception) {
            archivoParcial.delete()   // no dejar un archivo a medias que parezca válido
            innertube.olvidarUrl(videoId)   // que "Reintentar descarga" no repita la misma dirección
            nm.cancel(notifId)
            return fallar(videoId, nombre, e)
        }

        // Notificación final "Descarga completada".
        val fin = NotificationCompat.Builder(applicationContext, CANAL_DESCARGAS)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(applicationContext.getString(R.string.desc_notif_completada))
            .setContentText(nombre)
            .setAutoCancel(true)
            .build()
        notificar(nm, notifId, fin)

        // La duración del archivo descargado es la de verdad: la radio, la reproducción
        // automática y Me gusta suelen encolar con 0, y sin ella no se puede elegir la
        // versión de la letra (se guardaba sin sincronizar para siempre).
        val duracionReal = duracionDe(archivoAudio).takeIf { it > 0 } ?: durMs
        android.util.Log.d("DescargaWorker", "Duración de $videoId: archivo $duracionReal ms, cola $durMs ms")

        // 3.5) D1: letra de LRCLIB junto al audio (mismo nombre, .lrc) para offline.
        if (ajustes.descargarLetras) {
            runCatching {
                val seg = ((duracionReal + 500) / 1000).toInt()
                val res = innertube.getLyrics(title, artist, seg, ajustes.fuenteLetras)
                if (res != null) guardarLetra(archivoLetra(applicationContext, videoId), res, seg)
            }
        }

        // 4) Guardar como LOCAL para que se reproduzca offline y aparezca en descargas.
        // Preserva la fila existente (like, conteos, explicit…) si ya estaba en BD;
        // así descargar al dar me gusta (P) no des-marca el like.
        val rutaGuardada = "file://${archivoAudio.absolutePath}"
        val previa = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { songDao.getById(videoId) }
        val cancion = previa?.copy(
            isDownloaded = true, localPath = rutaGuardada, downloadQuality = audioInfo.bitrate,
            origen = OrigenCancion.LOCAL.name, fuente = rutaGuardada,
            durationMs = previa.durationMs.takeIf { it > 0 } ?: duracionReal
        ) ?: SongEntity(
            id = videoId, title = title, artist = artist, artistId = "", album = "",
            thumbnailUrl = thumb, durationMs = duracionReal,
            isDownloaded = true, localPath = rutaGuardada, downloadQuality = audioInfo.bitrate,
            origen = OrigenCancion.LOCAL.name, fuente = rutaGuardada
        )
        // El audio ya está entero en su sitio: se anota aunque llegue una cancelación (si no,
        // quedaba un archivo que ocupa espacio sin que la app lo diera por descargado).
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            songDao.upsert(cancion)
            // Quien la pidió ya quedó anotado; sin nadie ("Volver a descargar"), del principal.
            descargasPerfil.darAPrincipalSiNadie(videoId)
        }
        fallos.quitar(videoId)
        return Result.success()
    }

    private fun duracionDe(archivo: File): Long = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(archivo.absolutePath)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally { r.release() }
    }.getOrDefault(0L)

    private fun crearCanal() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(
                    NotificationChannel(
                        CANAL_DESCARGAS,
                        applicationContext.getString(R.string.sec_descargas),
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
        }
    }

    private fun notificar(nm: NotificationManagerCompat, id: Int, n: android.app.Notification) {
        runCatching { nm.notify(id, n) }   // no-op si falta el permiso POST_NOTIFICATIONS
    }

    companion object {
        private const val CANAL_DESCARGAS = "descargas"
        /** Holgura sobre el tamaño de la canción al comprobar el espacio. */
        private const val MARGEN_ESPACIO = 2L * 1024 * 1024
        /** Respuestas con las que YouTube rechaza una dirección de audio. */
        private val CODIGOS_RECHAZO = intArrayOf(403, 410)
        private const val MAX_DIRECCIONES_NUEVAS = 3
        /** Marca de "dirección rechazada" en lugar de bytes recibidos. */
        private const val RECHAZADA = -1L
        const val KEY_VIDEO_ID = "videoId"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST = "artist"
        const val KEY_THUMB = "thumb"
        const val KEY_DURATION = "duration"
        const val KEY_PROGRESS = "progress"
        fun nombreUnico(videoId: String) = "descarga_$videoId"

        /** Carpeta de caché interna de descargas (audio + .lrc). Privada. */
        fun carpetaDescargas(ctx: Context): File =
            File(ctx.filesDir, "downloads").also { it.mkdirs() }

        /** Ruta del .lrc local de una canción descargada (si existe). */
        fun archivoLetra(ctx: Context, videoId: String): File =
            // El id puede venir de un respaldo: sin "/" ni "..", nunca sale de la carpeta.
            File(carpetaDescargas(ctx), videoId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".lrc")

        /**
         * Guarda la letra en .lrc. La etiqueta estándar [length:] anota con qué
         * duración se eligió: un .lrc sin ella (de la 1.3.0 o antes, elegido sin mirar
         * la duración) o sin sincronizar se vuelve a buscar cuando hay red.
         */
        fun guardarLetra(archivo: File, r: LyricsResult, duracionSeg: Int) {
            val texto = buildString {
                if (duracionSeg > 0) append("[length:%02d:%02d]\n".format(duracionSeg / 60, duracionSeg % 60))
                for (l in r.lines) {
                    if (r.isSynced) {
                        val min = l.timeMs / 60000
                        val sec = (l.timeMs % 60000) / 1000
                        val cent = (l.timeMs % 1000) / 10
                        append("[%02d:%02d.%02d]".format(min, sec, cent))
                    }
                    append(l.text).append("\n")
                }
            }
            // Primero a un temporal: si se corta a mitad, el .lrc anterior sigue entero.
            val temporal = File(archivo.parentFile, archivo.name + ".tmp")
            temporal.writeText(texto)
            if (!temporal.renameTo(archivo)) { archivo.writeText(texto); temporal.delete() }
        }

        /** Si el .lrc guardado ya es definitivo: sincronizado y elegido por duración. */
        fun letraDefinitiva(contenido: String, r: LyricsResult): Boolean =
            r.isSynced && Regex("""^\[length:\s*\d""", RegexOption.MULTILINE).containsMatchIn(contenido)

        /**
         * El archivo de una ruta guardada ("file://…") solo si está dentro de la
         * carpeta de descargas; null para cualquier otra ruta (p. ej. de un
         * respaldo manipulado), que nunca se debe leer ni borrar como descarga.
         */
        fun archivoDescargado(ctx: Context, ruta: String?): File? {
            if (ruta == null || !ruta.startsWith("file://")) return null
            val archivo = runCatching { File(android.net.Uri.parse(ruta).path ?: return null).canonicalFile }
                .getOrNull() ?: return null
            val carpeta = carpetaDescargas(ctx).canonicalFile
            return archivo.takeIf { it.parentFile == carpeta }
        }
    }
}
