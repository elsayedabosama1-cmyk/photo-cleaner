package org.photocleaner.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the scan is doing right now. One process, so the screens and the service share it. */
data class ScanUi(
    val kind: String = "",
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val finishedAt: Long = 0,
    val failed: Boolean = false
)

object ScanBus {
    private val _state = MutableStateFlow(ScanUi())
    val state: StateFlow<ScanUi> = _state.asStateFlow()

    fun set(s: ScanUi) {
        _state.value = s
    }

    fun progress(kind: String, done: Int, total: Int) {
        _state.value = _state.value.copy(kind = kind, running = true, done = done, total = total)
    }
}

/**
 * The scan runs here, not in the screen.
 *
 * A scan of a real library takes minutes. A coroutine tied to the composition is cancelled the
 * moment the user turns the phone or leaves the screen, and the app then shows a half-scanned
 * library as if it were the final answer. A foreground service keeps it alive while the user does
 * something else, and the progress it writes to the database is what the next launch reads.
 */
class ScanService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val kind = intent?.getStringExtra(EXTRA_KIND) ?: KIND_IMAGES
        startForeground(NOTIF_ID, notification(kind, 0, 0))
        ScanBus.set(ScanUi(kind = kind, running = true))
        scope.launch {
            var failed = false
            try {
                val dao = AppDb.of(applicationContext).dao()
                val progress: (Int, Int) -> Unit = { d, t ->
                    ScanBus.progress(kind, d, t)
                    notify(kind, d, t)
                }
                if (kind == KIND_VIDEOS) {
                    VideoScanner.scanVideos(applicationContext, dao, progress)
                } else {
                    MediaScanner.scanImages(applicationContext, dao, progress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            } finally {
                ScanBus.set(
                    ScanUi(kind = kind, running = false, finishedAt = System.currentTimeMillis(), failed = failed)
                )
                try {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } catch (e: Exception) {
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job.cancel()
        super.onDestroy()
    }

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "فحص المكتبة", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(kind: String, done: Int, total: Int) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_launcher)
        .setContentTitle(if (kind == KIND_VIDEOS) "بفحص الفيديو" else "بفحص الصور")
        .setContentText(if (total <= 0) "بجهّز القائمة" else "$done من $total")
        .setProgress(100, if (total <= 0) 0 else (done * 100 / total), total <= 0)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private fun notify(kind: String, done: Int, total: Int) {
        if (done % 25 != 0 && done != total) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.notify(NOTIF_ID, notification(kind, done, total))
        } catch (e: Exception) {
        }
    }

    companion object {
        const val KIND_IMAGES = "image"
        const val KIND_VIDEOS = "video"
        private const val EXTRA_KIND = "kind"
        private const val CHANNEL = "scan"
        private const val NOTIF_ID = 41

        /** Starts the scan. Called from a tap, so the app is in the foreground and allowed to. */
        fun start(ctx: Context, kind: String) {
            val i = Intent(ctx, ScanService::class.java).putExtra(EXTRA_KIND, kind)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                ScanBus.set(ScanUi(kind = kind, running = false, failed = true, finishedAt = System.currentTimeMillis()))
            }
        }
    }
}
