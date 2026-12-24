package com.auramusic.app.ui.screens

import com.auramusic.app.ui.components.conReintento
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.auramusic.app.R
import com.auramusic.app.ui.components.MenuCancion
import com.auramusic.app.data.db.SongEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import com.auramusic.app.ui.navigation.Screen

/**
 * Vista interna de una playlist (Mejora 9): lista de canciones (carátula/título/
 * artista), botones de reproducir en orden y aleatorio, compartir (texto) y
 * reordenar por drag & drop (long-press en el asa y arrastrar).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(playlistId: String, navController: NavController, playerViewModel: PlayerViewModel) {
    val vm: PlaylistViewModel = hiltViewModel()
    val ctx = LocalContext.current
    // Me gusta / Descargas son playlists automáticas: sus canciones salen de la
    // BD al momento, van por título y no se reordenan.
    val automatica = playlistId == Screen.PlaylistDetail.ME_GUSTA || playlistId == Screen.PlaylistDetail.DESCARGAS
    // null = aún cargando: no se muestra "Esta playlist está vacía" mientras tanto
    // (salía un instante al entrar en cualquier playlist con canciones).
    val origen: Flow<List<SongEntity>?> = remember(playlistId) {
        when (playlistId) {
            Screen.PlaylistDetail.ME_GUSTA  -> playerViewModel.likedSongs
            Screen.PlaylistDetail.DESCARGAS -> playerViewModel.downloadedSongs
            else -> vm.getPlaylistSongs(playlistId)
        }
    }
    val cancionesCargadas by origen.collectAsStateWithLifecycle(
        when (playlistId) {   // las automáticas ya suelen estar cargadas
            Screen.PlaylistDetail.ME_GUSTA  -> playerViewModel.likedSongs.value
            Screen.PlaylistDetail.DESCARGAS -> playerViewModel.downloadedSongs.value
            else -> null
        })
    val cargada = cancionesCargadas != null
    val cancionesBd = cancionesCargadas.orEmpty()
    var nombreBd by remember { mutableStateOf("") }
    LaunchedEffect(playlistId) { if (!automatica) vm.nombrePlaylist(playlistId) { nombreBd = it } }
    // Al cambiar de perfil, la playlist del anterior no se queda a la vista.
    if (!automatica) LaunchedEffect(playlistId) {
        vm.esDelPerfilActivo(playlistId).first { !it }
        navController.popBackStack()
    }
    val nombre = when (playlistId) {
        Screen.PlaylistDetail.ME_GUSTA  -> stringResource(R.string.biblioteca_me_gusta)
        Screen.PlaylistDetail.DESCARGAS -> stringResource(R.string.biblioteca_descargas)
        else -> nombreBd
    }

    // Lista local editable para reordenar; el orden se resincroniza con la BD solo
    // cuando cambia el conjunto de canciones (no durante un arrastre). Los datos de
    // cada una sí se refrescan: tras "Eliminar descarga" la fila quedaba vieja.
    val canciones = remember { mutableStateListOf<SongEntity>() }
    LaunchedEffect(cancionesBd) {
        if (automatica || canciones.map { it.id }.toSet() != cancionesBd.map { it.id }.toSet()) {
            canciones.clear(); canciones.addAll(cancionesBd)
        } else {
            val porId = cancionesBd.associateBy { it.id }
            canciones.indices.forEach { i ->
                porId[canciones[i].id]?.let { if (it != canciones[i]) canciones[i] = it }
            }
        }
    }
    // La confirmación vive aquí: la fila desaparece al quitar la canción.
    var porQuitar by remember { mutableStateOf<SongEntity?>(null) }
    val errorQuitar = stringResource(R.string.playlist_error_quitar)

    val density = LocalDensity.current
    val alturaFilaPx = with(density) { 64.dp.toPx() }
    var arrastrando by remember { mutableIntStateOf(-1) }
    var desplazamiento by remember { mutableFloatStateOf(0f) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(nombre, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.accion_atras))
                    }
                },
                actions = {
                    IconButton(onClick = { compartirPlaylist(ctx, nombre, canciones) }) {
                        Icon(Icons.Default.Share, stringResource(R.string.accion_compartir))
                    }
                }
            )
        }
    ) { padding ->
        // El margen de arriba va fuera de la lista: con fondo de foto la barra es transparente
        // y, al desplazar, las filas se encimaban con el título.
        LazyColumn(
            modifier = Modifier.padding(top = padding.calculateTopPadding()),
            contentPadding = PaddingValues(bottom = 160.dp)
        ) {
            // Botones: reproducir en orden / aleatoriamente.
            item {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            if (canciones.isNotEmpty()) {
                                playerViewModel.reproducirCola(canciones.toList(), 0, nombre)
                                playerViewModel.abrirReproductor()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.playlist_reproducir_orden), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            if (canciones.isNotEmpty()) {
                                playerViewModel.reproducirCola(canciones.shuffled(), 0, nombre)
                                playerViewModel.abrirReproductor()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.playlist_reproducir_aleatorio), maxLines = 1)
                    }
                }
            }
            if (cargada && canciones.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                        Text(stringResource(R.string.playlist_vacia),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            itemsIndexed(canciones, key = { _, s -> s.id }) { index, song ->
                Row(
                    Modifier
                        .animateItem(placementSpec = null)
                        .fillMaxWidth()
                        .height(64.dp)
                        .zIndex(if (index == arrastrando) 1f else 0f)
                        .graphicsLayer { translationY = if (index == arrastrando) desplazamiento else 0f }
                        .background(
                            if (index == arrastrando) MaterialTheme.colorScheme.surfaceVariant
                            else MaterialTheme.colorScheme.surface
                        )
                        .clickable {
                            playerViewModel.reproducirCola(canciones.toList(), index, nombre)
                            playerViewModel.abrirReproductor()
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.size(44.dp)) {
                        AsyncImage(
                            conReintento(mejorarCaratula(song.thumbnailUrl)), null,
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text(
                            song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!automatica) MenuCancion(
                        song, playerViewModel, navController,
                        alQuitarDePlaylist = { porQuitar = song }
                    )
                    // Asa de arrastre: mantener pulsado y arrastrar para reordenar.
                    if (!automatica) Icon(
                        Icons.Default.DragHandle, stringResource(R.string.reordenar),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.pointerInput(song.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { arrastrando = canciones.indexOfFirst { it.id == song.id }; desplazamiento = 0f },
                                onDragEnd = {
                                    vm.reordenar(playlistId, canciones.toList())
                                    arrastrando = -1; desplazamiento = 0f
                                },
                                onDragCancel = { arrastrando = -1; desplazamiento = 0f },
                                onDrag = { change, amount ->
                                    change.consume()
                                    desplazamiento += amount.y
                                    val actual = arrastrando
                                    if (actual >= 0) {
                                        if (desplazamiento > alturaFilaPx && actual < canciones.lastIndex) {
                                            canciones.add(actual + 1, canciones.removeAt(actual))
                                            arrastrando = actual + 1; desplazamiento -= alturaFilaPx
                                        } else if (desplazamiento < -alturaFilaPx && actual > 0) {
                                            canciones.add(actual - 1, canciones.removeAt(actual))
                                            arrastrando = actual - 1; desplazamiento += alturaFilaPx
                                        }
                                    }
                                }
                            )
                        }
                    )
                }
            }
        }
    }

    porQuitar?.let { song ->
        AlertDialog(
            onDismissRequest = { porQuitar = null },
            title = { Text(stringResource(R.string.playlist_quitar_titulo)) },
            text = { Text(stringResource(R.string.playlist_quitar_texto, song.title, nombre)) },
            confirmButton = {
                TextButton(onClick = {
                    porQuitar = null
                    vm.quitarDePlaylist(playlistId, song.id) {
                        Toast.makeText(ctx, errorQuitar, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.playlist_quitar), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { porQuitar = null }) { Text(stringResource(R.string.accion_cancelar)) }
            }
        )
    }
}

/**
 * Comparte la playlist como texto por cualquier app: el nombre, los enlaces de las
 * canciones de YouTube y, aparte, las del teléfono con su nombre (no tienen enlace).
 */
internal fun compartirPlaylist(ctx: Context, nombre: String, canciones: List<SongEntity>) {
    // Un enlace por cada 50 canciones (el tope de YouTube): abre una lista temporal sin
    // iniciar sesión. La lista sale sin título, por eso el nombre va escrito encima.
    val ids = canciones.mapNotNull { com.auramusic.app.ui.components.enlaceYouTubeMusic(it)?.substringAfter("?v=") }
    val texto = buildString {
        appendLine(nombre)
        ids.chunked(MAXIMO_POR_ENLACE).forEach {
            appendLine("https://www.youtube.com/watch_videos?video_ids=" + it.joinToString(","))
        }
        // Las del teléfono no tienen enlace: van con su nombre para que no se pierdan.
        val delTelefono = canciones.filter { com.auramusic.app.ui.components.enlaceYouTubeMusic(it) == null }
        if (ids.isNotEmpty() && delTelefono.isNotEmpty()) {
            appendLine()
            appendLine(ctx.getString(R.string.compartir_del_telefono))
        }
        delTelefono.forEachIndexed { i, s -> appendLine("${i + 1}. ${s.title} — ${s.artist}") }
    }.trimEnd()
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, nombre)
        putExtra(Intent.EXTRA_TEXT, texto)
    }
    ctx.startActivity(Intent.createChooser(intent, null))
}

private const val MAXIMO_POR_ENLACE = 50
