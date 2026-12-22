package com.auramusic.app.ui.components

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.auramusic.app.R
import com.auramusic.app.data.db.PlaylistEntity
import com.auramusic.app.data.db.SongEntity
import com.auramusic.app.ui.screens.PlayerViewModel
import com.auramusic.app.ui.screens.PlaylistViewModel
import com.auramusic.app.ui.screens.compartirPlaylist

/** ⋮ de una playlist en Biblioteca: las acciones de la playlist sin tener que abrirla. */
@Composable
fun MenuPlaylist(
    playlist: PlaylistEntity,
    otras: List<PlaylistEntity>,
    playlistVm: PlaylistViewModel,
    playerViewModel: PlayerViewModel,
    alBorrar: () -> Unit
) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var porCopiar by remember { mutableStateOf<List<SongEntity>?>(null) }
    val vacia = stringResource(R.string.playlist_vacia)
    val enCola = stringResource(R.string.menu_anadida_cola)
    val anadida = stringResource(R.string.playlist_anadida)
    val yaEstaba = stringResource(R.string.playlist_ya_estaba)
    fun avisar(texto: String) = Toast.makeText(ctx, texto, Toast.LENGTH_SHORT).show()
    // Las canciones se leen al elegir la opción; sin canciones no hay nada que hacer.
    fun conCanciones(accion: (List<SongEntity>) -> Unit) {
        menu = false
        playlistVm.cargarCanciones(playlist.id) { if (it.isEmpty()) avisar(vacia) else accion(it) }
    }

    @Composable
    fun Opcion(texto: Int, icono: ImageVector, alElegir: () -> Unit) = DropdownMenuItem(
        text = { Text(stringResource(texto)) },
        leadingIcon = { Icon(icono, null) },
        onClick = alElegir
    )

    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.playlist_opciones, playlist.name))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(min = 240.dp)) {
            Opcion(R.string.playlist_reproducir_orden, Icons.Default.PlayArrow) {
                conCanciones { playerViewModel.reproducirCola(it, 0, playlist.name); playerViewModel.abrirReproductor() }
            }
            Opcion(R.string.playlist_reproducir_aleatorio, Icons.Default.Shuffle) {
                conCanciones { playerViewModel.reproducirCola(it.shuffled(), 0, playlist.name); playerViewModel.abrirReproductor() }
            }
            SeparadorMenu()
            Opcion(R.string.menu_anadir_cola, Icons.AutoMirrored.Filled.QueueMusic) {
                conCanciones { playerViewModel.anadirVariasACola(it); avisar(enCola) }
            }
            if (otras.isNotEmpty()) Opcion(R.string.menu_anadir_playlist, Icons.AutoMirrored.Filled.PlaylistAdd) {
                conCanciones { porCopiar = it }
            }
            Opcion(R.string.accion_compartir, Icons.Default.Share) {
                conCanciones { compartirPlaylist(ctx, playlist.name, it) }
            }
            SeparadorMenu()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.playlist_borrar), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; alBorrar() }
            )
        }
    }

    porCopiar?.let { canciones ->
        AlertDialog(
            onDismissRequest = { porCopiar = null },
            title = { Text(stringResource(R.string.menu_anadir_playlist)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    otras.forEach { destino ->
                        ListItem(
                            headlineContent = { Text(destino.name) },
                            colors = ListItemDefaults.colors(containerColor = AlertDialogDefaults.containerColor),
                            modifier = Modifier.clickable {
                                porCopiar = null
                                playlistVm.anadirVarias(destino.id, canciones.map { it.id }) { nuevas ->
                                    avisar((if (nuevas > 0) anadida else yaEstaba).format(destino.name))
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { porCopiar = null }) { Text(stringResource(R.string.accion_cancelar)) }
            }
        )
    }
}
