package ar.apuntador.oido

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Escucha órdenes. Android deja que un servicio de accesibilidad con la fuente VOICE_RECOGNITION
 * reciba audio aunque otra app (la cámara) esté grabando; con cualquier otra fuente recibiría silencio.
 * Usa el micrófono del teléfono, para que el auricular Bluetooth no pase a modo llamada.
 */
class Microfono(private val ctx: Context, private val emitir: (JSONObject) -> Unit) {
    companion object { const val HZ = 48000; private const val TROZO = 2400; private const val DIFUSO = 40 }

    private val diag = ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    @Volatile var modelo: Model? = null
    @Volatile private var escucha = false
    @Volatile var silenciado = false; private set // Android le está dando el micrófono solo a otra app
    private var hilo: Thread? = null
    private var hiloVoz: Thread? = null
    @Volatile var gramatica = "[\"[unk]\"]" // lo único que puede oír ahora (lista JSON)
    @Volatile var abierto = true // falso mientras el dictador habla: ese audio no se analiza ni se acumula
    private val cola = ArrayBlockingQueue<ShortArray>(200)

    val escuchando get() = escucha
    @Volatile var ficticio: ShortArray? = null // solo en la versión de prueba: reemplaza lo que oye el micrófono
    var mudo = false
    /** Hay audio oído que todavía no se terminó de analizar. */
    val atrasado get() = cola.size > 6
    private var posF = 0

    @Synchronized fun escuchar(si: Boolean) {
        if (si == escucha) return
        escucha = si
        if (si) { cola.clear(); hiloVoz = Thread({ reconocer() }, "voz").also { it.start() }; arrancar() }
        
    }

    private fun arrancar() { if (hilo == null) hilo = Thread({ capturar() }, "microfono").also { it.start() } }

    @Synchronized private fun debeCerrar(): Boolean {
        if (escucha) return false
        hilo = null; return true
    }

    @SuppressLint("MissingPermission")
    private fun capturar() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        while (!debeCerrar()) { // si otra app nos corta el micrófono, se vuelve a intentar
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, TROZO * 2 * 8))
                check(rec.state == AudioRecord.STATE_INITIALIZED) { "el micrófono está ocupado" }
                // Solo con auricular Bluetooth se fuerza el micrófono del teléfono (evita el modo llamada).
                // Con cable no: en algunos teléfonos MediaTek eso manda el sonido al parlante.
                val am = ctx.getSystemService(AudioManager::class.java)
                val bt = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26) }
                if (bt) am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { rec.preferredDevice = it }
                rec.startRecording()
                val buf = ShortArray(TROZO); val filtro = Bajar(); var vueltas = 0
                while (!debeCerrar()) {
                    val n = rec.read(buf, 0, TROZO)
                    check(n >= 0) { "lectura $n" }
                    if (n == 0) continue
                    if (++vueltas % 10 == 0 && Build.VERSION.SDK_INT >= 29) marcar(rec.activeRecordingConfiguration?.isClientSilenced == true)
                    if (mudo) buf.fill(0)
                    ficticio?.let { f -> for (i in 0 until n) buf[i] = if (posF < f.size) f[posF++] else 0; if (posF >= f.size) { ficticio = null; posF = 0 } }
                    if (abierto) { cola.offer(filtro.aplicar(buf, n)); nivel(buf, n) }
                }
                return
            } catch (e: Exception) {
                android.util.Log.w("Punterox", "micrófono: ${e.message}"); marcar(true); Thread.sleep(700)
            } finally { try { rec?.stop() } catch (_: Exception) {}; rec?.release() }
        }
    }
    private fun marcar(s: Boolean) { if (s != silenciado) { silenciado = s; emitir(JSONObject().put("t", "silencio").put("si", s)) } }

    /** Avisa que alguien habla (o que queda audio por analizar) para que el dictado no avance encima. */
    private var piso = 150.0; private var aviso = 0L
    private fun nivel(b: ShortArray, n: Int) {
        var s = 0.0; for (i in 0 until n) s += b[i].toDouble() * b[i]
        val rms = kotlin.math.sqrt(s / n)
        piso = if (rms < piso) piso * 0.8 + rms * 0.2 else minOf(piso * 1.004, 1500.0)
        val ahora = android.os.SystemClock.elapsedRealtime()
        if ((rms > maxOf(piso * 3.5, 250.0) || cola.size > 8) && ahora - aviso > 250) { aviso = ahora; emitir(JSONObject().put("t", "habla")) }
    }

    /** 48 kHz a 16 kHz con filtro pasabajos */
    private class Bajar {
        private val k = DoubleArray(31).also { h ->
            for (i in h.indices) { val x = i - 15; val s = if (x == 0) 0.29 else sin(PI * 0.29 * x) / (PI * x); h[i] = s * (0.54 - 0.46 * cos(2 * PI * i / 30)) }
            val t = h.sum(); for (i in h.indices) h[i] /= t
        }
        private val azar = kotlin.random.Random(1) // el silencio digital perfecto descalibra al reconocedor
        private val previo = ShortArray(30)
        fun aplicar(b: ShortArray, n: Int): ShortArray {
            val x = ShortArray(30 + n); previo.copyInto(x); b.copyInto(x, 30, 0, n)
            val out = ShortArray(n / 3) { j -> var s = 0.0; val o = j * 3; for (i in 0..30) s += k[i] * x[o + i]; (s + azar.nextInt(-DIFUSO, DIFUSO + 1)).toInt().coerceIn(-32768, 32767).toShort() }
            x.copyInto(previo, 0, n, n + 30); return out
        }
    }

    private fun reconocer() {
        try {
            while (modelo == null) { if (!escucha) return; Thread.sleep(50) }
            var actual = gramatica; var r = Recognizer(modelo, 16000f, actual)
            var ultimo = ""; var limpio = true; var ms = 0L; var trozos = 0
            while (escucha) {
                if (!abierto) { cola.clear(); if (!limpio) { r.reset(); ultimo = ""; limpio = true }; Thread.sleep(20); continue }
                val uno = cola.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                val resto = ArrayList<ShortArray>(); cola.drainTo(resto, 30) // de a varios trozos si hay atraso: es más rápido
                val a = ShortArray(uno.size + resto.sumOf { it.size }); uno.copyInto(a); var o = uno.size; for (x in resto) { x.copyInto(a, o); o += x.size }
                if (gramatica != actual) { actual = gramatica; if (diag) android.util.Log.i("Punterox", "DIAG gramática $actual")
                    r.close(); r = Recognizer(modelo, 16000f, actual); ultimo = ""; emitir(JSONObject().put("t", "final").put("texto", "")) }
                limpio = false
                val t0 = android.os.SystemClock.elapsedRealtime()
                if (r.acceptWaveForm(a, a.size)) {
                    val t = JSONObject(r.result).optString("text"); ultimo = ""; if (diag) android.util.Log.i("Punterox", "DIAG final '$t'")
                    if (t.isNotBlank()) emitir(JSONObject().put("t", "final").put("texto", t))
                } else {
                    val p = JSONObject(r.partialResult).optString("partial")
                    if (p != ultimo) { ultimo = p; emitir(JSONObject().put("t", "parcial").put("texto", p)) }
                }
                ms += android.os.SystemClock.elapsedRealtime() - t0
                trozos += 1 + resto.size
                if (trozos >= 100) { android.util.Log.i("Punterox", "reconocimiento: $ms ms por ${trozos * 50} ms de audio, en cola ${cola.size}"); ms = 0; trozos = 0 }
            }
            r.close()
        } catch (e: Throwable) { escucha = false; emitir(JSONObject().put("t", "error").put("texto", "Reconocimiento: ${e.message}")) }
    }
}
