package com.auramusic.app.ui.screens

import android.content.SharedPreferences
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.auramusic.app.R
import com.auramusic.app.service.Ecualizador
import com.auramusic.app.service.PerfilesAudio
import kotlin.math.abs
import kotlin.math.roundToInt

/** La fila de Ajustes ▸ Sonido que abre el ecualizador. */
@Composable
fun FilaEcualizador(alAbrir: () -> Unit) {
    val ctx = LocalContext.current
    // Se lee al volver a componer Ajustes (al regresar de la pantalla).
    val activo = Ecualizador.activo(Ecualizador.preferencias(ctx))
    SettingsClickItem(
        title = stringResource(R.string.eq_titulo),
        subtitle = stringResource(if (activo) R.string.eq_activado else R.string.eq_desactivado),
        icon = Icons.Default.Equalizer, onClick = alAbrir
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EcualizadorScreen(navController: NavController) {
    val ctx = LocalContext.current
    val ajustes by hiltViewModel<SettingsViewModel>().settings.collectAsStateWithLifecycle()
    val prefs = remember { Ecualizador.preferencias(ctx) }
    val bandas = remember { Ecualizador.bandas(ctx) }
    // Cambia con cada escritura (de aquí o por conectar unos auriculares).
    var cambios by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val aviso = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> cambios++ }
        prefs.registerOnSharedPreferenceChangeListener(aviso)
        val dejarDeSeguir = PerfilesAudio.seguir(ctx)
        cambios++
        onDispose {
            dejarDeSeguir()
            prefs.unregisterOnSharedPreferenceChangeListener(aviso)
        }
    }
    val dispositivo = remember(cambios) { PerfilesAudio.actual(prefs) }
    val activo = remember(cambios) { Ecualizador.activo(prefs) }
    val preset = remember(cambios) { Ecualizador.preset(prefs) }
    val niveles = remember(cambios) { Ecualizador.niveles(prefs, bandas?.hz?.size ?: 0) }
    val otros = remember(cambios) { PerfilesAudio.otros(prefs) }

    fun poner(nuevos: List<Int>, nombre: String) = Ecualizador.guardarNiveles(prefs, nuevos, nombre)

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.eq_titulo)) },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.eq_volver))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 160.dp)) {
            if (bandas == null) {
                Text(stringResource(R.string.eq_no_disponible), Modifier.padding(24.dp))
                return@Column
            }
            TarjetaSalida(dispositivo, PerfilesAudio.nombre(prefs, dispositivo))
            ListItem(
                headlineContent = { Text(stringResource(R.string.eq_usar)) },
                supportingContent = if (ajustes.ahorroAudio) {
                    { Text(stringResource(R.string.eq_con_ahorro)) }
                } else null,
                trailingContent = { Switch(checked = activo, onCheckedChange = { Ecualizador.ponerActivo(prefs, it) }) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
            FlowRow(
                Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Ecualizador.PRESETS.forEach { (nombre, valores) ->
                    FilterChip(
                        selected = preset == nombre, enabled = activo,
                        onClick = { poner(Ecualizador.paraBandas(valores, bandas.hz), nombre) },
                        label = { Text(stringResource(etiqueta(nombre))) }
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp)) {
                bandas.hz.forEachIndexed { i, hz ->
                    val db = niveles.getOrElse(i) { 0 }
                    val nombre = if (hz >= 1000) "${"%.1f".format(hz / 1000f).removeSuffix(",0").removeSuffix(".0")}k" else "$hz"
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (db > 0) "+$db dB" else "$db dB", style = MaterialTheme.typography.labelMedium)
                        val rango = bandas.minimoDb.toFloat()..bandas.maximoDb.toFloat()
                        val cambiar = { v: Float ->
                            poner(niveles.toMutableList().also { it[i] = v.roundToInt() }, "")
                        }
                        Box {
                            Slider(
                                value = db.toFloat(), enabled = activo, onValueChange = cambiar, valueRange = rango,
                                modifier = Modifier.vertical(180).semantics { contentDescription = "$nombre Hz" }
                            )
                            if (activo) Box(Modifier.matchParentSize().soloDesdeElBoton(db.toFloat(), rango, cambiar))
                        }
                        Text(nombre, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                    }
                }
            }
            // Sin nada más que el altavoz no hay lista que enseñar.
            if (otros.any { it.id != PerfilesAudio.ALTAVOZ } || dispositivo != PerfilesAudio.ALTAVOZ) {
                Text(
                    stringResource(R.string.eq_otros), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
                )
                otros.forEach { perfil ->
                    FilaPerfil(
                        perfil,
                        if (!Ecualizador.activo(prefs, perfil.id)) R.string.eq_desactivado
                        else Ecualizador.preset(prefs, perfil.id).let { if (it.isEmpty()) R.string.eq_a_medida else etiqueta(it) },
                        alOlvidar = { PerfilesAudio.olvidar(prefs, perfil.id) }
                    )
                }
            }
        }
    }
}

private fun icono(id: String) = when {
    id == PerfilesAudio.ALTAVOZ -> Icons.AutoMirrored.Filled.VolumeUp
    id == PerfilesAudio.CABLE || id.startsWith("usb:") -> Icons.Default.Cable
    else -> Icons.Default.Headphones
}

@Composable
private fun nombreSalida(id: String, nombre: String) = when (id) {
    PerfilesAudio.ALTAVOZ -> stringResource(R.string.eq_altavoz)
    PerfilesAudio.CABLE -> stringResource(R.string.eq_cable)
    else -> nombre
}

/** Arriba: para qué salida valen los ajustes que se ven. */
@Composable
private fun TarjetaSalida(id: String, nombre: String) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        ListItem(
            headlineContent = { Text(nombreSalida(id, nombre)) },
            supportingContent = { Text(stringResource(R.string.eq_para_el)) },
            leadingContent = { Icon(icono(id), null, tint = MaterialTheme.colorScheme.primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )
    }
}

@Composable
private fun FilaPerfil(perfil: PerfilesAudio.Perfil, resumen: Int, alOlvidar: () -> Unit) {
    val nombre = nombreSalida(perfil.id, perfil.nombre)
    ListItem(
        headlineContent = { Text(nombre) },
        supportingContent = { Text(stringResource(resumen)) },
        leadingContent = { Icon(icono(perfil.id), null) },
        trailingContent = if (perfil.id == PerfilesAudio.ALTAVOZ) null else {
            {
                IconButton(onClick = alOlvidar) {
                    Icon(Icons.Default.Delete, stringResource(R.string.eq_olvidar, nombre))
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

private fun etiqueta(preset: String) = when (preset) {
    "bajos" -> R.string.eq_bajos
    "voz" -> R.string.eq_voz
    "agudos" -> R.string.eq_agudos
    "rock" -> R.string.eq_rock
    else -> R.string.eq_plano
}

/**
 * Va encima de una barra de pie y se queda con sus toques: solo arrastra quien empieza
 * sobre el botón; deslizando en el resto se desplaza la pantalla. Un toque sin deslizar
 * sigue poniendo ese valor.
 */
@Composable
private fun Modifier.soloDesdeElBoton(
    valor: Float, rango: ClosedFloatingPointRange<Float>, alCambiar: (Float) -> Unit
): Modifier {
    val actual by rememberUpdatedState(valor)
    val cambiar by rememberUpdatedState(alCambiar)
    return pointerInput(rango) {
        val margen = 2.dp.toPx()   // medio ancho del botón: su centro no llega al borde
        val cerca = 28.dp.toPx()
        val largo = rango.endInclusive - rango.start
        fun valorEn(y: Float) =
            rango.start + largo * (1f - ((y - margen) / (size.height - 2 * margen))).coerceIn(0f, 1f)
        awaitEachGesture {
            val toque = awaitFirstDown()
            val boton = margen + (size.height - 2 * margen) * (1f - (actual - rango.start) / largo)
            if (abs(toque.position.y - boton) <= cerca) {
                toque.consume()
                drag(toque.id) { cambiar(valorEn(it.position.y)); it.consume() }
            } else {
                // Si la pantalla se desplaza, esto llega cancelado y no se toca nada.
                waitForUpOrCancellation()?.let { cambiar(valorEn(it.position.y)) }
            }
        }
    }
}

/** Un Slider de pie: se mide tumbado con [alto] dp de largo y se gira. */
private fun Modifier.vertical(alto: Int) = this
    .graphicsLayer { rotationZ = -90f }
    .layout { medible, limites ->
        val largo = alto.dp.roundToPx()
        val p = medible.measure(Constraints(minWidth = largo, maxWidth = largo, maxHeight = limites.maxWidth))
        layout(p.height, p.width) { p.place(-(p.width - p.height) / 2, (p.width - p.height) / 2) }
    }
