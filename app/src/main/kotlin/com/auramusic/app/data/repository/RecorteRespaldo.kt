package com.auramusic.app.data.repository

/**
 * Lo único que un backup recorta: una cola más larga que el tope de una lista.
 * Si la biblioteca no cabe en un archivo se parte (ver [PartirRespaldo]).
 */
object RecorteRespaldo {
    /** [maximo] elementos de la cola alrededor del actual, con la nueva posición de este. */
    fun <T> alrededorDe(cola: List<T>, indice: Int, maximo: Int): Pair<List<T>, Int> {
        if (cola.size <= maximo) return cola to indice
        val actual = indice.coerceIn(0, cola.lastIndex)
        val inicio = (actual - maximo / 2).coerceIn(0, cola.size - maximo)
        return cola.subList(inicio, inicio + maximo) to (actual - inicio)
    }
}
