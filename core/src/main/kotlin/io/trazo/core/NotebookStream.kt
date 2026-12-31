package io.trazo.core

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Lee el archivo de un cuaderno (JSON en UTF-8) de a pedazos y separa cada página como su propio texto, sin armar
 * nunca el archivo entero en memoria. Con un cuaderno de 110 MB, leerlo entero (bytes + texto + copias de cada
 * página) pasaba el límite de memoria de la app en la Tab S11 y el cuaderno no abría.
 *
 * Solo mira llaves, corchetes, comas, dos puntos y comillas (con sus escapes): los bytes de las páginas se copian
 * tal cual. Devuelve null si el archivo no tiene la forma esperada (quien llama lo lee entero como antes).
 */
internal object NotebookStream {
    /** El documento con `"pages":[]` y el texto de cada página, en orden. */
    class Parts(val skeleton: String, val pages: List<String>)

    private const val MAX_DEPTH = 256

    /** @param firstOnly corta al completar la primera página (el esqueleto queda incompleto). */
    fun split(input: InputStream, firstOnly: Boolean = false): Parts? {
        val skeleton = ByteArrayOutputStream(8 * 1024)
        var page: ByteArrayOutputStream? = null
        val pages = ArrayList<String>()
        val types = ByteArray(MAX_DEPTH)
        val expectKey = BooleanArray(MAX_DEPTH)
        val keys = arrayOfNulls<String>(MAX_DEPTH)
        var depth = 0
        var inString = false
        var escaped = false
        var key: ByteArrayOutputStream? = null
        var notebookDepth = -1
        var pagesDepth = -1
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            for (i in 0 until n) {
                val b = buf[i].toInt()
                if (inString) {
                    (page ?: skeleton).write(b)
                    if (escaped) {
                        escaped = false
                        key?.write(b)
                    } else if (b == '\\'.code) {
                        escaped = true
                        key?.write(b)
                    } else if (b == '"'.code) {
                        inString = false
                        key?.let { keys[depth - 1] = it.toString(Charsets.UTF_8); key = null }
                    } else {
                        key?.write(b)
                    }
                    continue
                }
                // Entre páginas: la coma no va al esqueleto y lo que empieza es una página nueva.
                if (page == null && depth == pagesDepth) {
                    when (b) {
                        ','.code -> continue
                        ' '.code, '\n'.code, '\r'.code, '\t'.code, ']'.code -> Unit
                        '{'.code -> page = ByteArrayOutputStream(64 * 1024)
                        else -> return null
                    }
                }
                val out = page ?: skeleton
                out.write(b)
                when (b) {
                    '"'.code -> {
                        inString = true
                        if (page == null && depth > 0 && types[depth - 1] == OBJ && expectKey[depth - 1]) key = ByteArrayOutputStream(16)
                    }
                    ':'.code -> if (depth > 0 && types[depth - 1] == OBJ) expectKey[depth - 1] = false
                    ','.code -> if (depth > 0 && types[depth - 1] == OBJ) expectKey[depth - 1] = true
                    '{'.code, '['.code -> {
                        if (depth >= MAX_DEPTH) return null
                        if (page == null) {
                            if (b == '{'.code && depth == 1 && keys[0] == "notebook") notebookDepth = depth + 1
                            if (b == '['.code && depth == notebookDepth && keys[depth - 1] == "pages") pagesDepth = depth + 1
                        }
                        types[depth] = if (b == '{'.code) OBJ else ARR
                        expectKey[depth] = b == '{'.code
                        keys[depth] = null
                        depth++
                    }
                    '}'.code, ']'.code -> {
                        if (depth == 0) return null
                        depth--
                        val p = page
                        if (p != null && depth == pagesDepth) {
                            pages += p.toString(Charsets.UTF_8)
                            page = null
                            if (firstOnly) return Parts("", pages)
                        }
                    }
                }
            }
        }
        if (pagesDepth < 0 || depth != 0 || inString || page != null) return null
        return Parts(skeleton.toString(Charsets.UTF_8), pages)
    }

    private const val OBJ: Byte = 1
    private const val ARR: Byte = 2
}
