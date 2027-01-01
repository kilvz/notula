package id.notula.app.service

import id.notula.app.core.UiText
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import id.notula.app.MainActivity
import id.notula.app.R
import id.notula.app.core.AppCtx
import id.notula.app.stt.ModelManager
import id.notula.app.stt.QwenManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Unduhan model dijalankan sebagai foreground service bertipe dataSync,
 * sehingga tetap berjalan saat pengguna pindah aplikasi dan progresnya
 * terlihat di notification bar. Unduhan memakai HTTP Range agar bisa
 * dilanjutkan setelah terputus.
 */
class DownloadService : Service() {

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val NOTIF_ID = 73
        private const val ACTION_START = "id.notula.app.DOWNLOAD_START"
        private const val ACTION_CANCEL = "id.notula.app.DOWNLOAD_CANCEL"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_ID = "id"
        private const val KIND_WHISPER = "whisper"
        private const val KIND_QWEN = "qwen"

        fun startWhisper(context: Context, id: String) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_WHISPER)
                putExtra(EXTRA_ID, id)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
            else context.startService(i)
        }

        fun startQwen(context: Context) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_QWEN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
            else context.startService(i)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var kind = KIND_WHISPER
    private var modelId = ""
    private var generation = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            generation++
            if (kind == KIND_QWEN) QwenManager.cancel() else ModelManager.cancel()
            stopDownloadUi()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        kind = intent?.getStringExtra(EXTRA_KIND) ?: KIND_WHISPER
        modelId = intent?.getStringExtra(EXTRA_ID) ?: ""
        val myGeneration = ++generation
        val myStartId = startId
        val myKind = kind
        val myModelId = modelId

        startForegroundCompat(buildNotification(0f, UiText.preparingDownload, true))

        job = scope.launch {
            val ticker = launch {
                while (isActive) {
                    if (myGeneration != generation) break
                    val q = QwenManager.progress.value
                    val m = ModelManager.progress.value
                    val fraction = if (myKind == KIND_QWEN) q.fraction else m.fraction
                    val downloaded = if (myKind == KIND_QWEN) q.downloaded else m.downloaded
                    val total = if (myKind == KIND_QWEN) q.total else m.total
                    val current = if (myKind == KIND_QWEN) q.currentFile else ""
                    val label = if (current.isNotBlank()) current
                    else if (myKind == KIND_QWEN) "Qwen3-ASR" else myModelId
                    val text = if (total > 0)
                        "${downloaded / 1024 / 1024} / ${total / 1024 / 1024} MB · $label"
                    else label
                    updateNotification(fraction, text, false)
                    delay(700)
                }
            }

            val ok = runCatching {
                if (myKind == KIND_QWEN) QwenManager.downloadNow(this@DownloadService)
                else ModelManager.downloadNow(this@DownloadService, myModelId)
            }.getOrDefault(false)

            ticker.cancel()
            if (myGeneration != generation) return@launch
            if (ok) {
                updateNotification(1f, UiText.downloadDone, false, done = true)
            } else {
                val err = if (myKind == KIND_QWEN) QwenManager.progress.value.error
                else ModelManager.progress.value.error
                updateNotification(0f, err ?: UiText.downloadFailedTap, false, done = true)
            }
            // Work is finished; allow an immediate next download while the
            // terminal notification is briefly visible.
            job = null
            delay(if (ok) 1800 else 3000)
            if (myGeneration != generation) return@launch
            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelfResult(myStartId)
        }
        return START_REDELIVER_INTENT
    }

    /**
     * Android 15+ calls this when the data-sync foreground service exceeds its
     * time budget. Stop promptly, keep verified partial bytes for resume, and
     * clear foreground/notification state to avoid a fatal service exception.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val reason = UiText.downloadTimedOut
        generation++
        if (kind == KIND_QWEN) QwenManager.cancel(reason) else ModelManager.cancel(reason)
        stopDownloadUi(incrementGeneration = false)
    }

    private fun stopDownloadUi(incrementGeneration: Boolean = true) {
        if (incrementGeneration) generation++
        job?.cancel()
        job = null
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID) }
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
        }
    }

    private fun updateNotification(fraction: Float, text: String, indeterminate: Boolean, done: Boolean = false) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(fraction, text, indeterminate, done))
    }

    private fun buildNotification(
        fraction: Float,
        text: String,
        indeterminate: Boolean,
        done: Boolean = false
    ): Notification {
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancel = PendingIntent.getService(
            this, 2,
            Intent(this, DownloadService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_wave)
            .setContentTitle(if (done) UiText.downloadNotifTitle else UiText.downloadingModelTitle)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(!done)
            .setSilent(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (!done) {
            builder.addAction(0, UiText.cancel, cancel)
            if (indeterminate) builder.setProgress(0, 0, true)
            else builder.setProgress(1000, (fraction * 1000).toInt().coerceIn(0, 1000), false)
        } else {
            builder.setAutoCancel(true)
        }
        return builder.build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        UiText.downloadNotifTitle,
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = UiText.downloadChannelDesc
                        setShowBadge(false)
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        generation++
        if (job?.isActive == true) {
            if (kind == KIND_QWEN) QwenManager.cancel(UiText.downloadInterrupted)
            else ModelManager.cancel(UiText.downloadInterrupted)
            job?.cancel()
        }
        job = null
        scope.cancel()
        super.onDestroy()
    }
}
