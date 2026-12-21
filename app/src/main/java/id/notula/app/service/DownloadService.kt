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
        private const val NOTIF_DONE_ID = 74
        private const val ACTION_START = "id.notula.app.DOWNLOAD_START"
        private const val ACTION_CANCEL = "id.notula.app.DOWNLOAD_CANCEL"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_ID = "id"
        private const val EXTRA_MANUAL = "manual"
        private const val KIND_WHISPER = "whisper"
        private const val KIND_QWEN = "qwen"

        fun startWhisper(context: Context, id: String, manual: Boolean = false): Boolean {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_WHISPER)
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_MANUAL, manual)
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }.isSuccess
        }

        fun startQwen(context: Context): Boolean {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_QWEN)
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }.isSuccess
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    @Volatile private var job: Job? = null
    @Volatile private var active = false
    @Volatile private var lastNotif: Notification? = null
    @Volatile private var latestStartId = 0
    /** Naik setiap start/cancel/timeout; penyelesaian run lama tidak boleh menutup run baru. */
    @Volatile private var generation = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            // Batalkan job + unduhan HTTP-nya, lepas foreground, berhenti.
            val oldJob: Job?
            synchronized(stateLock) {
                generation++
                active = false
                oldJob = job
                job = null
            }
            oldJob?.cancel()
            ModelManager.cancel()
            QwenManager.cancel()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java)?.cancel(NOTIF_DONE_ID)
            stopSelf()
            return START_NOT_STICKY
        }
        val activeKind = intent?.getStringExtra(EXTRA_KIND) ?: KIND_WHISPER
        val activeModelId = intent?.getStringExtra(EXTRA_ID) ?: ""
        val manual = intent?.getBooleanExtra(EXTRA_MANUAL, false) ?: false
        if (activeKind == KIND_WHISPER && activeModelId.isBlank()) {
            synchronized(stateLock) { latestStartId = startId }
            startForegroundCompat(buildNotification(0f, UiText.preparingDownload, true))
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        synchronized(stateLock) {
            latestStartId = startId
            if (active) {
                // Tolak unduhan kedua dan beri tahu UI manajer yang diminta.
                if (activeKind == KIND_QWEN) QwenManager.rejectBusy()
                else ModelManager.rejectBusy(activeModelId)
                startForegroundCompat(
                    lastNotif ?: buildNotification(0f, UiText.preparingDownload, true)
                )
                return START_NOT_STICKY
            }
            val initial = buildNotification(0f, UiText.preparingDownload, true)
            if (!startForegroundCompat(initial)) {
                // Gagal jadi foreground (mis. dibatasi latar belakang): jangan
                // hidup sebagai service latar yang akan dibunuh sistem.
                stopSelf(startId)
                return START_NOT_STICKY
            }
            lastNotif = initial
            active = true
            generation++
            val gen = generation
            job = scope.launch {
                val ticker = launch {
                    while (isActive && generation == gen) {
                        val q = QwenManager.progress.value
                        val m = ModelManager.progress.value
                        // Jangan tampilkan 100% milik unduhan sebelumnya
                        // sebelum downloadNow() mereset progres run baru.
                        val running: Boolean
                        val fraction: Float
                        val downloaded: Long
                        val total: Long
                        val current: String
                        if (activeKind == KIND_QWEN) {
                            running = q.active
                            fraction = if (running) q.fraction else 0f
                            downloaded = if (running) q.downloaded else 0L
                            total = if (running) q.total else 0L
                            current = if (running) q.currentFile else ""
                        } else {
                            running = m.active
                            fraction = if (running) m.fraction else 0f
                            downloaded = if (running) m.downloaded else 0L
                            total = if (running) m.total else 0L
                            current = ""
                        }
                        val label = if (current.isNotBlank()) current
                        else if (activeKind == KIND_QWEN) "Qwen3-ASR" else activeModelId
                        val text = if (total > 0)
                            "${downloaded / 1024 / 1024} / ${total / 1024 / 1024} MB · $label"
                        else label
                        updateNotification(fraction, text, !running)
                        delay(700)
                    }
                }

                val ok = runCatching {
                    if (activeKind == KIND_QWEN) QwenManager.downloadNow(this@DownloadService)
                    else ModelManager.downloadNow(this@DownloadService, activeModelId, manual = manual)
                }.getOrDefault(false)

                ticker.cancel()
                if (!isActive) return@launch // dibatalkan: ACTION_CANCEL sudah membersihkan
                synchronized(stateLock) {
                    if (gen != generation) return@launch
                    active = false
                    if (ok) {
                        postDoneNotification(1f, UiText.downloadDone)
                    } else {
                        val err = if (activeKind == KIND_QWEN) QwenManager.progress.value.error
                        else ModelManager.progress.value.error
                        postDoneNotification(0f, err ?: UiText.downloadFailedTap)
                    }
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf(latestStartId)
                }
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Batas waktu FGS dataSync (Android 15+, 6 jam/24 jam): sistem memanggil
     * ini sebelum membunuh proses.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val oldJob: Job?
        synchronized(stateLock) {
            generation++
            active = false
            oldJob = job
            job = null
        }
        oldJob?.cancel()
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
        val n = buildNotification(fraction, text, indeterminate, done)
        lastNotif = n
        runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n) }
    }

    private fun postDoneNotification(fraction: Float, text: String) {
        val n = buildNotification(fraction, text, false, done = true)
        runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIF_DONE_ID, n) }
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
        val wasActive: Boolean
        val oldJob: Job?
        synchronized(stateLock) {
            generation++
            wasActive = active
            active = false
            oldJob = job
            job = null
        }
        if (wasActive && oldJob?.isActive == true) {
            ModelManager.cancel()
            QwenManager.cancel()
        }
        oldJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
