package com.auramusic.app.service

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.auramusic.app.data.db.PERFIL_PRINCIPAL
import com.auramusic.app.data.db.PerfilDao
import com.auramusic.app.data.db.SongDao
import com.auramusic.app.data.db.SongEntity
import com.auramusic.app.data.resumen.ResumenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Cuenta cada reproducción desde el servicio, así también cuenta con la app cerrada
 * (widget, notificación, Bluetooth). Una canción cuenta cuando empieza a sonar.
 */
class ContadorEscuchas(
    private val ctx: Context,
    private val player: Player,
    private val songDao: SongDao,
    private val perfilDao: PerfilDao,
    private val scope: CoroutineScope
) : Player.Listener {
    // La que se ha puesto y aún no ha sonado (p. ej. la cola restaurada en pausa).
    private var pendiente: String? = null
    private var contada: String? = null

    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
        val id = item?.mediaId
        // Cambiar la cola sin cambiar de canción no es otra reproducción.
        if (id == contada && reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
        pendiente = id
        contarSiSuena()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) = contarSiSuena()

    private fun contarSiSuena() {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        if (!player.isPlaying || pendiente != id) return
        pendiente = null
        contada = id
        val datos = item.mediaMetadata
        val duracion = player.duration.coerceAtLeast(0L)
        scope.launch {
            runCatching {
                // La interfaz registra a la vez las canciones nuevas: que acabe antes.
                delay(1_000)
                val titulo = datos.title?.toString().orEmpty()
                val cancion = songDao.getById(id) ?: SongEntity(
                    id = id, title = titulo, artist = datos.artist?.toString().orEmpty(),
                    artistId = "", album = "", thumbnailUrl = datos.artworkUri?.toString().orEmpty(),
                    durationMs = duracion
                ).also { if (titulo.isNotBlank()) songDao.upsert(it) }
                songDao.incrementPlayCount(id)
                val perfil = perfilDao.activoId() ?: PERFIL_PRINCIPAL
                withContext(Dispatchers.IO) {
                    ResumenStore.de(ctx).sumar(
                        perfil, id, cancion.title, cancion.artist, cancion.thumbnailUrl,
                        cancion.durationMs.takeIf { it > 0 } ?: duracion
                    )
                }
            }.onFailure { Log.w("ContadorEscuchas", "No se pudo contar", it) }
        }
    }
}
