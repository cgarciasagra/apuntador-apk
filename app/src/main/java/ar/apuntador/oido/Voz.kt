package ar.apuntador.oido

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock.elapsedRealtime
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice

/** Dicta con la voz de Android (de preferencia, el motor de Google) o con la argentina incluida. */
class Voz(private val ctx: Context, private val alEstarLista: () -> Unit) {
    companion object { const val GOOGLE = "com.google.android.tts" }
    private val h = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    val argentina = VozArgentina(ctx) { h.post(alEstarLista) }
    private var pista: AudioTrack? = null
    @Volatile private var lista = false
    private var id = 0; private var espera: ((Boolean) -> Unit)? = null; private var limite: Runnable? = null

    fun iniciar() {
        lista = false; tts?.shutdown()
        val hay = ctx.packageManager.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0).any { it.serviceInfo.packageName == GOOGLE }
        tts = TextToSpeech(ctx, { r ->
            lista = r == TextToSpeech.SUCCESS
            tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(i: String?) { h.post { if (i == "$id") plazo(45_000, true) } }
                override fun onDone(i: String?) { h.post { if (i == "$id") fin(true) } }
                @Deprecated("") override fun onError(i: String?) { h.post { if (i == "$id") fin(false) } }
                override fun onError(i: String?, c: Int) { h.post { if (i == "$id") fin(false) } }
            })
            h.post(alEstarLista)
        }, if (hay) GOOGLE else null)
    }
    fun voces(): List<Voice> = de(true).ifEmpty { if (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) de(false) else emptyList() }
    private fun de(soloEs: Boolean): List<Voice> = try {
        if (!lista) emptyList() else tts?.voices.orEmpty().filter { (!soloEs || it.locale.language in setOf("es", "spa")) && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }.sortedBy { it.name }
    } catch (e: Exception) { emptyList() }

    private fun plazo(ms: Long, r: Boolean) { limite?.let(h::removeCallbacks); limite = Runnable { fin(r) }.also { h.postDelayed(it, ms) } }
    private fun fin(r: Boolean) { limite?.let(h::removeCallbacks); val e = espera; espera = null; e?.invoke(r) }

    /**
     * Llamar en el hilo principal. "listo" recibe true al terminar de hablar, false si falló; si se calla antes, no se llama.
     * "paciencia": cuánto esperar a que esté preparada una frase con la voz argentina antes de usar la de Android.
     */
    fun hablar(texto: String, voz: String, vel: Float, tono: Float, vol: Float, paciencia: Long, listo: (Boolean) -> Unit) {
        callar(); if (voz != VozArgentina.ID) return sistema(texto, voz, vel, tono, vol, listo)
        val mio = id; espera = listo; val desde = elapsedRealtime(); argentina.urgente(texto)
        fun intentar() {
            if (mio != id) return
            val p = try { argentina.pista(texto, vel, tono, vol) } catch (_: Exception) { null }
            when {
                p != null -> sonar(p.first, p.second)
                !argentina.fallo(texto) && elapsedRealtime() - desde < (if (voces().isEmpty()) 60_000 else paciencia) -> h.postDelayed({ intentar() }, 60)
                else -> { espera = null; sistema(texto, "", vel, tono, vol, listo) }
            }
        }
        intentar()
    }
    private fun sonar(p: AudioTrack, ms: Long) {
        pista = p; val mio = id
        try { p.play() } catch (_: Exception) { fin(false); return }
        h.postDelayed({ if (mio == id) { soltar(); fin(true) } }, ms + 120)
    }
    private fun soltar() { pista?.let { try { it.stop() } catch (_: Exception) {}; it.release() }; pista = null }

    private fun sistema(texto: String, voz: String, vel: Float, tono: Float, vol: Float, listo: (Boolean) -> Unit) {
        val v = voces(); val t = tts
        if (t == null || v.isEmpty()) { listo(false); return }
        espera = listo; id++
        t.voice = v.firstOrNull { it.name == voz } ?: v.firstOrNull { !it.isNetworkConnectionRequired } ?: v.first()
        t.setSpeechRate(vel); t.setPitch(tono); plazo(9000, false)
        if (t.speak(texto, TextToSpeech.QUEUE_FLUSH, Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, vol) }, "$id") != TextToSpeech.SUCCESS) fin(false)
    }
    fun callar() { espera = null; limite?.let(h::removeCallbacks); id++; soltar(); tts?.stop() }
}
