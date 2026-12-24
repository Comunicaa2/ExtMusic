package com.auramusic.app.data.repository

import android.content.Context
import com.auramusic.app.data.db.SongEntity
import com.auramusic.app.data.resumen.EscuchaDia
import com.auramusic.app.data.resumen.ResumenStore
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * Lo escuchado cada día dentro del backup: de ahí sale «Tu resumen». El título, el
 * artista y la portada no se repiten: se toman de la canción, que ya va en el backup.
 */
@Serializable
data class EscuchaRespaldo(val id: String, val dia: String, val veces: Long = 0, val ms: Long = 0)

object RespaldoEscuchas {
    private const val MAX_VECES = 100_000L
    private const val MAX_MS_DIA = 24L * 60 * 60 * 1000

    /** Por id de perfil. */
    fun exportar(ctx: Context): Map<String, List<EscuchaRespaldo>> =
        ResumenStore.de(ctx).todas().groupBy({ it.perfil }) { EscuchaRespaldo(it.cancion, it.dia, it.veces, it.ms) }

    /**
     * Se queda con el mayor de lo que hay y lo que llega, como el total de escuchas:
     * importar dos veces no duplica. Lo que no se pueda validar se ignora.
     */
    fun importar(ctx: Context, perfil: String, escuchas: List<EscuchaRespaldo>, canciones: Map<String, SongEntity>) {
        val filas = escuchas.mapNotNull { e ->
            val cancion = canciones[e.id] ?: return@mapNotNull null
            val dia = runCatching { LocalDate.parse(e.dia).toString() }.getOrNull() ?: return@mapNotNull null
            if (e.veces !in 1..MAX_VECES) return@mapNotNull null
            EscuchaDia(perfil, dia, e.id, e.veces, e.ms.coerceIn(0, MAX_MS_DIA)) to cancion
        }
        if (filas.isNotEmpty()) ResumenStore.de(ctx).fusionar(filas)
    }
}
