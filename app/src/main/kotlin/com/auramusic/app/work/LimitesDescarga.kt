package com.auramusic.app.work

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/*
 * Límites de una descarga de audio: lo que manda el servidor tiene que cuadrar
 * con lo pedido y nunca pasar de un tope, se sepa o no el tamaño de antemano.
 */

/** Unas 14 horas a 160 kbps: ninguna canción o mezcla real se acerca. */
const val TOPE_DESCARGA = 1L shl 30

private const val PARCIAL_ABANDONADO_MS = 60L * 60 * 1000

/** El servidor mandó algo que no cuadra con lo pedido. */
class RespuestaInvalida(motivo: String) : IOException(motivo)

/**
 * Lo que se espera del cuerpo de una respuesta ya revisada.
 * [total]: tamaño del archivo (-1 si no se sabe). [largo]: bytes exactos que debe
 * traer (null si no se sabe). [maximo]: de aquí no se escribe ni un byte más.
 * [completo]: la respuesta es el archivo entero (200).
 */
data class Tramo(val total: Long, val largo: Long?, val maximo: Long, val completo: Boolean)

private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")

/**
 * Revisa la respuesta a un pedido de bytes [desde]..[hasta] antes de escribir.
 * [totalConocido] es el tamaño ya sabido (clen o un trozo anterior), -1 si no hay.
 */
fun revisarTramo(
    codigo: Int, contentRange: String?, contentLength: Long,
    desde: Long, hasta: Long, totalConocido: Long, tope: Long = TOPE_DESCARGA
): Tramo = when (codigo) {
    200 -> {
        // El archivo entero solo vale al principio (auditoría 1.4.1, AUD-001).
        if (desde > 0) throw RespuestaInvalida("El servidor ignoró el Range a mitad de descarga")
        if (totalConocido > 0 && contentLength >= 0 && contentLength != totalConocido)
            throw RespuestaInvalida("Tamaño $contentLength, se esperaba $totalConocido")
        val total = if (totalConocido > 0) totalConocido else contentLength.takeIf { it >= 0 } ?: -1L
        if (total == 0L) throw RespuestaInvalida("Respuesta vacía")
        if (total > tope) throw RespuestaInvalida("Archivo de $total bytes, pasa del tope")
        val largo = total.takeIf { it > 0 }
        Tramo(total, largo, largo ?: tope, completo = true)
    }
    206 -> {
        val partes = contentRange?.let { CONTENT_RANGE.matchEntire(it.trim()) }
            ?: throw RespuestaInvalida("206 sin Content-Range válido")
        val (a, b, t) = partes.destructured
        val inicio = a.toLongOrNull()
        val fin = b.toLongOrNull()
        if (inicio != desde) throw RespuestaInvalida("Trozo fuera de sitio: pedido $desde, llegó $inicio")
        if (fin == null || fin < desde || fin > hasta) throw RespuestaInvalida("Trozo distinto del pedido")
        val anunciado = if (t == "*") null else t.toLongOrNull() ?: throw RespuestaInvalida("Total ilegible")
        if (anunciado != null && totalConocido > 0 && anunciado != totalConocido)
            throw RespuestaInvalida("El total cambió de $totalConocido a $anunciado")
        val total = anunciado ?: totalConocido
        if (total > tope || fin >= tope) throw RespuestaInvalida("La descarga pasa del tope")
        if (total > 0 && fin >= total) throw RespuestaInvalida("Trozo más allá del final")
        val largo = fin - desde + 1
        if (contentLength >= 0 && contentLength != largo)
            throw RespuestaInvalida("El cuerpo no mide lo que dice el Content-Range")
        Tramo(total, largo, largo, completo = false)
    }
    else -> throw RespuestaInvalida("HTTP $codigo")
}

/**
 * Copia [entrada] en [salida] sin pasar de [maximo]: si llega más, falla sin
 * escribir el exceso. [seguir] se llama entre bloques para poder cancelar.
 */
fun copiarConTope(entrada: InputStream, salida: OutputStream, maximo: Long, seguir: () -> Unit): Long {
    val bloque = ByteArray(8 * 1024)
    var copiados = 0L
    while (true) {
        seguir()
        val n = entrada.read(bloque)
        if (n < 0) return copiados
        if (n > maximo - copiados) throw RespuestaInvalida("Llegaron más bytes de los esperados")
        salida.write(bloque, 0, n)
        copiados += n
    }
}

/** Borra los `.part` que quedaron de una app muerta a mitad (los vivos se están escribiendo). */
fun borrarParcialesViejos(carpeta: File, ahora: Long = System.currentTimeMillis()) {
    carpeta.listFiles { f -> f.name.endsWith(".part") && ahora - f.lastModified() > PARCIAL_ABANDONADO_MS }
        ?.forEach { it.delete() }
}
