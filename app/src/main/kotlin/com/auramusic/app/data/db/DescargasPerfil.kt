package com.auramusic.app.data.db

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/*
 * Cada perfil de gusto ve solo sus descargas. El archivo de audio es UNO por
 * canción (`songs.isDownloaded` y `localPath` siguen diciendo si está en el
 * teléfono); esta tabla dice qué perfiles lo ven. Se borra el archivo cuando no
 * queda ninguno.
 */

/**
 * Sin clave foránea a `songs`: se anota al PEDIR la descarga, cuando la canción
 * puede no estar todavía en la base. Al borrar un perfil se van sus filas.
 */
@Entity(
    tableName = "descargas_perfil",
    primaryKeys = ["perfilId", "songId"],
    foreignKeys = [ForeignKey(PerfilEntity::class, ["id"], ["perfilId"], ForeignKey.CASCADE)],
    indices = [Index("songId")]
)
data class DescargaPerfil(val perfilId: String, val songId: String)

@Dao
interface DescargaPerfilDao {
    /** Las descargadas que ve el perfil activo (al cambiar de perfil se actualiza sola). */
    @Query("""
        SELECT s.* FROM songs s INNER JOIN descargas_perfil d ON d.songId = s.id
        WHERE s.isDownloaded = 1 AND d.perfilId = (SELECT id FROM perfiles WHERE activo = 1)
        ORDER BY s.title
    """)
    fun delActivo(): Flow<List<SongEntity>>

    @Query("INSERT OR IGNORE INTO descargas_perfil (perfilId, songId) SELECT id, :songId FROM perfiles WHERE activo = 1")
    suspend fun anotarEnActivo(songId: String)

    @Query("INSERT OR IGNORE INTO descargas_perfil (perfilId, songId) SELECT id, :songId FROM perfiles WHERE id = :perfilId")
    suspend fun anotar(perfilId: String, songId: String)

    /** Una descarga que se quedó sin dueño es del principal: nunca se borra sola. */
    @Query("""
        INSERT OR IGNORE INTO descargas_perfil (perfilId, songId)
        SELECT id, :songId FROM perfiles WHERE id = '$PERFIL_PRINCIPAL'
        AND NOT EXISTS (SELECT 1 FROM descargas_perfil WHERE songId = :songId)
    """)
    suspend fun darAPrincipalSiNadie(songId: String)

    @Query("DELETE FROM descargas_perfil WHERE songId = :songId AND perfilId = (SELECT id FROM perfiles WHERE activo = 1)")
    suspend fun quitarDelActivo(songId: String)

    @Query("SELECT COUNT(*) FROM descargas_perfil WHERE songId = :songId")
    suspend fun duenos(songId: String): Int

    /** La quita del perfil activo; true si ya no la ve ninguno (hay que borrar el archivo). */
    @Transaction
    suspend fun soltarDelActivo(songId: String): Boolean {
        quitarDelActivo(songId)
        return duenos(songId) == 0
    }

    /** Las que solo tiene [perfilId]: se borran con él. */
    @Query("""
        SELECT songId FROM descargas_perfil d WHERE d.perfilId = :perfilId
        AND NOT EXISTS (SELECT 1 FROM descargas_perfil o WHERE o.songId = d.songId AND o.perfilId != :perfilId)
    """)
    suspend fun soloDe(perfilId: String): List<String>

    /** Todas (solo el backup). */
    @Query("SELECT * FROM descargas_perfil")
    suspend fun todas(): List<DescargaPerfil>
}

/**
 * v4 → v5: solo crea la tabla y la rellena. No borra ni cambia nada. Cada descarga
 * que ya existe la ven los perfiles que escucharon la canción, le dieron Me gusta o
 * la tienen en una playlist; si ninguno, el principal.
 */
val MIGRACION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `descargas_perfil` (`perfilId` TEXT NOT NULL, `songId` TEXT NOT NULL, " +
            "PRIMARY KEY(`perfilId`, `songId`), " +
            "FOREIGN KEY(`perfilId`) REFERENCES `perfiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_descargas_perfil_songId` ON `descargas_perfil` (`songId`)")
        // El perfil activo tiene su historial en `songs`…
        db.execSQL("INSERT OR IGNORE INTO descargas_perfil (perfilId, songId) " +
            "SELECT p.id, s.id FROM songs s, perfiles p WHERE p.activo = 1 AND s.isDownloaded = 1 " +
            "AND (s.isLiked = 1 OR s.playCount > 0 OR s.lastPlayed > 0)")
        // …y los demás en `perfil_canciones`.
        db.execSQL("INSERT OR IGNORE INTO descargas_perfil (perfilId, songId) " +
            "SELECT p.id, s.id FROM perfil_canciones pc " +
            "INNER JOIN songs s ON s.id = pc.songId INNER JOIN perfiles p ON p.id = pc.perfilId " +
            "WHERE p.activo = 0 AND s.isDownloaded = 1 AND (pc.isLiked = 1 OR pc.playCount > 0 OR pc.lastPlayed > 0)")
        db.execSQL("INSERT OR IGNORE INTO descargas_perfil (perfilId, songId) " +
            "SELECT p.id, s.id FROM playlist_songs ps " +
            "INNER JOIN playlists pl ON pl.id = ps.playlistId " +
            "INNER JOIN songs s ON s.id = ps.songId INNER JOIN perfiles p ON p.id = pl.perfilId " +
            "WHERE s.isDownloaded = 1")
        db.execSQL("INSERT OR IGNORE INTO descargas_perfil (perfilId, songId) " +
            "SELECT p.id, s.id FROM songs s, perfiles p WHERE p.id = '$PERFIL_PRINCIPAL' AND s.isDownloaded = 1 " +
            "AND NOT EXISTS (SELECT 1 FROM descargas_perfil d WHERE d.songId = s.id)")
    }
}
