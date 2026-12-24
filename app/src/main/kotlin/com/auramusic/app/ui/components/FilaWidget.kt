package com.auramusic.app.ui.components

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.auramusic.app.R
import com.auramusic.app.ui.screens.SettingsClickItem
import com.auramusic.app.widget.WidgetControles

/** Ajustes ▸ Apariencia: pide al launcher que ponga el widget en la pantalla de inicio. */
@Composable
fun FilaWidget() {
    val ctx = LocalContext.current
    val aMano = stringResource(R.string.widget_a_mano)
    SettingsClickItem(
        title = stringResource(R.string.widget_anadir),
        subtitle = stringResource(R.string.widget_anadir_desc),
        icon = Icons.Default.Widgets,
        onClick = {
            val manager = AppWidgetManager.getInstance(ctx)
            val pedido = manager.isRequestPinAppWidgetSupported &&
                manager.requestPinAppWidget(ComponentName(ctx, WidgetControles::class.java), null, null)
            if (!pedido) Toast.makeText(ctx, aMano, Toast.LENGTH_LONG).show()
        }
    )
}
