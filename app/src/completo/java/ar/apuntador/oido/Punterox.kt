package ar.apuntador.oido

import android.accessibilityservice.AccessibilityService
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Servicio de accesibilidad. No lee la pantalla (no pide eventos ni contenido de ventanas):
 * existe para poder oír las órdenes mientras la cámara graba y para mostrar la burbuja encima.
 */
class Punterox : AccessibilityService() {
    private var mia: Burbuja? = null
    override fun onServiceConnected() {
        Dictador.iniciar(this); mia = Burbuja(this, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY); Dictador.burbuja = mia
        if (Dictador.activo) mia?.mostrar()
    }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { Dictador.apagar(); mia?.cerrar(); if (Dictador.burbuja === mia) Dictador.burbuja = null; super.onDestroy() }
}
