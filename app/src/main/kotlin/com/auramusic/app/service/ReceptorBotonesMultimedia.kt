package com.auramusic.app.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import com.auramusic.app.util.sinUrls
import org.json.JSONArray

/**
 * Receptor de los botones multimedia (audífonos, coche, controles del sistema) cuando
 * la app está parada.
 *
 * Con la app parada el botón arranca el servicio en primer plano, y Android cierra la
 * app si en ~10 s no suena nada (RemoteServiceException). Con el perfil activo sin cola
 * guardada no hay qué reproducir: no se arranca el servicio y el botón no hace nada.
 * Con el servicio vivo el botón llega directo a su sesión y no pasa por aquí.
 */
@OptIn(UnstableApi::class)
class ReceptorBotonesMultimedia : MediaButtonReceiver() {

    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean {
        if (hayColaGuardada(context)) return true
        Log.i(TAG, "Botón multimedia sin cola guardada: no se arranca el servicio")
        return false
    }

    private companion object {
        const val TAG = "BotonesMultimedia"

        // Ante cualquier duda, como antes: se arranca. Solo se evita cuando es seguro
        // que MusicService.restaurarCola() no va a cargar nada.
        fun hayColaGuardada(context: Context): Boolean = runCatching {
            val json = context.getSharedPreferences(MusicService.PREFS_COLA, Context.MODE_PRIVATE)
                .getString("items", null)
            json != null && JSONArray(json).length() > 0
        }.getOrElse { Log.w(TAG, "No se pudo leer la cola guardada: ${it.message.sinUrls()}"); true }
    }
}
