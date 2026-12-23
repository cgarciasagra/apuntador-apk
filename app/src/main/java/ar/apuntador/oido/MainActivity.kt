package ar.apuntador.oido

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Editor del guion y ajustes. El dictado vive en Dictador, fuera de esta pantalla. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var elegir: ValueCallback<Array<Uri>>? = null
    private val depurar get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val cambio: () -> Unit = { emitir(JSONObject().put("t", "estado")) }

    private fun emitir(o: JSONObject) = runOnUiThread { web.evaluateJavascript("window.nativoEvento&&nativoEvento($o)", null) }
    private fun tiene(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
    private fun abrir(vararg i: Intent): Boolean { for (x in i) try { startActivity(x); return true } catch (_: Exception) {}; return false }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        WebView.setWebContentsDebuggingEnabled(depurar)
        Dictador.iniciar(this)
        web = WebView(this); setContentView(web)
        val archivos = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.setBackgroundColor(Color.BLACK)
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false; textZoom = 100; allowFileAccess = false; allowContentAccess = false }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) = archivos.shouldInterceptRequest(r.url)
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != "appassets.androidplatform.net"
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                elegir?.onReceiveValue(null); elegir = cb
                return try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 7); true } catch (e: Exception) { elegir = null; false }
            }
        }
        web.addJavascriptInterface(Puente(), "Nativo")
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        Dictador.oyentes.add(cambio)
        if (s == null) tomar(intent)
    }

    /** Guion que llega con «Compartir» o «Abrir con» desde WhatsApp, Archivos, Notas, etc. */
    @Volatile private var recibido: String? = null
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); tomar(i) }
    private fun tomar(i: Intent?) {
        if (i == null || i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_VIEW) return
        @Suppress("DEPRECATION") val uri = if (i.action == Intent.ACTION_VIEW) i.data else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        val suelto = i.getStringExtra(Intent.EXTRA_TEXT)
        if (uri != null && uri.scheme != "content") return
        Thread {
            val t = try {
                if (uri == null) suelto else contentResolver.openInputStream(uri)?.use { e ->
                    val b = ByteArray(400_000); var n = 0
                    while (n < b.size) { val x = e.read(b, n, b.size - n); if (x < 0) break; n += x }
                    // UTF-8 y, si no lo es, la codificación del Bloc de notas viejo
                    try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b, 0, n)).toString() } catch (_: java.nio.charset.CharacterCodingException) {
                        if (n > 1 && b[0] == (-1).toByte() && b[1] == (-2).toByte()) String(b, 0, n, Charsets.UTF_16) else String(b, 0, n, charset("windows-1252")) }
                }
            } catch (e: Exception) { emitir(JSONObject().put("t", "aviso").put("texto", "No se pudo leer ese archivo.")); null }
            if (!t.isNullOrBlank()) { recibido = t; cambio() }
        }.start()
    }

    /** Versión completa: servicio de accesibilidad encendido. Versión simple: permiso para mostrarse sobre otras apps. */
    private fun accesible() = if (BuildConfig.COMPLETO) Dictador.burbuja != null else Settings.canDrawOverlays(this)
    private fun accesibleEnAjustes() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().contains(packageName + "/")

    inner class Puente {
        @JavascriptInterface fun estado(): String = JSONObject().put("completo", BuildConfig.COMPLETO).put("mic", tiene(RECORD_AUDIO)).put("accesible", accesible()).put("enAjustes", accesibleEnAjustes())
            .put("voces", Dictador.voz.voces().size + 1).put("vozAr", Dictador.voz.argentina.estado()).put("recibido", recibido != null).put("auricular", Dictador.auricular()).put("modelo", Dictador.modeloListo).put("android", Build.VERSION.SDK_INT)
            .put("activo", Dictador.activo).put("texto", Dictador.texto()).put("progreso", Dictador.progreso()).toString()
        /** Devuelve el guion compartido desde otra app y lo olvida. */
        @JavascriptInterface fun recibir(): String = (recibido ?: "").also { recibido = null }
        @JavascriptInterface fun preparar(textos: String) { val a = JSONArray(textos); Dictador.voz.argentina.preparar(List(a.length()) { a.getString(it) }) }
        @JavascriptInterface fun voces(): String = JSONArray(listOf(JSONObject().put("name", "Argentina, Daniela").put("lang", "es-AR").put("voiceURI", VozArgentina.ID).put("localService", true).put("calidad", 0)) + Dictador.voz.voces().map {
            JSONObject().put("name", it.locale.getDisplayCountry(Locale("es")).ifBlank { "Español" }).put("lang", it.locale.toLanguageTag())
                .put("voiceURI", it.name).put("localService", !it.isNetworkConnectionRequired).put("calidad", it.quality)
        }).toString()
        @JavascriptInterface fun hablar(id: String, texto: String, vel: Float, tono: Float, vol: Float, voz: String) = runOnUiThread {
            if (!Dictador.activo) Dictador.voz.hablar(texto, voz, vel, tono, vol, 90_000) { ok -> emitir(JSONObject().put("t", "voz").put("id", id).put("ok", ok)) }
        }
        @JavascriptInterface fun callar() = runOnUiThread { if (!Dictador.activo) Dictador.voz.callar() }
        @JavascriptInterface fun armar(datos: String) = runOnUiThread {
            if (!BuildConfig.COMPLETO && Dictador.burbuja == null) Dictador.burbuja = Burbuja(applicationContext, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            Dictador.armar(JSONObject(datos))
        }
        @JavascriptInterface fun apagar() = runOnUiThread { Dictador.apagar() }
        @JavascriptInterface fun orden(cual: String) = runOnUiThread { when (cual) { "comenzar" -> Dictador.comenzar(); "nuevo" -> Dictador.vaDeNuevo(); "pausar" -> Dictador.pausar() } }
        @JavascriptInterface fun pedirMic() = runOnUiThread {
            val f = listOfNotNull(RECORD_AUDIO, POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 }, WRITE_EXTERNAL_STORAGE.takeIf { Build.VERSION.SDK_INT < 29 }).filter { !tiene(it) }
            if (f.isNotEmpty()) { pidio = System.currentTimeMillis(); requestPermissions(f.toTypedArray(), 5) }
        }
        @JavascriptInterface fun ajustesAccesibilidad() = runOnUiThread {
            if (!BuildConfig.COMPLETO) { abrir(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)); return@runOnUiThread }
            val c = ComponentName(packageName, "ar.apuntador.oido.Punterox").flattenToString()
            abrir(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, c), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); Unit
        }
        @JavascriptInterface fun fichaApp() = runOnUiThread { abrir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); Unit }
        @JavascriptInterface fun ajustesVoz() = runOnUiThread {
            abrir(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(Voz.GOOGLE), Intent("com.android.settings.TTS_SETTINGS"), Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${Voz.GOOGLE}"))); Unit
        }
        @JavascriptInterface fun abrirCamara() = runOnUiThread { abrir(Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA), Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); Unit }
        @JavascriptInterface fun inyectar(b64: String) { // solo en la versión de prueba
            if (!depurar) return
            val d = java.nio.ByteBuffer.wrap(Base64.decode(b64, Base64.DEFAULT)).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            Dictador.mic.mudo = true; Dictador.mic.ficticio = ShortArray(d.remaining()).also { d.get(it) }
        }
        @JavascriptInterface fun guardar(nombre: String, b64: String): Boolean = try {
            val d = Base64.decode(b64, Base64.DEFAULT)
            if (Build.VERSION.SDK_INT >= 29) {
                val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, nombre) })!!
                contentResolver.openOutputStream(u)!!.use { it.write(d) }
            } else @Suppress("DEPRECATION") File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).also { it.mkdirs() }, nombre).writeBytes(d)
            true
        } catch (e: Exception) { false }
    }

    private var pidio = 0L
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        // Si Android ya no muestra el pedido (se rechazó dos veces), abrir la ficha de la app
        if (!tiene(RECORD_AUDIO) && System.currentTimeMillis() - pidio < 500) abrir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        cambio()
    }
    override fun onActivityResult(c: Int, r: Int, d: Intent?) { if (c == 7) { elegir?.onReceiveValue(if (r == RESULT_OK && d?.data != null) arrayOf(d.data!!) else null); elegir = null } }
    @Deprecated("") override fun onBackPressed() { moveTaskToBack(true) }
    override fun onResume() { super.onResume(); if (!Dictador.activo && Dictador.voz.voces().isEmpty()) Dictador.voz.iniciar(); cambio() }
    override fun onDestroy() { Dictador.oyentes.remove(cambio); web.destroy(); super.onDestroy() }
}
