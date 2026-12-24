package com.auramusic.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.imageLoader
import coil.request.ImageRequest
import coil.transform.RoundedCornersTransformation
import com.auramusic.app.MainActivity
import com.auramusic.app.R
import com.auramusic.app.service.MusicService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray

/** Lo que muestra el widget. */
data class EstadoWidget(val titulo: String, val artista: String, val portada: String, val sonando: Boolean)

/**
 * Widget con anterior / reproducir / siguiente; el diseño cambia con el tamaño.
 * Los botones hablan con la sesión del servicio (arrancándolo si estaba parado).
 */
class WidgetControles : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pendiente = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try { pintar(context, actual ?: guardado(context)) } finally { pendiente.finish() }
        }
    }

    // Al estirarlo o encogerlo se cambia de diseño.
    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, opciones: Bundle
    ) = onUpdate(context, manager, intArrayOf(id))

    override fun onReceive(context: Context, intent: Intent) {
        val accion = intent.action
        if (accion != ANTERIOR && accion != ALTERNAR && accion != SIGUIENTE) return super.onReceive(context, intent)
        val pendiente = goAsync()
        val app = context.applicationContext
        val ambito = CoroutineScope(Dispatchers.Main)
        val futuro = MediaController.Builder(app, SessionToken(app, ComponentName(app, MusicService::class.java)))
            .buildAsync()
        // Al conectar (o fallar) se lanza en `ambito`: una corrutina ya terminada no
        // ejecutaría nada y el receptor se quedaría sin cerrar.
        futuro.addListener({
            ambito.launch {
                val mando = runCatching { futuro.get() }.getOrNull()
                try {
                    if (mando != null && mando.mediaItemCount > 0) {
                        if (mando.playbackState == Player.STATE_IDLE) mando.prepare()
                        when (accion) {
                            ANTERIOR -> mando.seekToPrevious()
                            SIGUIENTE -> mando.seekToNext()
                            else -> if (mando.playWhenReady) mando.pause() else mando.play()
                        }
                        // Da tiempo a que empiece: Android pasa el servicio a primer plano.
                        delay(3_000)
                    }
                } finally {
                    mando?.release()
                    pendiente.finish()
                }
            }
        }, { it.run() })
    }

    companion object {
        private const val ANTERIOR = "com.auramusic.app.widget.ANTERIOR"
        private const val ALTERNAR = "com.auramusic.app.widget.ALTERNAR"
        private const val SIGUIENTE = "com.auramusic.app.widget.SIGUIENTE"

        private val portadas = HashMap<String, Bitmap>()
        // Lo que hay ahora en el reproductor (null con el servicio parado).
        var actual: EstadoWidget? = null

        fun hayAlguno(ctx: Context) = AppWidgetManager.getInstance(ctx)
            .getAppWidgetIds(ComponentName(ctx, WidgetControles::class.java)).isNotEmpty()

        // La canción en la que se quedó la cola guardada (con el servicio parado).
        private fun guardado(ctx: Context): EstadoWidget? = runCatching {
            val prefs = ctx.getSharedPreferences(MusicService.PREFS_COLA, Context.MODE_PRIVATE)
            val o = JSONArray(prefs.getString("items", null) ?: return null).getJSONObject(prefs.getInt("indice", 0))
            EstadoWidget(o.optString("titulo"), o.optString("artista"), o.optString("portada"), false)
        }.getOrNull()

        private suspend fun portada(ctx: Context, url: String, lado: Int): Bitmap? {
            if (url.isBlank()) return null
            val clave = "$url|$lado"
            portadas[clave]?.let { return it }
            val peticion = ImageRequest.Builder(ctx).data(url).size(lado).allowHardware(false)
                .transformations(RoundedCornersTransformation(lado / 6f)).build()
            return ctx.imageLoader.execute(peticion).drawable?.toBitmap()?.also {
                if (portadas.size >= 4) portadas.clear()
                portadas[clave] = it
            }
        }

        /**
         * El diseño según el hueco (en dp). El mínimo es 2×2 (widget_controles.xml), así
         * en todos los tamaños se ven portada, nombre y botones.
         */
        private fun diseno(ancho: Int, alto: Int) = when {
            ancho < 260 -> R.layout.widget_cuadrado
            alto >= 240 -> R.layout.widget_grande
            else -> R.layout.widget_controles
        }

        /** Repinta todos los widgets puestos, cada uno a su tamaño. */
        suspend fun pintar(ctx: Context, estado: EstadoWidget?) {
            val manager = AppWidgetManager.getInstance(ctx)
            val tumbado = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            manager.getAppWidgetIds(ComponentName(ctx, WidgetControles::class.java)).forEach { id ->
                val medidas = manager.getAppWidgetOptions(id)
                // De pie vale el ancho mínimo y el alto máximo; tumbado, al revés.
                val ancho = medidas.getInt(
                    if (tumbado) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
                    else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 } ?: 320
                val alto = medidas.getInt(
                    if (tumbado) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                    else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: 140
                manager.updateAppWidget(id, vista(ctx, estado, diseno(ancho, alto)))
            }
        }

        private suspend fun vista(ctx: Context, estado: EstadoWidget?, diseno: Int): RemoteViews {
            val vista = RemoteViews(ctx.packageName, diseno)
            vista.setTextViewText(R.id.widget_titulo, estado?.titulo ?: ctx.getString(R.string.widget_sin_cancion))
            vista.setTextViewText(R.id.widget_artista, estado?.artista.orEmpty())
            val imagen = estado?.let {
                portada(ctx, it.portada, if (diseno == R.layout.widget_grande) 480 else 320)
            }
            if (imagen != null) vista.setImageViewBitmap(R.id.widget_portada, imagen)
            else vista.setImageViewResource(R.id.widget_portada, R.drawable.widget_nota)
            val sonando = estado?.sonando == true
            vista.setImageViewResource(R.id.widget_alternar,
                if (sonando) R.drawable.widget_pausa else R.drawable.widget_reproducir)
            vista.setContentDescription(R.id.widget_alternar,
                ctx.getString(if (sonando) R.string.widget_pausar else R.string.widget_reproducir))

            val fijo = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            listOf(R.id.widget_anterior to ANTERIOR, R.id.widget_alternar to ALTERNAR,
                R.id.widget_siguiente to SIGUIENTE).forEach { (id, accion) ->
                val intent = Intent(ctx, WidgetControles::class.java).setAction(accion)
                vista.setOnClickPendingIntent(id, PendingIntent.getBroadcast(ctx, 0, intent, fijo))
            }
            val abrir = Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val alTocar = PendingIntent.getActivity(ctx, 7, abrir, fijo)
            vista.setOnClickPendingIntent(R.id.widget_portada, alTocar)
            vista.setOnClickPendingIntent(R.id.widget_info, alTocar)
            return vista
        }
    }
}

/** El servicio lo añade al reproductor para que el widget siga la canción y el estado. */
class ActualizadorWidget(
    private val ctx: Context,
    private val player: Player,
    private val scope: CoroutineScope
) : Player.Listener {
    private var trabajo: Job? = null
    private var pintado: EstadoWidget? = null

    override fun onEvents(p: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED)) return
        val item = player.currentMediaItem ?: return
        val estado = EstadoWidget(
            item.mediaMetadata.title?.toString().orEmpty(), item.mediaMetadata.artist?.toString().orEmpty(),
            item.mediaMetadata.artworkUri?.toString().orEmpty(), player.playWhenReady
        )
        WidgetControles.actual = estado
        // Sin widget puesto no se dibuja.
        if (estado == pintado || !WidgetControles.hayAlguno(ctx)) return
        pintado = estado
        trabajo?.cancel()
        trabajo = scope.launch { WidgetControles.pintar(ctx, estado) }
    }

    /** Al cerrarse el servicio: queda en pausa. */
    fun alCerrar() {
        WidgetControles.actual = null
        val estado = pintado?.copy(sonando = false) ?: return
        CoroutineScope(Dispatchers.Main).launch { WidgetControles.pintar(ctx, estado) }
    }
}
