package com.auramusic.app.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.auramusic.app.R
import com.auramusic.app.domain.model.TemaApp
import com.auramusic.app.ui.screens.textoUi
import com.auramusic.app.ui.theme.archivoFondo
import com.auramusic.app.ui.theme.guardarFondo
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Selector de tema. «Personalizado» pide una foto y deja elegir cuánto difuminarla. */
@Composable
fun DialogoTema(
    actual: TemaApp, difuminado: Int,
    onElegir: (TemaApp) -> Unit, onFotoGuardada: () -> Unit, onDifuminado: (Int) -> Unit,
    onCerrar: () -> Unit
) {
    val contexto = LocalContext.current
    val alcance = rememberCoroutineScope()
    val error = stringResource(R.string.tema_foto_error)
    val selector = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) alcance.launch {
            if (guardarFondo(contexto, uri)) onFotoGuardada()
            else Toast.makeText(contexto, error, Toast.LENGTH_SHORT).show()
        }
    }
    fun elegirFoto() = selector.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text(stringResource(R.string.ajustes_tema)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                TemaApp.values().forEach { tema ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = tema == actual, role = Role.RadioButton) {
                            // Sin foto todavía, elegirlo abre el selector; el tema cambia al haber foto.
                            if (tema == TemaApp.PERSONALIZADO && !archivoFondo(contexto).exists()) elegirFoto()
                            else onElegir(tema)
                        }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = tema == actual, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(tema.textoUi(), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (actual == TemaApp.PERSONALIZADO) {
                    var valor by remember(difuminado) { mutableFloatStateOf(difuminado.toFloat()) }
                    OutlinedButton(onClick = { elegirFoto() }) { Text(stringResource(R.string.tema_cambiar_foto)) }
                    Spacer(Modifier.height(12.dp))
                    Row {
                        Text(stringResource(R.string.tema_difuminar), Modifier.weight(1f))
                        Text(stringResource(R.string.ui_cristal_porcentaje, valor.roundToInt()),
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(value = valor, onValueChange = { valor = it },
                        onValueChangeFinished = { onDifuminado(valor.roundToInt()) }, valueRange = 0f..100f)
                }
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text(stringResource(R.string.tema_listo)) } }
    )
}
