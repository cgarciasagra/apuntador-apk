package ar.apuntador.oido

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build

/** Mantiene a Punterox vivo en segundo plano, con el aviso que Android exige. */
class Vivo : Service() {
    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "cerrar") { Dictador.apagar(); stopSelf(); return START_NOT_STICKY }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("activo", "Punterox activo", NotificationManager.IMPORTANCE_LOW))
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cerrar = PendingIntent.getService(this, 1, Intent(this, Vivo::class.java).setAction("cerrar"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "activo").setSmallIcon(R.drawable.icono).setContentTitle("Punterox está activo").setContentText(if (Dictador.enPantalla) "Sigue tu lectura en pantalla." else "Di «Punterox, comenzar» para que te dicte.")
            .setContentIntent(abrir).setOngoing(true).addAction(Notification.Action.Builder(null, "Cerrar", cerrar).build()).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, n)
        if (!Dictador.activo) stopSelf()
        return START_NOT_STICKY
    }
}
