package com.auramusic.app.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.util.Log
import kotlin.math.abs
import kotlin.math.ln

/**
 * Ecualizador propio: el [Equalizer] de Android sobre la sesión de audio del reproductor.
 * Las bandas (cuántas y en qué frecuencia) las pone cada teléfono; lo habitual son 5.
 *
 * Cada salida de audio tiene sus valores ([PerfilesAudio]).
 * Se guarda en su propio archivo de preferencias; la pantalla lo escribe y el servicio
 * lo aplica al momento. Apagado no se crea ningún efecto (no estorba al audio offload).
 */
class Ecualizador(contexto: Context) {

    private val prefs = preferencias(contexto)
    private var efecto: Equalizer? = null
    private var sesion = 0

    // Campo y no lambda suelta: SharedPreferences guarda el listener con referencia débil.
    private val alCambiar = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> aplicar() }

    private val dejarDeSeguir: () -> Unit

    init {
        prefs.registerOnSharedPreferenceChangeListener(alCambiar)
        dejarDeSeguir = PerfilesAudio.seguir(contexto)
    }

    fun setSesion(audioSessionId: Int) {
        if (audioSessionId == sesion) return
        soltar()
        sesion = audioSessionId
        aplicar()
    }

    fun liberar() {
        dejarDeSeguir()
        prefs.unregisterOnSharedPreferenceChangeListener(alCambiar)
        soltar()
    }

    private fun soltar() {
        efecto?.let { runCatching { it.enabled = false; it.release() } }
        efecto = null
    }

    private fun aplicar() {
        if (!activo(prefs) || sesion == 0) { soltar(); return }
        runCatching {
            val eq = efecto ?: Equalizer(PRIORIDAD, sesion).also { efecto = it }
            val (minimo, maximo) = eq.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
            val niveles = niveles(prefs, eq.numberOfBands.toInt())
            niveles.forEachIndexed { i, db ->
                eq.setBandLevel(i.toShort(), (db * 100).coerceIn(minimo, maximo).toShort())
            }
            eq.enabled = true
        }.onFailure { Log.w("Ecualizador", "No se pudo aplicar (sesión $sesion)", it); soltar() }
    }

    /** Las bandas de este teléfono: frecuencia central en Hz y el margen en dB. */
    data class Bandas(val hz: List<Int>, val minimoDb: Int, val maximoDb: Int)

    companion object {
        const val ACTIVO = "activo"
        const val PRESET = "preset"
        const val NIVELES = "niveles"
        // Por encima de los ecualizadores del sistema (el AudioFX de LineageOS usa 100 y
        // si no, se queda el control y cambiar bandas lanza UnsupportedOperationException).
        // Apagado el nuestro se suelta y vuelve el del sistema.
        private const val PRIORIDAD = 1000

        fun preferencias(ctx: Context): SharedPreferences =
            ctx.getSharedPreferences("ecualizador", Context.MODE_PRIVATE)

        /** null si el teléfono no tiene ecualizador. */
        fun bandas(ctx: Context): Bandas? = runCatching {
            // Sesión propia y desechable: no toca lo que esté sonando.
            val id = ctx.getSystemService(AudioManager::class.java).generateAudioSessionId()
            val eq = Equalizer(0, id)
            try {
                Bandas(
                    (0 until eq.numberOfBands).map { eq.getCenterFreq(it.toShort()) / 1000 },
                    eq.bandLevelRange[0] / 100, eq.bandLevelRange[1] / 100
                )
            } finally { eq.release() }
        }.getOrNull()

        fun activo(prefs: SharedPreferences, id: String = PerfilesAudio.actual(prefs)) =
            prefs.getBoolean(PerfilesAudio.clave(prefs, ACTIVO, id), false)

        fun preset(prefs: SharedPreferences, id: String = PerfilesAudio.actual(prefs)) =
            prefs.getString(PerfilesAudio.clave(prefs, PRESET, id), "plano").orEmpty()

        fun ponerActivo(prefs: SharedPreferences, activo: Boolean) {
            prefs.edit().putBoolean(PerfilesAudio.clave(prefs, ACTIVO), activo).apply()
        }

        fun niveles(prefs: SharedPreferences, cuantas: Int): List<Int> {
            val guardados = prefs.getString(PerfilesAudio.clave(prefs, NIVELES), null)?.split(",")?.mapNotNull { it.toIntOrNull() }.orEmpty()
            return List(cuantas) { guardados.getOrElse(it) { 0 } }
        }

        fun guardarNiveles(prefs: SharedPreferences, niveles: List<Int>, preset: String) {
            prefs.edit()
                .putString(PerfilesAudio.clave(prefs, NIVELES), niveles.joinToString(","))
                .putString(PerfilesAudio.clave(prefs, PRESET), preset)
                .apply()
        }

        private val ANCLAS = listOf(60, 230, 910, 3600, 14000)

        /** Ajustes rápidos en dB para las frecuencias de [ANCLAS]. */
        val PRESETS: List<Pair<String, List<Int>>> = listOf(
            "plano" to listOf(0, 0, 0, 0, 0),
            "bajos" to listOf(7, 4, 0, 0, 0),
            "voz" to listOf(-2, 0, 4, 3, 0),
            "agudos" to listOf(0, 0, 0, 4, 6),
            "rock" to listOf(5, 2, -1, 2, 4)
        )

        /** Cada banda del teléfono toma el valor del ancla más cercana (en octavas). */
        fun paraBandas(valores: List<Int>, hz: List<Int>): List<Int> = hz.map { f ->
            valores[ANCLAS.indices.minBy { abs(ln(ANCLAS[it].toDouble() / f.coerceAtLeast(1))) }]
        }
    }
}
