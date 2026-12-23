package ar.apuntador.oido

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock.elapsedRealtime
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.android.StorageService
import java.text.Normalizer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * El dictado, frase por frase, sin depender de ninguna pantalla. Todo corre en el hilo principal.
 * "Va de nuevo" no avanza ni retrocede: suma una regrabación y repite la frase actual.
 */
@SuppressLint("StaticFieldLeak")
object Dictador {
    enum class Fase { APAGADO, ESPERANDO, CUENTA, DICTANDO, TURNO, REGRABAR, PAUSADO, TERMINADO }
    class Linea(val texto: String, val voz: String, val extra: Double, var retakesForCurrentLine: Int, var hecha: Boolean)
    private const val GUARDA_ECO = 1500L

    private lateinit var ctx: Context
    lateinit var voz: Voz; private set
    lateinit var mic: Microfono; private set
    private val h = Handler(Looper.getMainLooper())
    val oyentes = LinkedHashSet<() -> Unit>()
    var burbuja: Burbuja? = null

    var fase = Fase.APAGADO; private set
    var lineas = emptyList<Linea>(); private set
    var currentIndex = 0; private set
    var aviso = ""; private set
    val modeloListo get() = iniciado && mic.modelo != null
    val activo get() = fase != Fase.APAGADO
    val enMarcha get() = fase in setOf(Fase.CUENTA, Fase.DICTANDO, Fase.TURNO, Fase.REGRABAR)
    private var iniciado = false
    private var cfg = JSONObject()
    private var turno = 0          // cambia en cada paso: lo asíncrono de pasos anteriores se descarta
    private var hasta = 0L; private var tope = 0L; private var guarda = 0L; private var ultimaVoz = 0L
    private var pitidos = 0
    private var inicioTurno = 0L
    private var oido = ""; private var oidoDesde = 0L; private var oidoFinal = false
    private var fallas = 0
    private var dicho = ""; private var parcial = "" // todo lo oído en este turno
    private var fondo: AudioTrack? = null
    private var botones: MediaSession? = null

    fun iniciar(c: Context) {
        if (iniciado) return
        iniciado = true; ctx = c.applicationContext
        voz = Voz(ctx) { avisar() }; voz.iniciar()
        mic = Microfono(ctx) { e -> h.post { alOir(e) } }
        StorageService.unpack(ctx, "modelo-es", "modelo", { mic.modelo = it; avisar() }, { aviso = "No se pudo preparar el reconocimiento: ${it.message}"; avisar() })
    }
    private fun avisar() = oyentes.toList().forEach { it() }

    // ---------- órdenes ----------
    fun armar(datos: JSONObject) {
        val a = datos.getJSONArray("lineas")
        lineas = List(a.length()) { a.getJSONObject(it).run { Linea(getString("text"), optString("voz", getString("text")), optDouble("extra", 0.0), optInt("retakesForCurrentLine"), optBoolean("done")) } }
        currentIndex = datos.optInt("currentIndex").coerceIn(0, lineas.size - 1); cfg = datos.getJSONObject("cfg"); aviso = ""; fallas = 0
        if (lineas.all { it.hecha }) { currentIndex = 0; lineas.forEach { it.hecha = false } }
        ctx.startForegroundService(Intent(ctx, Vivo::class.java))
        encenderFondo(); encenderBotones(); mic.abierto = true
        if (cfg.optString("vozURI") == VozArgentina.ID) voz.argentina.preparar((lineas.drop(currentIndex) + lineas.take(currentIndex)).map { it.voz })
        pasar(Fase.ESPERANDO); mic.escuchar(true)
        h.removeCallbacks(tic); h.post(tic); burbuja?.mostrar()
    }
    fun apagar() {
        if (!activo) return
        turno++; h.removeCallbacks(tic); voz.callar(); mic.escuchar(false)
        fondo?.release(); fondo = null; botones?.release(); botones = null
        pasar(Fase.APAGADO); burbuja?.ocultar(); ctx.stopService(Intent(ctx, Vivo::class.java))
    }
    /** "Punterox, comenzar": arranca, o sigue si estaba en pausa. */
    fun comenzar() {
        when (fase) {
            Fase.ESPERANDO -> {}
            Fase.PAUSADO -> { dictar(); return }
            Fase.TERMINADO -> { currentIndex = 0; lineas.forEach { it.hecha = false } }
            else -> return
        }
        turno++; voz.callar(); mic.abierto = false
        pitidos = if (cfg.optBoolean("cuenta")) 3 else 1; pitido(if (pitidos == 1) 880 else 660)
        hasta = elapsedRealtime() + 1000; pasar(Fase.CUENTA)
    }
    fun vaDeNuevo(): Boolean {
        if (fase !in setOf(Fase.DICTANDO, Fase.TURNO, Fase.PAUSADO, Fase.TERMINADO)) return false // en REGRABAR ya está pedida
        val l = lineas[currentIndex]; l.retakesForCurrentLine++; l.hecha = false
        turno++; voz.callar(); mic.abierto = false; pitido(520)
        hasta = elapsedRealtime() + (cfg.optDouble("pausaRepetir", 1.0) * 1000).toLong(); pasar(Fase.REGRABAR)
        return true
    }
    fun pausar() { if (enMarcha) { turno++; voz.callar(); abrirOido(); pasar(Fase.PAUSADO) } }
    fun alternar() { if (enMarcha) pausar() else comenzar() }
    fun mover(d: Int) {
        if (!activo) return
        val j = currentIndex + d
        if (d > 0 && fase == Fase.TURNO) lineas[currentIndex].hecha = true
        if (j >= lineas.size) { if (enMarcha) { turno++; voz.callar(); abrirOido(); pasar(Fase.TERMINADO) }; return }
        currentIndex = maxOf(0, j); if (d < 0) lineas[currentIndex].hecha = false
        if (enMarcha && fase != Fase.CUENTA) dictar() else { if (fase == Fase.TERMINADO) fase = Fase.PAUSADO; pasar(fase) }
    }

    // ---------- pasos ----------
    private fun pasar(f: Fase) {
        fase = f; oido = ""; oidoFinal = false; ponerGramatica()
        botones?.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        avisar()
    }
    private fun dictar() {
        val id = ++turno; val l = lineas[currentIndex]
        mic.abierto = false; aviso = ""; pasar(Fase.DICTANDO)
        val previo = (cfg.optDouble("previo", 0.2) * 1000).toLong()
        if (previo > 0) pitido(330, previo.toInt(), 0.025)
        h.postDelayed({
            if (id != turno) return@postDelayed
            voz.hablar(limpiar(l.voz), cfg.optString("vozURI"), num("rate"), num("pitch"), num("volume"), 2500) { bien ->
                if (id != turno) return@hablar
                if (!bien) { if (fallas++ < 1) dictar() else { aviso = "La voz no respondió"; pausar() }; return@hablar }
                fallas = 0; abrirOido()
                val ahora = elapsedRealtime(); val palabras = l.texto.split(Regex("\\s+")).size
                val pausa = cfg.optDouble("pausa", 3.0).let { if (cfg.optBoolean("adaptar", true)) maxOf(it, 0.8 + palabras / 2.3) else it } + l.extra
                inicioTurno = ahora; guarda = ahora + GUARDA_ECO; hasta = ahora + (pausa * 1000).toLong(); tope = hasta + 8000; ultimaVoz = 0; dicho = ""; parcial = ""
                pasar(Fase.TURNO)
            }
        }, previo)
    }
    private fun num(k: String) = cfg.optDouble(k, 1.0).toFloat()
    private fun abrirOido() { mic.abierto = true }

    private val tic = object : Runnable {
        override fun run() {
            val ahora = elapsedRealtime()
            escucharOrden(ahora)
            when (fase) {
                Fase.CUENTA -> if (ahora >= hasta) { if (--pitidos > 0) { pitido(if (pitidos == 1) 880 else 660); hasta = ahora + 1000 } else dictar() }
                Fase.REGRABAR -> if (ahora >= hasta) dictar()
                // Mientras se oiga hablar no avanza: quizá estés terminando la frase o por decir "va de nuevo"
                Fase.TURNO -> if (!mic.atrasado && (terminoDeHablar(ahora) || ahora >= hasta && (ahora - ultimaVoz > 1000 || ahora > tope))) {
                    // Si no se te oyó decir nada, vuelve a dictar la misma frase (no cuenta como regrabación).
                    // Si otra app le quitó el micrófono no puede saberlo, y avanza como antes.
                    if (ultimaVoz < inicioTurno + 300 && !mic.silenciado) dictar()
                    else {
                        lineas[currentIndex].hecha = true
                        if (currentIndex >= lineas.size - 1) pasar(Fase.TERMINADO) else { currentIndex++; dictar() }
                    }
                }
                else -> {}
            }
            if (activo) h.postDelayed(this, 80)
        }
    }

    // ---------- oído ----------
    /** Ya dijo casi toda la frase, llegó al final y se quedó callado: no hace falta esperar el resto de la pausa. */
    private fun terminoDeHablar(ahora: Long): Boolean {
        val l = lineas[currentIndex]
        if (!cfg.optBoolean("avanzar", true) || ahora < guarda || ultimaVoz == 0L || ahora - ultimaVoz < ((cfg.optDouble("alTerminar", 1.5) + l.extra) * 1000).toLong()) return false
        val frase = normal(l.texto).split(" ").filter { it.isNotEmpty() }; val oidas = normal("$dicho $parcial").split(" ").filter { it.isNotEmpty() && it != "unk" }
        if (frase.isEmpty()) return false
        val quedan = oidas.toMutableList(); val aciertos = frase.count { quedan.remove(it) }
        return aciertos >= frase.size * 0.6 && oidas.takeLast(4).any { it in frase.takeLast(3) }
    }
    private fun normal(t: String) = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^a-z ]"), " ").replace(Regex(" +"), " ").trim()
    private val otraVez = Regex("(?:^| )(?:va|vas|ba) de ?nuevo$")
    private val inicio = Regex("(?:^| )punter[oa]s?(?: equis)? (?:comenzar|comienza|comience|empezar)$")

    private fun ponerGramatica() {
        val comunes = listOf("va de nuevo", "perdón", "uy", "no", "bueno", "[unk]")
        val arranque = listOf("puntero comenzar", "punteros comenzar", "puntero equis comenzar", "puntero comienza", "puntero", "punteros", "comenzar", "a", "el", "de", "que", "y", "vamos")
        mic.gramatica = JSONArray(if (fase == Fase.TURNO || fase == Fase.DICTANDO) {
            val ps = Regex("[a-záéíóúüñ]+").findAll(lineas[currentIndex].texto.lowercase()).map { it.value }.toList()
            (ps.distinct() + ps.joinToString(" ") + comunes).filter { it.isNotBlank() }
        } else if (fase == Fase.ESPERANDO) arranque + listOf("bueno", "[unk]") else arranque + comunes).toString()
    }
    private fun alOir(e: JSONObject) {
        when (e.getString("t")) {
            "habla" -> ultimaVoz = elapsedRealtime()
            "silencio" -> avisar()
            "error" -> { aviso = e.getString("texto"); avisar() }
            "parcial", "final" -> {
                val t = normal(e.getString("texto")); if (t.isNotEmpty()) ultimaVoz = elapsedRealtime()
                if (t != oido) { oido = t; oidoDesde = elapsedRealtime() }
                oidoFinal = e.getString("t") == "final" && t.isNotEmpty()
                if (e.getString("t") == "final") { dicho += " $t"; parcial = "" } else parcial = t
            }
        }
    }
    /** La orden tiene que ser lo último dicho, quedarse quieta un instante y llegar pasada la guarda anti-eco. */
    private fun escucharOrden(ahora: Long) {
        if (oido.isEmpty() || !(oidoFinal || ahora - oidoDesde >= 350)) return
        when (fase) {
            Fase.TURNO -> if (ahora >= guarda && otraVez.containsMatchIn(oido) && !Regex("(?:va|vas|ba) de ?nuevo").containsMatchIn(normal(lineas[currentIndex].texto))) vaDeNuevo()
            Fase.ESPERANDO, Fase.PAUSADO, Fase.TERMINADO -> if (inicio.containsMatchIn(oido)) comenzar() else if (fase != Fase.ESPERANDO && otraVez.containsMatchIn(oido)) vaDeNuevo()
            else -> {}
        }
    }

    // ---------- sonido ----------
    fun limpiar(t: String) = t.replace(Regex("[*#_~|<>\\[\\]]|[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]|[\\u2600-\\u27BF]|\\uFE0F|\\u200D"), " ").trim()
    private fun pista(m: ShortArray, vol: Float, repetir: Boolean) = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(m.size * 2).build().apply { write(m, 0, m.size); setVolume(vol); if (repetir) setLoopPoints(0, m.size, -1); play() }
    private fun pitido(hz: Int, ms: Int = 120, nivel: Double = 0.12) {
        val n = 16 * ms; val m = ShortArray(n) { (sin(2 * PI * hz * it / 16000) * nivel * 32767 * minOf(1.0, it / 300.0, (n - it) / 300.0)).toInt().toShort() }
        try { val t = pista(m, num("volume"), false); h.postDelayed({ t.release() }, ms + 600L) } catch (_: Exception) {}
    }
    /** Ruido casi inaudible: evita que el Bluetooth se duerma y se coma la primera sílaba. */
    private fun encenderFondo() { fondo?.release(); fondo = if (cfg.optBoolean("despierto", true)) try { pista(ShortArray(32000) { Random.nextInt(-12, 13).toShort() }, 1f, true) } catch (_: Exception) { null } else null }
    private fun encenderBotones() {
        botones?.release()
        botones = MediaSession(ctx, "punterox").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = alternar(); override fun onPause() = alternar()
                override fun onSkipToNext() { if (!vaDeNuevo()) comenzar() }
                override fun onSkipToPrevious() = mover(-1)
            }, h); isActive = true
        }
    }
    fun auricular(): Boolean = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* BLE_HEADSET */)
    }

    fun texto() = when (fase) {
        Fase.APAGADO -> "Apagado"; Fase.ESPERANDO -> "Di «Punterox, comenzar»"; Fase.CUENTA -> "Prepárate"; Fase.DICTANDO -> "Escucha"
        Fase.TURNO -> "Tu turno"; Fase.REGRABAR -> "Va de nuevo"; Fase.PAUSADO -> aviso.ifEmpty { "En pausa" }; Fase.TERMINADO -> "Terminado"
    }
    fun progreso() = JSONObject().put("fase", fase.name).put("currentIndex", currentIndex).put("silenciado", iniciado && mic.silenciado).put("aviso", aviso).put("oido", oido)
        .put("retakes", JSONArray(lineas.map { it.retakesForCurrentLine })).put("done", JSONArray(lineas.map { it.hecha }))
}
