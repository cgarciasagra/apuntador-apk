package ar.apuntador.oido

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LectorTest {
    private val g = listOf("¿Sabías que casi nadie termina de ver tus Reels?", "La inflación fue del 2,4 por ciento", "y acumula 31,8 en el año.", "Hoy te muestro cómo grabo de corrido.", "Chau, hasta mañana.")
    private fun Lector.di(t: String, final: Boolean = true) { val w = t.split(" "); for (i in 1..w.size) oir(w.take(i).joinToString(" "), false); if (final) oir(t, true) }

    @Test fun lee_todo_de_corrido() { val l = Lector(g); l.di("sabias que casi nadie termina de ver tus reels la inflacion fue del [unk] por ciento y acumula [unk] en el ano hoy te muestro como grabo de corrido chau hasta manana"); assertTrue(l.terminado) }
    @Test fun lee_en_tramos() { val l = Lector(g); l.di("sabías que casi nadie"); l.di("termina de ver tus reels"); assertEquals(1, l.linea); l.di("la inflación fue"); assertEquals(l.inicio(1) + 3, l.pos) }
    @Test fun tolera_errores() { val l = Lector(g); l.di("sabés que casi nadie nunca termina ver tus reels la inflación"); assertEquals(l.inicio(1) + 2, l.pos) }
    @Test fun no_salta_por_palabras_sueltas() { val l = Lector(g); l.di("sabías que"); l.di("de por en y"); assertTrue("pos ${l.pos}", l.pos <= 6) }
    @Test fun relectura_vuelve_atras() { val l = Lector(g); l.di("sabías que casi nadie termina de ver tus reels la inflación fue del"); l.di("sabías que casi nadie termina"); assertEquals(5, l.pos) }
    @Test fun va_de_nuevo_en_la_mitad() { val l = Lector(g); l.di("sabías que casi nadie termina de ver tus reels la inflación fue"); assertEquals(1, l.paraRepetir()) }
    @Test fun va_de_nuevo_recien_terminada() { val l = Lector(g); l.di("sabías que casi nadie termina de ver tus reels"); assertEquals(0, l.paraRepetir()) }
    @Test fun va_de_nuevo_al_final() { val l = Lector(g); l.irA(4); l.di("chau hasta mañana"); assertEquals(4, l.paraRepetir()); l.irA(4); assertEquals(l.inicio(4), l.pos) }
    @Test fun numero_al_final() { val l = Lector(listOf("Cuesta 1.500")); l.di("cuesta [unk]"); assertTrue(l.terminado) }
    private val h = listOf("Sabías que casi nadie termina de ver tus videos.", "La inflación del mes fue del 2,4 por ciento según el informe oficial.", "Hoy te muestro cómo grabo todo de corrido y sin olvidarme nada.")
    @Test fun relectura_mal_oida() { val l = Lector(h); l.irA(2); l.di("la del mes fue cómo"); assertEquals(1, l.linea); l.di("según el oficial"); assertEquals(2, l.linea); assertEquals(l.inicio(2), l.pos) }
    @Test fun ruido_no_adelanta() { val l = Lector(h); l.irA(2); l.di("cómo"); l.di("según el oficial"); assertEquals(l.inicio(2), l.pos) }
    @Test fun saltea_una_frase() { val l = Lector(h); l.di("hoy te muestro cómo grabo"); assertEquals(2, l.linea) }
    @Test fun frases_que_empiezan_igual() { val l = Lector(listOf("Hoy te muestro cómo grabo solo.", "Hoy te muestro cómo edito rápido.")); l.di("hoy te muestro cómo grabo solo"); assertEquals(1, l.linea); l.di("hoy te muestro cómo edito"); assertEquals(l.inicio(1) + 5, l.pos) }
    @Test fun vacio() { val l = Lector(listOf("")); l.di("hola"); assertEquals(0, l.pos) }
}
