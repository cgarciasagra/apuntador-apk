package ar.apuntador.oido

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ar.apuntador.oido.Dictador.Fase
import kotlin.math.abs

/** Botonera flotante encima de la cámara. */
class Burbuja(private val ctx: Context, private val tipo: Int) {
    private var burbuja: LinearLayout? = null
    private lateinit var principal: TextView; private lateinit var estado: TextView; private lateinit var extra: LinearLayout; private lateinit var pausa: TextView
    private val pinta: () -> Unit = { pintar() }

    init { Dictador.oyentes.add(pinta) }
    private val cartel = Cartel(ctx, tipo)
    fun seguir() = cartel.seguir()
    fun lugar() = if (cartel.visible) cartel.lugar() else ""
    fun cerrar() { Dictador.oyentes.remove(pinta); ocultar() }

    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).toInt()
    private fun fondo(c: Int, borde: Int, r: Int) = GradientDrawable().apply { setColor(c); setStroke(dp(2), borde); cornerRadius = dp(r).toFloat() }
    private fun boton(t: String, alTocar: () -> Unit) = TextView(ctx).apply {
        text = t; setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48); setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { alTocar() }
    }

    fun mostrar() {
        if (Dictador.enPantalla) { quitar(); cartel.mostrar(); return }
        cartel.ocultar()
        if (burbuja != null) return pintar()
        val p = WindowManager.LayoutParams(-2, -2, tipo, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(90) }
        val caja = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(6)) }
        val fila = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        principal = boton("") { if (!Dictador.vaDeNuevo()) Dictador.comenzar() }.apply { textSize = 17f; typeface = Typeface.DEFAULT_BOLD }
        extra = LinearLayout(ctx).apply { visibility = View.GONE }
        fila.addView(principal); fila.addView(boton("Más") { extra.visibility = if (extra.visibility == View.GONE) View.VISIBLE else View.GONE })
        estado = TextView(ctx).apply { textSize = 13f; setPadding(dp(12), 0, dp(12), dp(2)); maxWidth = dp(240) }
        extra.addView(boton("Anterior") { Dictador.mover(-1) }); pausa = boton("Pausar") { Dictador.alternar() }; extra.addView(pausa)
        extra.addView(boton("Siguiente") { Dictador.mover(1) }); extra.addView(boton("Cerrar") { Dictador.apagar() })
        caja.addView(fila); caja.addView(estado); caja.addView(extra)
        arrastrar(caja, listOf(principal, estado), p)
        ctx.getSystemService(WindowManager::class.java).addView(caja, p); burbuja = caja; pintar()
    }
    fun ocultar() { cartel.ocultar(); quitar() }
    private fun quitar() { burbuja?.let { try { ctx.getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }; burbuja = null }

    @SuppressLint("ClickableViewAccessibility")
    private fun arrastrar(caja: View, zonas: List<View>, p: WindowManager.LayoutParams) = zonas.forEach { z ->
        var x0 = 0f; var y0 = 0f; var px = 0; var py = 0; var movio = false
        z.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; px = p.x; py = p.y; movio = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - x0) + abs(e.rawY - y0) > dp(10)) movio = true
                    if (movio) { p.x = px + (e.rawX - x0).toInt(); p.y = maxOf(0, py + (e.rawY - y0).toInt()); ctx.getSystemService(WindowManager::class.java).updateViewLayout(caja, p) }
                }
                MotionEvent.ACTION_UP -> if (!movio) v.performClick()
            }
            true
        }
    }

    private fun pintar() {
        if (cartel.visible) return cartel.pintar()
        val b = burbuja ?: return; val f = Dictador.fase
        val c = Color.parseColor(when (f) { Fase.DICTANDO, Fase.CUENTA -> "#F0A93B"; Fase.TURNO -> "#6CC4E8"; Fase.REGRABAR -> "#FF7A66"; Fase.TERMINADO -> "#86B8A0"; else -> "#94A1B1" })
        b.background = fondo(Color.argb(215, 0, 0, 0), c, 14)
        principal.text = if (f == Fase.ESPERANDO) "Comenzar" else "Va de nuevo"
        val sordo = Dictador.mic.silenciado
        estado.setTextColor(if (sordo) Color.parseColor("#FF7A66") else c)
        estado.text = (if (f == Fase.ESPERANDO) "" else "${Dictador.currentIndex + 1} de ${Dictador.lineas.size}: ") + (if (sordo && f != Fase.DICTANDO) "la cámara no me deja oír, toca el botón" else Dictador.texto())
        pausa.text = if (Dictador.enMarcha) "Pausar" else "Seguir"
    }
}
