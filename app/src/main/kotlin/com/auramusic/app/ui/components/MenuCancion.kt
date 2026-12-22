package com.auramusic.app.ui.components

import android.widget.Toast
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.auramusic.app.R
import com.auramusic.app.data.db.SongEntity
import com.auramusic.app.domain.model.OrigenCancion
import com.auramusic.app.ui.navigation.Screen
import com.auramusic.app.ui.screens.AddToPlaylistDialog
import com.auramusic.app.ui.screens.DownloadStatus
import com.auramusic.app.ui.screens.DownloadViewModel
import com.auramusic.app.ui.screens.PlayerViewModel
import com.auramusic.app.ui.screens.PlaylistViewModel
import com.auramusic.app.ui.screens.extractMainArtist
import com.auramusic.app.ui.screens.toSearchItem

/**
 * ⋮ de una canción (como en YT Music): reproducir a continuación, añadir a la cola,
 * descargar o quitar la descarga, añadir a una playlist e ir al artista.
 * [alQuitarDePlaylist] solo lo pasa la pantalla de una playlist propia.
 */
@Composable
fun MenuCancion(
    cancion: SongEntity, playerViewModel: PlayerViewModel, navController: NavController,
    alQuitarDePlaylist: (() -> Unit)? = null
) {
    var abierto by remember { mutableStateOf(false) }
    var elegirPlaylist by remember { mutableStateOf(false) }
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val avisar = { texto: String -> Toast.makeText(contexto, texto, Toast.LENGTH_SHORT).show() }

    Box {
        IconButton(onClick = { abierto = true }) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.player_mas_opciones))
        }
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
            DropdownMenuItem(text = { Text(stringResource(R.string.menu_reproducir_despues)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null) },
                onClick = {
                    abierto = false
                    playerViewModel.reproducirDespues(cancion)
                    avisar(recursos.getString(R.string.menu_sonara_despues))
                })
            DropdownMenuItem(text = { Text(stringResource(R.string.menu_anadir_cola)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                onClick = {
                    abierto = false
                    playerViewModel.anadirACola(cancion)
                    avisar(recursos.getString(R.string.menu_anadida_cola))
                })
            SeparadorMenu()
            // Descargar como en el reproductor: las del teléfono no se descargan.
            val downloadVm: DownloadViewModel = hiltViewModel()
            // "Descargada" = en este perfil (null mientras carga). Si el archivo es
            // de otro, aquí se ofrece Descargar y no vuelve a bajar nada.
            val descargadas by downloadVm.downloadedSongs.collectAsStateWithLifecycle(null)
            val descargas by downloadVm.downloads.collectAsStateWithLifecycle()
            val descargada = descargadas?.any { it.id == cancion.id } ?: cancion.isDownloaded
            val prog = descargas[cancion.id]
            val descargando = prog?.status == DownloadStatus.DOWNLOADING || prog?.status == DownloadStatus.PENDING
            val delTelefono = cancion.origen == OrigenCancion.LOCAL.name && !cancion.isDownloaded && !descargada
            val fallos by downloadVm.fallos.collectAsStateWithLifecycle()
            // Con el archivo ya en el teléfono (de otro perfil) no hay nada que reintentar.
            val fallo = fallos[cancion.id]?.takeIf { !descargando && !descargada && !cancion.isDownloaded }
            if (!delTelefono) DropdownMenuItem(
                text = {
                    if (fallo != null) TextoReintentarDescarga(fallo)
                    else Text(when {
                        descargando -> stringResource(R.string.desc_descargando, prog?.progress ?: 0)
                        descargada  -> stringResource(R.string.desc_eliminar)
                        else        -> stringResource(R.string.accion_descargar)
                    })
                },
                leadingIcon = {
                    if (fallo != null) IconoReintentarDescarga()
                    else Icon(when {
                        descargando -> Icons.Default.Downloading
                        descargada  -> Icons.Default.DeleteOutline
                        else        -> Icons.Default.Download
                    }, null)
                },
                modifier = if (fallo != null) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) else Modifier,
                enabled = !descargando,
                onClick = {
                    abierto = false
                    if (descargada) downloadVm.deleteDownload(cancion.id)
                    else downloadVm.downloadSong(cancion.toSearchItem())
                })
            DropdownMenuItem(text = { Text(stringResource(R.string.menu_anadir_playlist)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                onClick = { abierto = false; elegirPlaylist = true })
            if (alQuitarDePlaylist != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_quitar_playlist), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Default.PlaylistRemove, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { abierto = false; alQuitarDePlaylist() })
            if (cancion.artist.isNotBlank()) DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_ir_artista)) },
                leadingIcon = { Icon(Icons.Default.Person, null) },
                onClick = {
                    abierto = false
                    navController.navigate(Screen.Artist.createRoute(extractMainArtist(cancion.artist),
                        cancion.artistId.ifBlank { null }))
                })
            SeparadorMenu()
            OpcionCompartir(cancion) { abierto = false }
            OpcionNoRecomendar(cancion, playerViewModel, alCerrar = { abierto = false })
        }
    }

    if (elegirPlaylist) {
        val playlistVm: PlaylistViewModel = hiltViewModel()
        val playlists = playlistVm.playlists.collectAsStateWithLifecycle().value.orEmpty()
        // Una canción que nunca sonó aún no está en la BD: se guarda antes de añadirla.
        AddToPlaylistDialog(
            playlists = playlists,
            onSelect = { id ->
                val nombre = playlists.firstOrNull { it.id == id }?.name.orEmpty()
                playerViewModel.guardarSiFalta(cancion) {
                    playlistVm.addSongToPlaylist(id, cancion.id) { anadida ->
                        avisar(recursos.getString(
                            if (anadida) R.string.playlist_anadida else R.string.playlist_ya_estaba, nombre))
                    }
                }
                elegirPlaylist = false
            },
            onCrear = { nombre ->
                playerViewModel.guardarSiFalta(cancion) { playlistVm.crearYAgregar(nombre, cancion.id) }
                avisar(recursos.getString(R.string.playlist_anadida, nombre))
                elegirPlaylist = false
            },
            onDismiss = { elegirPlaylist = false }
        )
    }
}

/**
 * ⋮ "No recomendar" / "Volver a recomendar" (también en el menú del reproductor):
 * la canción deja de salir en sugerencias, radio y mixes del perfil activo. Me
 * gusta, playlists y descargas no se tocan.
 */
@Composable
fun OpcionNoRecomendar(cancion: SongEntity, playerViewModel: PlayerViewModel, alCerrar: () -> Unit) {
    val contexto = LocalContext.current
    val recursos = LocalResources.current
    val claves by playerViewModel.clavesNoRecomendadas.collectAsStateWithLifecycle()
    val marcada = cancion.id in claves
    DropdownMenuItem(
        text = { Text(stringResource(if (marcada) R.string.menu_volver_recomendar else R.string.menu_no_recomendar)) },
        leadingIcon = { Icon(if (marcada) Icons.AutoMirrored.Filled.Undo else Icons.Default.Block, null) },
        onClick = {
            alCerrar()
            playerViewModel.alternarNoRecomendar(cancion) { quedo ->
                Toast.makeText(contexto, recursos.getString(
                    if (quedo) R.string.no_recomendar_hecho else R.string.no_recomendar_deshecho), Toast.LENGTH_SHORT).show()
            }
        }
    )
}
