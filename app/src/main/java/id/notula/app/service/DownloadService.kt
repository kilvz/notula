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
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }
        }

        fun startQwen(context: Context) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_QWEN)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            // Batalkan job + unduhan HTTP-nya, lepas foreground, berhenti.
            job?.cancel()
            job = null
            ModelManager.cancel()
            QwenManager.cancel()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // Guard DULU: unduhan kedua tidak boleh menimpa kind/modelId yang
        // sedang berjalan. startForeground tetap wajib dipanggil karena
        // intent ini datang lewat startForegroundService().
        if (job?.isActive == true) {
            startForegroundCompat(buildNotification(0f, UiText.preparingDownload, true))
            return START_REDELIVER_INTENT
        }
        val activeKind = intent?.getStringExtra(EXTRA_KIND) ?: KIND_WHISPER
        val activeModelId = intent?.getStringExtra(EXTRA_ID) ?: ""

        if (!startForegroundCompat(buildNotification(0f, UiText.preparingDownload, true))) {
            // Gagal jadi foreground (mis. dibatasi latar belakang): jangan
            // hidup sebagai service latar yang akan dibunuh sistem.
            stopSelf()
            return START_NOT_STICKY
        }

        job = scope.launch {
            val ticker = launch {
                while (isActive) {
                    val q = QwenManager.progress.value
                    val m = ModelManager.progress.value
                    val fraction = if (activeKind == KIND_QWEN) q.fraction else m.fraction
                    val downloaded = if (activeKind == KIND_QWEN) q.downloaded else m.downloaded
                    val total = if (activeKind == KIND_QWEN) q.total else m.total
                    val current = if (activeKind == KIND_QWEN) q.currentFile else ""
                    val label = if (current.isNotBlank()) current
                    else if (activeKind == KIND_QWEN) "Qwen3-ASR" else activeModelId
                    val text = if (total > 0)
                        "${downloaded / 1024 / 1024} / ${total / 1024 / 1024} MB · $label"
                    else label
                    updateNotification(fraction, text, false)
                    delay(700)
                }
            }

            val ok = runCatching {
                if (activeKind == KIND_QWEN) QwenManager.downloadNow(this@DownloadService)
                else ModelManager.downloadNow(this@DownloadService, activeModelId)
            }.getOrDefault(false)

            ticker.cancel()
            if (!isActive) return@launch // dibatalkan: ACTION_CANCEL sudah membersihkan
            if (ok) {
                updateNotification(1f, UiText.downloadDone, false, done = true)
                delay(1800)
            } else {
                val err = if (activeKind == KIND_QWEN) QwenManager.progress.value.error
                else ModelManager.progress.value.error
                updateNotification(0f, err ?: UiText.downloadFailedTap, false, done = true)
                delay(3000)
            }
            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_REDELIVER_INTENT
    }

    /**
     * Batas waktu FGS dataSync (Android 15+, 6 jam/24 jam): sistem memanggil
     * ini sebelum membunuh proses.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
        job = null
        ModelManager.cancel()
        QwenManager.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        return runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
        }.isSuccess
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
        scope.cancel()
        super.onDestroy()
    }
}
