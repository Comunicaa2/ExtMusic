package com.auramusic.app.ui.components

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.auramusic.app.R
import com.auramusic.app.data.db.SongEntity
import com.auramusic.app.domain.model.OrigenCancion

/*
 * Compartir una canción con su enlace de YouTube Music (1.4.4). Las canciones del
 * teléfono no tienen enlace: para ellas la opción no aparece.
 */

private val ID_DE_VIDEO = Regex("[A-Za-z0-9_-]{11}")

/** https://music.youtube.com/watch?v=ID, o null si la canción no es de YouTube o no tiene un id válido. */
fun enlaceYouTubeMusic(cancion: SongEntity): String? {
    if (cancion.origen != OrigenCancion.YOUTUBE.name) return null
    val id = cancion.fuente.ifBlank { cancion.id }
    return if (ID_DE_VIDEO.matches(id)) "https://music.youtube.com/watch?v=$id" else null
}

/** «Título — Artista» y el enlace, en dos líneas, para cualquier app de mensajes. */
fun textoParaCompartir(cancion: SongEntity, enlace: String): String =
    listOf(cancion.title, cancion.artist).filter { it.isNotBlank() }.joinToString(" — ") + "\n" + enlace

/** ⋮ «Compartir» (también en el menú del reproductor). No se dibuja si la canción no tiene enlace. */
@Composable
fun OpcionCompartir(cancion: SongEntity, alCerrar: () -> Unit) {
    val enlace = enlaceYouTubeMusic(cancion) ?: return
    val contexto = LocalContext.current
    DropdownMenuItem(
        text = { Text(stringResource(R.string.accion_compartir)) },
        leadingIcon = { Icon(Icons.Default.Share, null) },
        onClick = {
            alCerrar()
            val envio = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, cancion.title)
                putExtra(Intent.EXTRA_TEXT, textoParaCompartir(cancion, enlace))
            }
            runCatching {
                contexto.startActivity(Intent.createChooser(envio, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    )
}
