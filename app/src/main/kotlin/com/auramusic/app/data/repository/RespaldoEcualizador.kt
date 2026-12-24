package com.auramusic.app.data.repository

import android.content.Context
import com.auramusic.app.service.Ecualizador

/**
 * El ecualizador y sus perfiles dentro del backup, como pares clave-valor de sus
 * preferencias. La salida en uso no va: la decide lo que haya conectado.
 */
object RespaldoEcualizador {
    private val CLAVE = Regex("(activo|preset|niveles|nombre)(@(cable|(bt|usb):.{0,100}))?")
    private val NIVELES = Regex("-?\\d{1,2}(,-?\\d{1,2}){0,15}")
    private val PRESETS = Ecualizador.PRESETS.map { it.first }.toSet() + ""
    private const val MAX_CLAVES = 200

    /** null si nunca se ha tocado. */
    fun exportar(ctx: Context): Map<String, String>? =
        Ecualizador.preferencias(ctx).all
            .filterKeys { CLAVE.matches(it) }
            .mapValues { it.value.toString() }
            .ifEmpty { null }

    /** Los perfiles del backup pisan a los del mismo dispositivo; los demás se quedan. */
    fun importar(ctx: Context, datos: Map<String, String>) {
        val editor = Ecualizador.preferencias(ctx).edit()
        datos.entries.take(MAX_CLAVES).forEach { (clave, valor) ->
            val base = CLAVE.matchEntire(clave)?.groupValues?.get(1) ?: return@forEach
            when (base) {
                Ecualizador.ACTIVO -> editor.putBoolean(clave, valor == "true")
                Ecualizador.PRESET -> if (valor in PRESETS) editor.putString(clave, valor)
                Ecualizador.NIVELES -> if (NIVELES.matches(valor)) editor.putString(clave, valor)
                else -> editor.putString(clave, valor.take(100))
            }
        }
        editor.apply()
    }
}
