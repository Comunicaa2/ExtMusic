package com.auramusic.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.auramusic.app.R

/** Una opción del diálogo: valor, título y, si hace falta, una línea que explica qué hace. */
class OpcionConDescripcion<T>(val valor: T, val titulo: String, val descripcion: String? = null)

/**
 * Selector de una opción entre varias, para ajustes que se leen con calma: botón de radio, título
 * y descripción corta; la opción elegida va resaltada con el color de la app. Sin recuadros
 * propios: el fondo es el del diálogo. Toda la fila se puede pulsar y lleva el rol de botón de
 * radio para TalkBack.
 */
@Composable
fun <T> DialogoOpciones(
    titulo: String,
    opciones: List<OpcionConDescripcion<T>>,
    actual: T,
    onElegir: (T) -> Unit,
    onCerrar: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text(titulo) },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                opciones.forEach { o ->
                    val elegida = o.valor == actual
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (elegida) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
                            )
                            .selectable(selected = elegida, role = Role.RadioButton, onClick = { onElegir(o.valor) })
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = elegida, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                o.titulo,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (elegida) FontWeight.SemiBold else FontWeight.Medium
                            )
                            o.descripcion?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text(stringResource(R.string.accion_cancelar)) } }
    )
}
