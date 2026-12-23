package com.agmonp.crux

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager

/**
 * Keeps the phone working while [Work] runs, also when it is locked; all the work is there.
 * A "short service" gets three minutes, which is plenty for a climb, and needs no special permission.
 * A longer analysis goes on for as long as the app is open.
 */
class AnalysisService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_line).setContentTitle(getString(R.string.analyzing_title))
            .setContentText(getString(R.string.analyzing_note)).setContentIntent(open).setOngoing(true).build()
        // Not ServiceCompat: it drops types it does not know, and Android then kills the app.
        // Without the notice the analysis still runs, only not for long behind a locked screen.
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(1, note)
            if (awake == null) awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "crux:analysis").apply { acquire(LIMIT_MS) }
        } catch (e: RuntimeException) {
            Trail.mark("no background notice: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Three minutes are up. Android insists that the service ends here. */
    override fun onTimeout(startId: Int) {
        Trail.mark("background time is up")
        stopSelf()
    }

    override fun onDestroy() {
        awake?.let { if (it.isHeld) it.release() }
        awake = null
    }

    companion object {
        const val CHANNEL = "analysis"
        private const val LIMIT_MS = 180_000L
    }
}
