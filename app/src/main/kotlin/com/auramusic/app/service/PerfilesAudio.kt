package com.auramusic.app.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Un ecualizador por salida de audio. En las preferencias del [Ecualizador] se anota la
 * salida en uso, y sus valores llevan su id detrás («niveles@bt:WH-CH520»). El altavoz
 * del teléfono usa las claves sin sufijo.
 */
object PerfilesAudio {
    const val ALTAVOZ = "altavoz"
    const val CABLE = "cable"
    private const val DISPOSITIVO = "dispositivo"
    private const val NOMBRE = "nombre@"
    private val POR_PERFIL = listOf(Ecualizador.ACTIVO, Ecualizador.PRESET, Ecualizador.NIVELES)

    data class Perfil(val id: String, val nombre: String)

    fun actual(prefs: SharedPreferences): String = prefs.getString(DISPOSITIVO, ALTAVOZ) ?: ALTAVOZ

    /** La clave de [base] para la salida [id] (por defecto, la que está en uso). */
    fun clave(prefs: SharedPreferences, base: String, id: String = actual(prefs)) =
        if (id == ALTAVOZ) base else "$base@$id"

    fun nombre(prefs: SharedPreferences, id: String): String = prefs.getString(NOMBRE + id, null).orEmpty()

    /** Los demás perfiles guardados: el altavoz primero, luego por nombre. */
    fun otros(prefs: SharedPreferences): List<Perfil> {
        val enUso = actual(prefs)
        val guardados = prefs.all.keys.filter { it.startsWith(NOMBRE) }
            .map { it.removePrefix(NOMBRE) }
            .map { Perfil(it, nombre(prefs, it)) }
            .sortedBy { it.nombre.lowercase() }
        return (listOf(Perfil(ALTAVOZ, "")) + guardados).filter { it.id != enUso }
    }

    fun olvidar(prefs: SharedPreferences, id: String) {
        if (id == ALTAVOZ) return
        prefs.edit().apply {
            remove(NOMBRE + id)
            POR_PERFIL.forEach { remove("$it@$id") }
        }.apply()
    }

    /** Sigue las conexiones; avisa también al registrarse. Devuelve cómo dejar de seguirlas. */
    fun seguir(contexto: Context): () -> Unit {
        val app = contexto.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        val aviso = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(nuevos: Array<out AudioDeviceInfo>) = anotar(app)
            override fun onAudioDevicesRemoved(quitados: Array<out AudioDeviceInfo>) = anotar(app)
        }
        audio.registerAudioDeviceCallback(aviso, Handler(Looper.getMainLooper()))
        anotar(app)
        return { audio.unregisterAudioDeviceCallback(aviso) }
    }

    private fun anotar(ctx: Context) {
        val prefs = Ecualizador.preferencias(ctx)
        val salidas = ctx.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        // Con varias conectadas manda la que Android elige: Bluetooth, USB, cable.
        val salida = salidas.filter { prioridad(it.type) > 0 }.maxByOrNull { prioridad(it.type) }
        val nombre = salida?.productName?.toString()?.trim().orEmpty()
        val id = when (salida?.type?.let { prioridad(it) }) {
            3 -> "bt:$nombre"
            2 -> "usb:$nombre"
            1 -> CABLE
            else -> ALTAVOZ
        }
        val anterior = actual(prefs)
        if (id == anterior) return
        prefs.edit().apply {
            if (id != ALTAVOZ) {
                // Uno nuevo empieza con lo que estaba puesto.
                if (!prefs.contains(NOMBRE + id)) {
                    putBoolean("${Ecualizador.ACTIVO}@$id",
                        prefs.getBoolean(clave(prefs, Ecualizador.ACTIVO), false))
                    listOf(Ecualizador.PRESET, Ecualizador.NIVELES).forEach { base ->
                        prefs.getString(clave(prefs, base), null)?.let { putString("$base@$id", it) }
                    }
                }
                putString(NOMBRE + id, nombre)
            }
            putString(DISPOSITIVO, id)
        }.apply()
    }

    private fun prioridad(tipo: Int) = when (tipo) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 3
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> 2
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> 1
        else -> 0
    }
}
