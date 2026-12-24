package com.auramusic.app.data.resumen

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.auramusic.app.data.db.SongEntity
import java.time.DayOfWeek
import java.time.LocalDate

/** Una canción en el resumen: cuántas veces sonó y el tiempo aproximado. */
data class Escuchada(
    val id: String, val titulo: String, val artista: String, val portada: String,
    val veces: Long, val ms: Long
)

/** Una fila tal cual: lo que sonó una canción en un día (para el backup). */
data class EscuchaDia(val perfil: String, val dia: String, val cancion: String, val veces: Long, val ms: Long)

enum class Periodo {
    DIA, SEMANA, MES, ANIO, SIEMPRE;

    /** Primer día que entra (la semana empieza en lunes). */
    fun desde(hoy: LocalDate = LocalDate.now()): LocalDate = when (this) {
        DIA -> hoy
        SEMANA -> hoy.with(DayOfWeek.MONDAY)
        MES -> hoy.withDayOfMonth(1)
        ANIO -> hoy.withDayOfYear(1)
        SIEMPRE -> LocalDate.of(2000, 1, 1)
    }
}

/**
 * Lo que se escucha cada día, por perfil de gusto. Base aparte de la biblioteca:
 * solo sirve para «Tu resumen»; fuera del teléfono solo va si se exporta un backup.
 */
class ResumenStore private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx, "resumen.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE escuchas (dia TEXT NOT NULL, perfil TEXT NOT NULL, cancion TEXT NOT NULL, " +
                "titulo TEXT NOT NULL, artista TEXT NOT NULL, portada TEXT NOT NULL, " +
                "veces INTEGER NOT NULL, ms INTEGER NOT NULL, PRIMARY KEY (perfil, dia, cancion))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, antes: Int, ahora: Int) = Unit

    fun sumar(perfil: String, id: String, titulo: String, artista: String, portada: String, ms: Long) {
        val dia = LocalDate.now().toString()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "INSERT OR IGNORE INTO escuchas VALUES (?,?,?,?,?,?,0,0)",
                arrayOf(dia, perfil, id, titulo, artista, portada)
            )
            db.execSQL(
                "UPDATE escuchas SET veces = veces + 1, ms = ms + ? WHERE perfil = ? AND dia = ? AND cancion = ?",
                arrayOf<Any>(ms, perfil, dia, id)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun desde(perfil: String, dia: LocalDate): List<Escuchada> = readableDatabase.rawQuery(
        "SELECT cancion, MAX(titulo), MAX(artista), MAX(portada), SUM(veces), SUM(ms) FROM escuchas " +
            "WHERE perfil = ? AND dia >= ? GROUP BY cancion", arrayOf(perfil, dia.toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Escuchada(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5))
            )
        }
    }

    fun todas(): List<EscuchaDia> = readableDatabase.rawQuery(
        "SELECT perfil, dia, cancion, veces, ms FROM escuchas", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                EscuchaDia(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4))
            )
        }
    }

    /** Al importar: en cada día se queda el mayor de lo que hay y lo que llega. */
    fun fusionar(filas: List<Pair<EscuchaDia, SongEntity>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            filas.forEach { (e, c) ->
                db.execSQL(
                    "INSERT OR IGNORE INTO escuchas VALUES (?,?,?,?,?,?,0,0)",
                    arrayOf(e.dia, e.perfil, e.cancion, c.title, c.artist, c.thumbnailUrl)
                )
                db.execSQL(
                    "UPDATE escuchas SET veces = MAX(veces, ?), ms = MAX(ms, ?) " +
                        "WHERE perfil = ? AND dia = ? AND cancion = ?",
                    arrayOf<Any>(e.veces, e.ms, e.perfil, e.dia, e.cancion)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        @Volatile private var unica: ResumenStore? = null
        fun de(ctx: Context): ResumenStore = unica ?: synchronized(this) {
            unica ?: ResumenStore(ctx.applicationContext).also { unica = it }
        }
    }
}
