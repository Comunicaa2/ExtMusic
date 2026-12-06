package com.auramusic.app.data.repository

/**
 * Reparte en varias partes una biblioteca que no cabe en un solo backup. Cada
 * playlist va entera en una parte, con sus canciones; las demás canciones se
 * reparten detrás. Una canción que está en dos playlists puede ir en dos partes:
 * importar suma, así que repetirla no cambia nada.
 */
object PartirRespaldo {
    /** [peso] es lo que ocupa la playlist en sí, sin sus canciones. */
    class Lista(val id: String, val canciones: List<String>, val peso: Long)

    class Parte {
        val listas = mutableListOf<String>()
        val canciones = LinkedHashSet<String>()
        val vacia get() = listas.isEmpty() && canciones.isEmpty()
    }

    /**
     * [peso] da lo que ocupa cada canción (aproximado); [pesoPrimera] es lo que ya
     * lleva la primera parte (cola y ajustes). Algo que no quepa ni solo se queda en
     * su parte: quien llama comprueba cada una.
     */
    fun repartir(
        listas: List<Lista>, canciones: List<String>, peso: (String) -> Long,
        pesoPrimera: Long, presupuesto: Long, maxCanciones: Int, maxListas: Int
    ): List<Parte> {
        val partes = mutableListOf(Parte())
        var usado = pesoPrimera

        fun poner(lista: Lista?, suyas: List<String>) {
            var parte = partes.last()
            var nuevas = suyas.filterTo(LinkedHashSet()) { it !in parte.canciones }
            var suma = (lista?.peso ?: 0L) + nuevas.sumOf(peso)
            val noCabe = usado + suma > presupuesto ||
                parte.canciones.size + nuevas.size > maxCanciones ||
                (lista != null && parte.listas.size >= maxListas)
            if (noCabe && !parte.vacia) {
                parte = Parte().also { partes += it }
                nuevas = LinkedHashSet(suyas)
                suma = (lista?.peso ?: 0L) + nuevas.sumOf(peso)
                usado = 0
            }
            if (lista != null) parte.listas += lista.id
            parte.canciones += nuevas
            usado += suma
        }

        listas.forEach { poner(it, it.canciones) }
        val enListas = listas.flatMapTo(HashSet()) { it.canciones }
        canciones.filter { it !in enListas }.forEach { poner(null, listOf(it)) }
        return partes
    }
}
