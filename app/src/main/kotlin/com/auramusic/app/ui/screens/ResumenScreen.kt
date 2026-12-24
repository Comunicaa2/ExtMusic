package com.auramusic.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.auramusic.app.R
import com.auramusic.app.data.db.PERFIL_PRINCIPAL
import com.auramusic.app.data.db.PerfilDao
import com.auramusic.app.data.db.SongDao
import com.auramusic.app.data.resumen.Escuchada
import com.auramusic.app.data.resumen.Periodo
import com.auramusic.app.data.resumen.ResumenStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class Artista(val nombre: String, val veces: Long, val portada: String)

data class Resumen(
    val reproducciones: Long, val canciones: Int, val ms: Long,
    val artistas: List<Artista>, val top: List<Escuchada>,
    // Nombre del perfil de gusto; null si solo hay uno.
    val perfil: String?
)

@HiltViewModel
class ResumenViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val songDao: SongDao,
    private val perfilDao: PerfilDao
) : ViewModel() {
    private val _resumen = MutableStateFlow<Resumen?>(null)
    val resumen = _resumen.asStateFlow()

    fun cargar(periodo: Periodo) = viewModelScope.launch {
        _resumen.value = withContext(Dispatchers.IO) {
            val escuchadas = if (periodo == Periodo.SIEMPRE) {
                // El total de la biblioteca: incluye lo de antes de que existiera el resumen.
                songDao.todas().filter { it.playCount > 0 }.map {
                    Escuchada(it.id, it.title, it.artist, it.thumbnailUrl, it.playCount, it.playCount * it.durationMs)
                }
            } else {
                ResumenStore.de(ctx).desde(perfilDao.activoId() ?: PERFIL_PRINCIPAL, periodo.desde())
            }
            val orden = escuchadas.sortedByDescending { it.veces }
            Resumen(
                reproducciones = orden.sumOf { it.veces },
                canciones = orden.size,
                ms = orden.sumOf { it.ms },
                artistas = orden.filter { it.artista.isNotBlank() }.groupBy { it.artista }
                    .map { (nombre, suyas) -> Artista(nombre, suyas.sumOf { it.veces }, suyas.first().portada) }
                    .sortedByDescending { it.veces }.take(5),
                top = orden.take(10),
                perfil = perfilDao.lista().takeIf { it.size > 1 }?.firstOrNull { it.activo }?.nombre
            )
        }
    }
}

/** La fila de Ajustes ▸ Biblioteca. */
@Composable
fun FilaResumen(alAbrir: () -> Unit) = SettingsClickItem(
    title = stringResource(R.string.resumen_titulo),
    subtitle = stringResource(R.string.resumen_desc),
    icon = Icons.Default.BarChart, onClick = alAbrir
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResumenScreen(navController: NavController) {
    val vm: ResumenViewModel = hiltViewModel()
    val resumen by vm.resumen.collectAsStateWithLifecycle()
    var periodo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Periodo.MES) }
    LaunchedEffect(periodo) { vm.cargar(periodo) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(stringResource(R.string.resumen_titulo))
                    resumen?.perfil?.let {
                        Text(stringResource(R.string.resumen_perfil, it), style = MaterialTheme.typography.labelMedium)
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.eq_volver))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 160.dp)) {
            item {
                val periodos = listOf(
                    Periodo.DIA to R.string.resumen_dia, Periodo.SEMANA to R.string.resumen_semana,
                    Periodo.MES to R.string.resumen_mes, Periodo.ANIO to R.string.resumen_anio,
                    Periodo.SIEMPRE to R.string.resumen_siempre
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    periodos.forEachIndexed { i, (p, texto) ->
                        SegmentedButton(
                            selected = periodo == p, onClick = { periodo = p }, icon = {},
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            shape = SegmentedButtonDefaults.itemShape(i, periodos.size),
                            label = { Text(stringResource(texto), maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
            val r = resumen ?: return@LazyColumn
            if (r.reproducciones == 0L) {
                item { Text(stringResource(R.string.resumen_vacio), Modifier.padding(24.dp)) }
                return@LazyColumn
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Cifra("${r.reproducciones}", pluralStringResource(R.plurals.resumen_reproducciones, r.reproducciones.toInt()))
                    Cifra("${r.canciones}", pluralStringResource(R.plurals.resumen_canciones, r.canciones.toInt()))
                    val minutos = r.ms / 60_000
                    Cifra(
                        if (minutos < 60) "$minutos min" else "${minutos / 60} h",
                        stringResource(R.string.resumen_aprox)
                    )
                }
            }
            item { Titulo(R.string.resumen_artistas) }
            itemsIndexed(r.artistas) { i, a ->
                Puesto(i + 1, a.portada, a.nombre,
                    pluralStringResource(R.plurals.resumen_veces, a.veces.toInt(), a.veces.toInt()), redonda = true)
            }
            item { Titulo(R.string.resumen_top) }
            itemsIndexed(r.top) { i, c ->
                Puesto(i + 1, c.portada, c.titulo,
                    c.artista + " · " + pluralStringResource(R.plurals.resumen_veces, c.veces.toInt(), c.veces.toInt()))
            }
        }
    }
}

@Composable
private fun RowScope.Cifra(valor: String, nombre: String) {
    Card(Modifier.weight(1f)) {
        Column(Modifier.padding(12.dp)) {
            Text(valor, style = MaterialTheme.typography.titleLarge)
            Text(nombre, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun Titulo(texto: Int) = Text(
    stringResource(texto), Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
)

@Composable
private fun Puesto(puesto: Int, portada: String, titulo: String, detalle: String, redonda: Boolean = false) {
    ListItem(
        headlineContent = { Text(titulo, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(detalle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$puesto", Modifier.width(24.dp), style = MaterialTheme.typography.labelMedium)
                AsyncImage(
                    model = portada, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(if (redonda) CircleShape else RoundedCornerShape(8.dp))
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}
