package ar.apuntador.oido

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Process
import android.os.SystemClock.elapsedRealtime
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

/**
 * Voz rioplatense incluida en la app (Piper "Daniela"), sin internet.
 * Fabricar una frase puede tardar varios segundos según el teléfono: se preparan de antemano
 * y quedan guardadas, así durante la grabación solo hay que reproducirlas.
 */
class VozArgentina(private val ctx: Context, private val avisar: () -> Unit) {
    companion object { const val ID = "punterox-ar"; private const val HZ = 22050 }
    private val dir = File(ctx.filesDir, "voz-ar").also { it.mkdirs() }
    private val candado = Object()
    private var cola = ArrayDeque<String>()
    private var pedidas = emptyList<String>()
    private var hilo: Thread? = null
    @Volatile private var error = ""
    @Volatile private var segundos = 0.0 // cuánto tarda en promedio una frase en este teléfono
    private val fallidas = HashSet<String>()

    private fun limpio(t: String) = Dictador.limpiar(t).replace(Regex("\\s+"), " ")
    private fun archivo(limpio: String) = File(dir, MessageDigest.getInstance("SHA-1").digest(limpio.toByteArray()).joinToString("") { "%02x".format(it) } + ".pcm")
    fun lista(t: String) = archivo(limpio(t)).exists()
    fun fallo(t: String) = error.isNotEmpty() || synchronized(candado) { limpio(t) in fallidas }

    fun preparar(textos: List<String>) = synchronized(candado) {
        pedidas = textos.map(::limpio).filter { it.isNotBlank() }.distinct()
        cola = ArrayDeque(pedidas.filter { !archivo(it).exists() && it !in fallidas }); despertar()
    }
    fun urgente(t: String) = synchronized(candado) {
        val l = limpio(t); if (archivo(l).exists() || l in fallidas) return@synchronized
        cola.remove(l); cola.addFirst(l); despertar()
    }
    private fun despertar() { if (cola.isEmpty() || error.isNotEmpty()) return; if (hilo == null) hilo = Thread({ trabajar() }, "voz-ar").also { it.start() } else candado.notifyAll() }

    fun estado(): JSONObject = synchronized(candado) { pedidas }.let { p ->
        JSONObject().put("total", p.size).put("listas", p.count { archivo(it).exists() }).put("segundos", segundos).put("error", error)
    }

    private fun copiarDatos(): String { // el motor necesita estos datos como archivos sueltos
        val destino = File(ctx.filesDir, "espeak-ng-data"); val marca = File(destino, ".listo")
        if (!marca.exists()) {
            fun copiar(r: String, d: File) {
                val hijos = ctx.assets.list(r).orEmpty()
                if (hijos.isEmpty()) ctx.assets.open(r).use { i -> d.outputStream().use { i.copyTo(it) } } else { d.mkdirs(); hijos.forEach { copiar("$r/$it", File(d, it)) } }
            }
            copiar("voz-ar/espeak-ng-data", destino); marca.createNewFile()
        }
        return destino.path
    }

    private fun trabajar() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        var tts: OfflineTts? = null; var n = 0; var total = 0.0
        try {
            while (true) {
                val t = synchronized(candado) {
                    if (cola.isEmpty()) candado.wait(45_000)
                    if (cola.isEmpty()) { hilo = null; null } else cola.removeFirst()
                } ?: return // libera la memoria cuando no queda nada por preparar
                if (archivo(t).exists()) continue
                if (tts == null) tts = OfflineTts(ctx.assets, OfflineTtsConfig(model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(model = "voz-ar/modelo.onnx", tokens = "voz-ar/tokens.txt", dataDir = copiarDatos()),
                    numThreads = if (Runtime.getRuntime().availableProcessors() >= 8) 4 else 2)))
                val t0 = elapsedRealtime(); val m = tts.generate(t, 0, 1f).samples
                val pico = m.maxOfOrNull { abs(it) } ?: 0f
                if (m.size < HZ / 5 || pico < 0.01f) { synchronized(candado) { fallidas.add(t) }; avisar(); continue }
                val a = m.indexOfFirst { abs(it) > 0.01f }.let { maxOf(0, it - HZ / 40) }; val b = m.indexOfLast { abs(it) > 0.01f }.let { minOf(m.size, it + HZ / 12) }
                val g = minOf(0.85f / pico, 3f); val bb = ByteBuffer.allocate((b - a) * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in a until b) bb.putShort((m[i] * g * 32767).toInt().coerceIn(-32768, 32767).toShort())
                val tmp = File(dir, "tmp"); tmp.writeBytes(bb.array()); tmp.renameTo(archivo(t))
                val s = (elapsedRealtime() - t0) / 1000.0; n++; total += s; segundos = total / n
                android.util.Log.i("Punterox", "voz argentina: ${"%.1f".format(s)} s para ${"%.1f".format((b - a) / HZ.toDouble())} s de audio")
                dir.listFiles()?.takeIf { it.size > 600 }?.sortedBy { it.lastModified() }?.take(200)?.forEach { it.delete() }
                avisar()
            }
        } catch (e: Throwable) {
            android.util.Log.e("Punterox", "voz argentina", e)
            synchronized(candado) { error = e.message ?: e.javaClass.simpleName; hilo = null }; avisar()
        } finally { tts?.release() }
    }

    /** Pista lista para sonar, o null si la frase todavía no está preparada. La velocidad y el tono se aplican al reproducir. */
    fun pista(t: String, vel: Float, tono: Float, vol: Float): Pair<AudioTrack, Long>? {
        val f = archivo(limpio(t)); if (!f.exists()) return null
        val d = f.readBytes(); f.setLastModified(System.currentTimeMillis())
        val p = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(HZ).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(d.size).build()
        p.write(d, 0, d.size); p.setVolume(vol)
        val v = try { if (vel != 1f || tono != 1f) p.playbackParams = PlaybackParams().setSpeed(vel).setPitch(tono); vel } catch (_: Exception) { 1f }
        return p to (d.size / 2 * 1000L / HZ / v).toLong()
    }
}
