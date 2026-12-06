package com.auramusic.app.work

import android.content.Context
import androidx.work.WorkManager
import com.auramusic.app.data.db.DescargaPerfilDao
import com.auramusic.app.data.db.SongDao
import com.auramusic.app.domain.model.OrigenCancion

/**
 * Pedir una descarga desde el perfil activo: queda anotada como suya. Devuelve
 * false si el archivo ya está en el teléfono (lo bajó otro perfil): no hace falta
 * bajar nada, aparece al momento.
 */
suspend fun anotarDescarga(
    ctx: Context, songDao: SongDao, descargas: DescargaPerfilDao, videoId: String
): Boolean {
    descargas.anotarEnActivo(videoId)
    val cancion = songDao.getById(videoId)
    return !(cancion?.isDownloaded == true &&
        DescargaWorker.archivoDescargado(ctx, cancion.localPath)?.exists() == true)
}

/** Quita la canción de las descargas del perfil activo; el archivo solo si nadie más la tiene. */
suspend fun quitarDescarga(ctx: Context, songDao: SongDao, descargas: DescargaPerfilDao, songId: String) {
    if (descargas.soltarDelActivo(songId)) borrarArchivoDescargado(ctx, songDao, songId)
}

/**
 * Borra el audio y la letra, y deja la canción como de YouTube. La ruta se lee de
 * la base (la que tiene una pantalla puede ser de antes de descargarla) y solo se
 * borra si está en la carpeta de descargas: una ruta de un backup nunca decide qué
 * archivo se borra.
 */
suspend fun borrarArchivoDescargado(ctx: Context, songDao: SongDao, songId: String) {
    val cancion = songDao.getById(songId)
    runCatching { DescargaWorker.archivoDescargado(ctx, cancion?.localPath)?.delete() }
    runCatching { DescargaWorker.archivoLetra(ctx, songId).delete() }
    // Una canción del teléfono no es una descarga: no se toca.
    if (cancion != null && cancion.isDownloaded) songDao.upsert(
        cancion.copy(
            isDownloaded = false, localPath = null, downloadQuality = 0,
            origen = OrigenCancion.YOUTUBE.name, fuente = songId
        )
    )
}

/**
 * Al borrar un perfil: sus descargas exclusivas ([ids], leídas antes de borrarlo)
 * se cancelan si estaban en curso y se borran si nadie más las pidió entretanto.
 */
suspend fun borrarDescargasDePerfil(
    ctx: Context, songDao: SongDao, descargas: DescargaPerfilDao, ids: List<String>
) {
    val trabajos = WorkManager.getInstance(ctx)
    for (id in ids) {
        if (descargas.duenos(id) > 0) continue
        trabajos.cancelUniqueWork(DescargaWorker.nombreUnico(id))
        if (songDao.getById(id)?.isDownloaded == true) borrarArchivoDescargado(ctx, songDao, id)
    }
}
