package ar.apuntador.oido

import java.text.Normalizer

/**
 * Sigue la lectura del guion: recibe lo que se va oyendo y sabe cuál es la próxima palabra.
 * Tolera palabras salteadas, cambiadas o mal oídas, y vuelve atrás si se relee una parte.
 */
class Lector(lineas: List<String>) {
    companion object {
        fun normal(t: String) = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^a-z ]"), " ").replace(Regex(" +"), " ").trim()
        private const val VENTANA = 7
    }
    /** norma: la palabra como la escribe el reconocedor; vacía si es un número o un signo (se saltea). */
    class Palabra(val norma: String, val linea: Int, val ini: Int, val fin: Int)

    val palabras: List<Palabra> = lineas.flatMapIndexed { i, l -> Regex("\\S+").findAll(l).map { Palabra(normal(it.value).replace(" ", ""), i, it.range.first, it.range.last + 1) }.toList() }
    private val comienzo = IntArray(lineas.size + 1).also { c -> var p = 0; for (i in lineas.indices) { c[i] = p; while (p < palabras.size && palabras[p].linea == i) p++ }; c[lineas.size] = palabras.size }
    var pos = 0; private set          // próxima palabra por decir
    private var base = 0              // dónde estaba al empezar a hablar este tramo
    val terminado get() = palabras.subList(pos, palabras.size).all { it.norma.isEmpty() }
    val linea get() = if (palabras.isEmpty()) 0 else palabras[minOf(pos, palabras.size - 1)].linea

    fun inicio(l: Int) = comienzo[l.coerceIn(0, comienzo.size - 1)]
    fun irA(l: Int) { pos = inicio(l); base = pos }
    fun avanzarUna() { if (pos < palabras.size) { pos++; base = pos } }
    fun afirmar() { base = pos }

    /** Frase que hay que repetir con "va de nuevo": la actual o, si todavía no dijo nada de ella, la que acaba de terminar. */
    fun paraRepetir(): Int {
        if (palabras.isEmpty()) return 0
        if (pos >= palabras.size) return palabras.last().linea
        val l = linea; val dichas = palabras.subList(inicio(l), pos).count { it.norma.isNotEmpty() }
        return if (dichas == 0 && l > 0) l - 1 else l
    }

    fun oir(texto: String, final: Boolean) {
        val ws = normal(texto).split(" ").filter { it.isNotEmpty() && it != "unk" }
        var p = base
        for (w in ws) {
            var i = p; var k = 0
            while (i < palabras.size && k < VENTANA) {
                val n = palabras[i].norma
                if (n.isNotEmpty()) { if (n == w && (k <= 1 || k <= 3 && w.length >= 4 || w.length >= 6)) { p = i + 1; break }; k++ }
                i++
            }
        }
        // Releyó o salteó un tramo: las últimas palabras seguidas calzan en otro lugar cercano
        val cola = ws.takeLast(4)
        if (cola.size == 4 && cola.sumOf { it.length } >= 14) {
            val reales = palabras.indices.filter { palabras[it].norma.isNotEmpty() }
            val fines = (0..reales.size - 4).filter { s -> (0..3).all { palabras[reales[s + it]].norma == cola[it] } }.map { reales[it + 3] + 1 }
            fines.minByOrNull { kotlin.math.abs(it - p) }?.let { if (kotlin.math.abs(it - p) in 1..80) p = it }
        }
        pos = p; if (final) base = p
    }
}
