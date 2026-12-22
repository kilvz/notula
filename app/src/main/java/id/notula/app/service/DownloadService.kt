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
import id.notula.app.stt.DenoiseModel
import id.notula.app.stt.ModelManager
import id.notula.app.stt.QwenManager
import id.notula.app.stt.SpeakerModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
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
        private const val KIND_DENOISE = "denoise"
        private const val KIND_SPEAKER = "speaker"
        private const val TAG = "DownloadService"
        /** Semua job unduhan yang belum benar-benar selesai (termasuk yang
         *  dibatalkan) agar job baru menunggu semuanya melepas SessionGuard/file. */
        private val activeJobs = LinkedHashSet<Job>()
        /** Kunci statis: activeJobs dibagi antar-instance service. */
        private val jobsLock = Any()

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

        fun startDenoise(context: Context, modelId: String): Boolean {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_DENOISE)
                putExtra(EXTRA_ID, modelId)
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }.isSuccess
        }

        fun startSpeaker(context: Context): Boolean {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_KIND, KIND_SPEAKER)
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }.isSuccess
        }

        private fun isKnownKind(kind: String?): Boolean =
            kind == KIND_WHISPER || kind == KIND_QWEN ||
                kind == KIND_DENOISE || kind == KIND_SPEAKER
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    @Volatile private var job: Job? = null
    @Volatile private var active = false
    @Volatile private var activeKind: String? = null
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
            var oldJob: Job? = null
            var cancelKind: String? = null
            synchronized(stateLock) {
                generation++
                active = false
                cancelKind = activeKind
                activeKind = null
                oldJob = job
                job = null
            }
            oldJob?.cancel()
            when (cancelKind) {
                KIND_QWEN -> QwenManager.cancel()
                KIND_WHISPER -> ModelManager.cancel()
                KIND_DENOISE -> DenoiseModel.cancel()
                KIND_SPEAKER -> SpeakerModel.cancel()
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java)?.cancel(NOTIF_DONE_ID)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val reqKind = intent?.getStringExtra(EXTRA_KIND)
        val reqAction = intent?.action
        if (reqAction != ACTION_START || !isKnownKind(reqKind)) {
            // Intent tak dikenal tidak boleh mematikan unduhan yang sedang aktif.
            val wasActive = synchronized(stateLock) { latestStartId = startId; active }
            if (wasActive) {
                // Setiap startForegroundService() tetap wajib memenuhi kontrak FGS.
                startForegroundCompat(
                    lastNotif ?: buildNotification(0f, UiText.preparingDownload, true)
                )
                when (reqKind) {
                    KIND_QWEN -> QwenManager.notifyBusy()
                    KIND_WHISPER -> ModelManager.notifyBusy()
                    KIND_DENOISE -> DenoiseModel.notifyBusy()
                    KIND_SPEAKER -> SpeakerModel.notifyBusy()
                }
            } else {
                val n = buildNotification(0f, UiText.preparingDownload, true)
                if (startForegroundCompat(n)) {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                }
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        val activeModelId = intent.getStringExtra(EXTRA_ID)?.trim().orEmpty()
        val manual = intent.getBooleanExtra(EXTRA_MANUAL, false)
        if (reqKind == KIND_WHISPER && activeModelId.isBlank()) {
            val wasActive = synchronized(stateLock) { latestStartId = startId; active }
            if (wasActive) {
                // ID kosong bukan tombol mati untuk unduhan yang sedang berjalan.
                startForegroundCompat(
                    lastNotif ?: buildNotification(0f, UiText.preparingDownload, true)
                )
                ModelManager.notifyBusy()
                return START_NOT_STICKY
            }
            val n = buildNotification(0f, UiText.preparingDownload, true)
            if (startForegroundCompat(n)) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val initial = buildNotification(0f, UiText.preparingDownload, true)
        var rejected = false
        var busyNotif: Notification? = null
        var gen = 0L
        var kind = reqKind
        synchronized(stateLock) {
            latestStartId = startId
            if (active) {
                rejected = true
                busyNotif = lastNotif ?: initial
            } else {
                active = true
                activeKind = reqKind
                generation++
                gen = generation
            }
        }
        if (rejected) {
            // Tolak unduhan kedua dan beri tahu UI manajer yang diminta.
            when (reqKind) {
                KIND_QWEN -> QwenManager.notifyBusy()
                KIND_WHISPER -> ModelManager.notifyBusy()
                KIND_DENOISE -> DenoiseModel.notifyBusy()
                KIND_SPEAKER -> SpeakerModel.notifyBusy()
            }
            startForegroundCompat(busyNotif ?: initial)
            return START_NOT_STICKY
        }
        if (!startForegroundCompat(initial)) {
            // Gagal jadi foreground (mis. dibatasi latar belakang): jangan
            // hidup sebagai service latar; laporkan ke manajer model.
            synchronized(stateLock) {
                if (generation == gen) {
                    active = false
                    activeKind = null
                }
            }
            when (kind) {
                KIND_QWEN -> QwenManager.reportStartFailure()
                KIND_WHISPER -> ModelManager.reportStartFailure(activeModelId)
                KIND_DENOISE -> DenoiseModel.reportStartFailure(activeModelId)
                KIND_SPEAKER -> SpeakerModel.reportStartFailure()
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        synchronized(stateLock) { lastNotif = initial }
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIF_DONE_ID) }
        val priorJobs = synchronized(jobsLock) { activeJobs.toList() }
        val started = scope.launch(start = CoroutineStart.LAZY) {
            val self = kotlinx.coroutines.currentCoroutineContext()[Job]
            try {
                // Tunggu SEMUA job lama (termasuk yang baru dibatalkan) selesai
                // melepas SessionGuard/file sebelum mulai unduhan baru.
                for (prev in priorJobs) {
                    if (prev === self) continue
                    try {
                        prev.join()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {}
                }
                val ticker = launch {
                    while (isActive) {
                        val still = synchronized(stateLock) {
                            active && generation == gen
                        }
                        if (!still) break
                        val running: Boolean
                        val fraction: Float
                        val downloaded: Long
                        val total: Long
                        var current: String
                        var extracting = false
                        when (kind) {
                            KIND_QWEN -> {
                                val q = QwenManager.progress.value
                                running = q.active
                                fraction = if (running) q.fraction else 0f
                                downloaded = if (running) q.downloaded else 0L
                                total = if (running) q.total else 0L
                                current = if (running) q.currentFile else ""
                            }
                            KIND_DENOISE -> {
                                val d = DenoiseModel.progress.value
                                running = d.active
                                fraction = if (running) d.fraction else 0f
                                downloaded = if (running) d.downloaded else 0L
                                total = if (running) d.total else 0L
                                current = ""
                                extracting = d.extracting
                            }
                            KIND_SPEAKER -> {
                                val sp = SpeakerModel.progress.value
                                running = sp.active
                                fraction = if (running) sp.fraction else 0f
                                downloaded = if (running) sp.downloaded else 0L
                                total = if (running) sp.total else 0L
                                current = ""
                            }
                            else -> {
                                val m = ModelManager.progress.value
                                running = m.active
                                fraction = if (running) m.fraction else 0f
                                downloaded = if (running) m.downloaded else 0L
                                total = if (running) m.total else 0L
                                current = ""
                            }
                        }
                        val label = if (current.isNotBlank()) current
                        else when (kind) {
                            KIND_QWEN -> "Qwen3-ASR"
                            KIND_DENOISE -> runCatching {
                                DenoiseModel.spec(activeModelId).label
                            }.getOrDefault(activeModelId)
                            KIND_SPEAKER -> UiText.speakerEmbedding
                            else -> activeModelId
                        }
                        val text = when {
                            extracting -> "${UiText.extractingModel} · $label"
                            total > 0 -> String.format(
                                java.util.Locale.US, "%.1f / %.1f MB · %s",
                                downloaded / 1048576.0, total / 1048576.0, label
                            )
                            else -> label
                        }
                        updateNotification(gen, fraction, text, !running || extracting)
                        delay(700)
                    }
                }

                val ok = try {
                    when (kind) {
                        KIND_QWEN -> QwenManager.downloadNow(this@DownloadService)
                        KIND_DENOISE -> DenoiseModel.downloadNow(
                            this@DownloadService, activeModelId
                        )
                        KIND_SPEAKER -> SpeakerModel.downloadNow(this@DownloadService)
                        else -> ModelManager.downloadNow(
                            this@DownloadService, activeModelId, manual = manual
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w(TAG, "downloadNow threw", t)
                    false
                }

                ticker.cancelAndJoin()
                if (!isActive) return@launch
                var doneFraction = 0f
                var doneText = ""
                synchronized(stateLock) {
                    if (gen != generation) return@launch
                    if (ok) {
                        doneFraction = 1f
                        doneText = UiText.downloadDone
                    } else {
                        val err = when (kind) {
                            KIND_QWEN -> QwenManager.progress.value.error
                            KIND_DENOISE -> DenoiseModel.progress.value.error
                            KIND_SPEAKER -> SpeakerModel.progress.value.error
                            else -> ModelManager.progress.value.error
                        }
                        doneText = err ?: UiText.downloadFailedTap
                    }
                }
                // Tetap active=true selama notifikasi/stopForeground agar
                // ACTION_START baru ditolak (busy) dan tidak dicabut foreground-nya.
                postDoneNotification(doneFraction, doneText)
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                var stopId = 0
                synchronized(stateLock) {
                    if (gen == generation) {
                        active = false
                        activeKind = null
                        job = null
                    }
                    stopId = latestStartId
                }
                stopSelf(stopId)
            } finally {
                synchronized(jobsLock) { activeJobs.remove(self) }
            }
        }
        synchronized(jobsLock) { activeJobs.add(started) }
        var installed = false
        synchronized(stateLock) {
            if (generation == gen && active) {
                job = started
                installed = true
            }
        }
        if (!installed) {
            started.cancel()
            synchronized(jobsLock) { activeJobs.remove(started) }
            return START_NOT_STICKY
        }
        started.start()
        return START_NOT_STICKY
    }

    /**
     * Batas waktu FGS dataSync (Android 15+, 6 jam/24 jam): sistem memanggil
     * ini sebelum membunuh proses.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        var oldJob: Job? = null
        var cancelKind: String? = null
        synchronized(stateLock) {
            generation++
            active = false
            cancelKind = activeKind
            activeKind = null
            oldJob = job
            job = null
        }
        oldJob?.cancel()
        when (cancelKind) {
            KIND_QWEN -> QwenManager.cancel()
            KIND_WHISPER -> ModelManager.cancel()
            KIND_DENOISE -> DenoiseModel.cancel()
            KIND_SPEAKER -> SpeakerModel.cancel()
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        postDoneNotification(0f, UiText.downloadTimedOut)
        getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        val latest = synchronized(stateLock) { latestStartId }
        stopSelf(if (latest > 0) latest else startId)
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        return runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
        }.isSuccess
    }

    private fun updateNotification(gen: Long, fraction: Float, text: String, indeterminate: Boolean) {
        val allowed = synchronized(stateLock) { active && gen == generation }
        if (!allowed) return
        val n = buildNotification(fraction, text, indeterminate)
        val send = synchronized(stateLock) {
            if (active && gen == generation) {
                lastNotif = n
                true
            } else false
        }
        if (send) runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n)
        }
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
        var wasActive = false
        var oldJob: Job? = null
        var cancelKind: String? = null
        synchronized(stateLock) {
            generation++
            wasActive = active
            cancelKind = activeKind
            active = false
            activeKind = null
            oldJob = job
            job = null
        }
        if (wasActive && oldJob?.isActive == true) {
            when (cancelKind) {
                KIND_QWEN -> QwenManager.cancel()
                KIND_WHISPER -> ModelManager.cancel()
                KIND_DENOISE -> DenoiseModel.cancel()
                KIND_SPEAKER -> SpeakerModel.cancel()
            }
        }
        oldJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
