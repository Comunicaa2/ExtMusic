package com.auramusic.app.service

import android.content.Context
import android.content.SharedPreferences

/*
 * Cada perfil de gusto tiene su cola. La del activo vive donde siempre
 * (MusicService.PREFS_COLA, así restaurar y el backup no cambian) y anota de qué
 * perfil es; las de los demás esperan cada una en su archivo.
 */
object ColasPorPerfil {

    /** Clave de PREFS_COLA con el perfil al que pertenece la cola que hay en ella. */
    const val DUENO = "perfil"

    private fun activa(ctx: Context) = ctx.getSharedPreferences(MusicService.PREFS_COLA, Context.MODE_PRIVATE)
    private fun archivoDe(perfilId: String) = "cola_perfil_$perfilId"
    private fun deperfil(ctx: Context, perfilId: String) =
        ctx.getSharedPreferences(archivoDe(perfilId), Context.MODE_PRIVATE)

    fun dueno(ctx: Context): String? = activa(ctx).getString(DUENO, null)

    // Los botones de aleatorio y repetir también son de cada perfil, haya cola o no.
    // El de aleatorio es el ajuste "Barajar al reproducir una lista": aquí va la copia
    // que acompaña a la cola y el servicio la pone en los ajustes al cambiar.
    const val ALEATORIO = "aleatorio"
    const val REPETIR = "repetir"

    // El orden de antes de barajar va con su cola: así apagar Aleatorio lo devuelve
    // aunque se haya cambiado de perfil o cerrado la app.
    private const val ORDEN = "orden"

    fun orden(ctx: Context): List<String>? = ordenDe(activa(ctx))

    fun ordenDe(prefs: SharedPreferences): List<String>? = prefs.getString(ORDEN, null)?.let { json ->
        runCatching { org.json.JSONArray(json).let { a -> List(a.length()) { a.getString(it) } } }.getOrNull()
    }

    fun guardarOrden(ctx: Context, ids: List<String>?) = ponerOrden(activa(ctx).edit(), ids).apply()

    fun ponerOrden(editor: SharedPreferences.Editor, ids: List<String>?): SharedPreferences.Editor =
        if (ids.isNullOrEmpty()) editor.remove(ORDEN) else editor.putString(ORDEN, org.json.JSONArray(ids).toString())

    /** Una cola sin dueño (de antes de la 1.4.4) es del perfil activo. */
    fun marcar(ctx: Context, perfilId: String) {
        activa(ctx).edit().putString(DUENO, perfilId).commit()
    }

    /**
     * Aparta la cola activa como la de [anterior] y pone la de [nuevo] (vacía si no
     * tiene). Si la app muere a mitad, al repetirlo no se pierde ninguna: primero se
     * copia la que hay y luego un solo commit pone la nueva y cambia el dueño.
     */
    fun cambiar(ctx: Context, anterior: String, nuevo: String) {
        val activa = activa(ctx)
        copiar(activa, deperfil(ctx, anterior).edit()).commit()
        copiar(deperfil(ctx, nuevo), activa.edit()).putString(DUENO, nuevo).commit()
        ctx.deleteSharedPreferences(archivoDe(nuevo))
    }

    /**
     * Dónde dejar la cola que trae un backup para [perfilId]: la activa si es la de
     * ese perfil (o si el backup no dice de quién es); si no, la suya, que espera a
     * que se cambie a él. [perfilId] tiene que venir ya validado: da nombre al archivo.
     */
    fun preferenciasDe(ctx: Context, perfilId: String?, perfilActivo: String): SharedPreferences =
        if (perfilId == null || perfilId == (dueno(ctx) ?: perfilActivo)) activa(ctx) else deperfil(ctx, perfilId)

    /** Al borrar un perfil. */
    fun borrar(ctx: Context, perfilId: String) {
        ctx.deleteSharedPreferences(archivoDe(perfilId))
    }

    // Las claves que forman una cola; la que falte en el origen se quita del destino.
    private fun copiar(origen: SharedPreferences, destino: SharedPreferences.Editor): SharedPreferences.Editor {
        if (origen.contains(ALEATORIO)) destino.putBoolean(ALEATORIO, origen.getBoolean(ALEATORIO, false))
        else destino.remove(ALEATORIO)
        if (origen.contains(REPETIR)) destino.putInt(REPETIR, origen.getInt(REPETIR, 0))
        else destino.remove(REPETIR)
        val items = origen.getString("items", null)
        if (items == null) {
            destino.remove("items").remove("indice").remove("posicion").remove("origen").remove(ORDEN)
        } else {
            destino.putString("items", items)
                .putInt("indice", origen.getInt("indice", 0))
                .putLong("posicion", origen.getLong("posicion", 0L))
                .putString("origen", origen.getString("origen", null))
                .putString(ORDEN, origen.getString(ORDEN, null))
        }
        return destino
    }
}
