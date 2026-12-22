package id.notula.app.overlay

import id.notula.app.core.UiText
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import id.notula.app.MainActivity
import id.notula.app.R
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.EngineResolver
import id.notula.app.core.History
import id.notula.app.core.SessionGuard
import id.notula.app.core.Prefs
import id.notula.app.core.SessionBus
import id.notula.app.service.CaptureService
import id.notula.app.ui.Fonts
import id.notula.app.util.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

object OverlayState {
    val active = MutableStateFlow(false)
    val appVisible = MutableStateFlow(false)
}

/**
 * Overlay satu kesatuan: lingkaran kecil transparan + panel teks yang
 * mengembang dari lingkaran saat diketuk.
 */
class OverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "overlay"
        private const val NOTIF_ID = 42

        fun start(context: Context) {
            // FGS specialUse: overlay harus bertahan di atas aplikasi lain.
            // Izin SYSTEM_ALERT_WINDOW memberi pengecualian start FGS dari
            // latar belakang (Android 12+).
            runCatching {
                val i = Intent(context, OverlayService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            }.onFailure { t ->
                android.util.Log.w("OverlayService", "start ditolak: ${t.message}")
            }
        }

        fun stop(context: Context) {
            // stopService, BUKAN startService("stop"): yang terakhir justru
            // membuat service + view bila sedang mati, dan ditolak dari latar.
            runCatching { History.prefs.update { it.copy(overlayEnabled = false) } }
            runCatching {
                context.stopService(Intent(context, OverlayService::class.java))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var bubble: FrameLayout? = null
    private var panel: LinearLayout? = null
    private var captionView: TextView? = null
    private var captionScroll: ScrollView? = null
    private var dotView: View? = null
    private var recButton: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    private var prefs: Prefs = Prefs()
    private var expanded = false
    private var panelWidthPx = 0
    private var panelHeightPx = 0
    private var pendingLayout: Runnable? = null
    private var pendingScroll: Runnable? = null
    private var lastStyleKey: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // Wajib sebelum apa pun: intent datang lewat startForegroundService().
        if (!startForegroundCompat()) {
            stopSelf()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = History.prefs.prefs
        clampPanelSize()

        if (!build()) {
            OverlayState.active.value = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        OverlayState.active.value = true

        scope.launch {
            combine(
                SessionBus.lines, SessionBus.interim, SessionBus.status
            ) { _, _, _ -> Unit }
                .collect { runCatching { render() } }
        }
        scope.launch {
            SessionBus.status.collect { st -> updateRecButton(st) }
        }
        scope.launch {
            SessionBus.statusText.collect {
                if (SessionBus.status.value == CaptureStatus.ERROR) {
                    runCatching { render() }
                }
            }
        }
        scope.launch {
            History.prefs.state.collect { p ->
                prefs = p
                // Hanya gaya overlay yang memicu applyStyle; perubahan prefs
                // lain (termasuk posisi hasil drag) tidak me-render ulang.
                val key = listOf(
                    p.overlayFontId, p.overlayFontSize, p.overlayFontWeight,
                    p.overlayTextColor, p.overlayCenter, p.overlayBgColor,
                    p.overlayBgAlpha, p.overlayBubbleAlpha, p.overlayLines,
                    p.overlayWidth, p.overlayHeight, p.overlayShowTime
                ).joinToString("|")
                if (key != lastStyleKey) {
                    lastStyleKey = key
                    runCatching { applyStyle() }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            History.prefs.update { it.copy(overlayEnabled = false) }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (root == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // startForeground sudah dipanggil di onCreate; panggil lagi agar
        // startForegroundService() berulang tetap memenuhi kewajiban FGS.
        startForegroundCompat()
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        return runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        }.isSuccess
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 3,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_wave)
            .setContentTitle(UiText.overlayTapRec)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID, "Overlay", NotificationManager.IMPORTANCE_LOW
                    ).apply { setShowBadge(false) }
                )
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotasi: hitung ulang dari ukuran tersimpan (jangan mengecilkan
        // ukuran panel secara permanen saat berpindah orientasi).
        clampPanelSize()
        (panel?.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.width = panelWidthPx
            lp.height = if (panelHeightPx > 0) panelHeightPx
            else LinearLayout.LayoutParams.WRAP_CONTENT
            panel?.layoutParams = lp
        }
        val p = params ?: return
        // Posisi hasil clamp rotasi sebelumnya tidak boleh menempel permanen:
        // mulai lagi dari posisi tersimpan agar rotasi balik memulihkan letak awal.
        p.x = if (prefs.overlayX >= 0) prefs.overlayX else dp(12)
        p.y = if (prefs.overlayY >= 0) prefs.overlayY else dp(180)
        clampPosition(p)
        runCatching { wm.updateViewLayout(root, p) }
        layoutPanel()
        render()
    }

    private fun screenWidth(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.width()
        } else resources.displayMetrics.widthPixels

    private fun screenHeight(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.height()
        } else resources.displayMetrics.heightPixels

    private fun screenInsets(): IntArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or
                    WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.navigationBars()
            )
            return intArrayOf(insets.left, insets.top, insets.right, insets.bottom)
        }
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val top = if (resId > 0) resources.getDimensionPixelSize(resId) else dp(24)
        val landscape = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val navName = if (landscape) "navigation_bar_height_landscape"
            else "navigation_bar_height"
        val navId = resources.getIdentifier(navName, "dimen", "android")
        val nav = if (navId > 0) resources.getDimensionPixelSize(navId) else 0
        return if (landscape) intArrayOf(0, top, nav, 0)
        else intArrayOf(0, top, 0, nav)
    }

    private fun clampPosition(p: WindowManager.LayoutParams) {
        val w = if (expanded) maxOf(panelWidthPx, dp(44)) else dp(44)
        val h = dp(44) + if (expanded) {
            (if (panelHeightPx > 0) panelHeightPx else dp(120)) + dp(6)
        } else 0
        val safe = screenInsets()
        val sw = screenWidth()
        val sh = screenHeight()
        p.x = p.x.coerceIn(
            safe[0],
            maxOf(safe[0], sw - w - safe[2])
        )
        p.y = p.y.coerceIn(
            safe[1],
            maxOf(safe[1], sh - h - safe[3])
        )
    }

    // ------------------------------------------------------------------ build

    private fun build(): Boolean {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }

        // ---------------- lingkaran kecil (tetap terlihat) ----------------
        val circle = FrameLayout(this).apply {
            val size = dp(44)
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = circleBackground()
            contentDescription = UiText.overlayTapRec
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_stat_wave)
            setColorFilter(Color.WHITE)
            alpha = 0.95f
        }
        circle.addView(icon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        bubble = circle

        // ---------------- panel teks (mengembang dari lingkaran) ----------------
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(10), dp(13), dp(11))
            background = panelBackground()
            visibility = View.GONE
            alpha = 0f
            layoutParams = LinearLayout.LayoutParams(
                panelWidthPx,
                if (panelHeightPx > 0) panelHeightPx else LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(this)
        header.addView(dot, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(6) })
        dotView = dot

        val title = TextView(this).apply {
            text = "NOTULA"
            setTextColor(Color.parseColor("#B9A6FF"))
            textSize = 9.5f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        fun tool(label: String, size: Float = 11.5f, action: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                contentDescription = label
                setTextColor(Color.parseColor("#B9A6FF"))
                textSize = size
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(6), dp(4), dp(6), dp(4))
                setOnClickListener { action() }
            }

        header.addView(tool("A−") {
            History.prefs.update {
                it.copy(overlayFontSize = (it.overlayFontSize - 2f).coerceAtLeast(10f))
            }
        })
        header.addView(tool("A+") {
            History.prefs.update {
                it.copy(overlayFontSize = (it.overlayFontSize + 2f).coerceAtMost(40f))
            }
        })
        header.addView(tool("Aa", 10.5f) {
            val choices = Fonts.choices
            var nextTitle = ""
            History.prefs.update {
                val idx = choices.indexOfFirst { c -> c.id == it.overlayFontId }
                val next = choices[(idx + 1).coerceAtLeast(0) % choices.size]
                nextTitle = next.title
                it.copy(overlayFontId = next.id)
            }
            Toast.makeText(this, nextTitle, Toast.LENGTH_SHORT).show()
        })

        val rec = TextView(this).apply {
            text = "REC"
            contentDescription = "REC"
            setTextColor(Color.parseColor("#6EE7C8"))
            textSize = 9.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = pillBackground(false)
            setOnClickListener { toggleRecording() }
        }
        recButton = rec
        header.addView(rec, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(2) })

        val close = TextView(this).apply {
            text = "×"
            contentDescription = "×"
            setTextColor(Color.parseColor("#8B8AA6"))
            textSize = 18f
            setPadding(dp(7), 0, dp(2), 0)
            setOnClickListener {
                History.prefs.update { it.copy(overlayEnabled = false) }
                ServiceCompat.stopForeground(this@OverlayService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        header.addView(close)
        card.addView(header)
        card.addView(View(this), LinearLayout.LayoutParams(1, dp(5)))

        val caption = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16.5f
            // tanpa maxLines/ellipsize: ScrollView yang membatasi tinggi tampil,
            // teks lengkap bisa digulir dan posisi dikunci ke baris terbaru
            setLineSpacing(dp(3).toFloat(), 1f)
            setShadowLayer(7f, 0f, 1f, Color.parseColor("#CC000000"))
        }
        captionView = caption
        val captionScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
        }
        this.captionScroll = captionScroll
        captionScroll.addView(
            caption,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        card.addView(
            captionScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val grip = TextView(this).apply {
            text = "◢"
            contentDescription = "◢"
            setTextColor(Color.parseColor("#7C7B96"))
            textSize = 15f
            alpha = 0.7f
            gravity = Gravity.END
            setPadding(0, dp(1), 0, 0)
        }
        card.addView(grip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(22)
        ).apply { gravity = Gravity.END })
        makeResizable(card, grip)

        panel = card
        container.addView(circle)
        container.addView(card)

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.overlayX >= 0) prefs.overlayX else dp(12)
            y = if (prefs.overlayY >= 0) prefs.overlayY else dp(180)
        }
        params = p
        clampPosition(p)

        attachDrag(circle, onTap = { togglePanel() }, onLongPress = { toggleRecording() })
        // Panel juga bisa diseret lewat header (sesuai instruksi UI);
        // tombol di header tetap menerima sentuhannya sendiri.
        attachDrag(header)

        val added = runCatching { wm.addView(container, p) }
        if (added.isFailure) {
            android.util.Log.w("OverlayService", "addView gagal: ${added.exceptionOrNull()?.message}")
            return false
        }
        root = container

        applyStyle()
        render()
        return true
    }

    // ------------------------------------------------------------------ panel

    private fun togglePanel() {
        if (expanded) collapse() else expand()
    }

    private fun expand() {
        val card = panel ?: return
        val p = params ?: return
        expanded = true
        clampExpandedPosition(p, card)
        runCatching { wm.updateViewLayout(root, p) }
        layoutPanel()

        card.visibility = View.VISIBLE
        afterCaptionLayout(stickToBottom = true)
        card.alpha = 0f
        card.translationY = -dp(10).toFloat()
        card.scaleX = 0.92f
        card.scaleY = 0.72f
        card.pivotX = 0f
        card.pivotY = 0f
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun collapse() {
        val card = panel ?: return
        expanded = false
        pendingLayout?.let { captionScroll?.removeCallbacks(it) }
        pendingScroll?.let { captionScroll?.removeCallbacks(it) }
        pendingLayout = null
        pendingScroll = null
        card.animate()
            .alpha(0f)
            .translationY(-dp(8).toFloat())
            .scaleX(0.92f)
            .scaleY(0.7f)
            .setDuration(170)
            .withEndAction { if (!expanded) card.visibility = View.GONE }
            .start()
    }

    private fun savePosition() {
        val p = params ?: return
        History.prefs.update { it.copy(overlayX = p.x, overlayY = p.y) }
    }

    private fun clampExpandedPosition(p: WindowManager.LayoutParams, card: LinearLayout) {
        val sw = screenWidth()
        val sh = screenHeight()
        val safe = screenInsets()
        val maxRight = (sw - safe[2] - dp(8)).coerceAtLeast(safe[0] + dp(44))
        if (p.x + panelWidthPx > maxRight) {
            p.x = (maxRight - panelWidthPx).coerceAtLeast(safe[0])
        }
        // Saat pertama kali dibuka, card.height masih 0 (belum diukur): pakai
        // perkiraan tinggi berdasarkan font/baris agar panel tidak keluar layar.
        val lineH = captionLineHeightPx().coerceAtLeast(dp(18).toFloat())
        val estimated = dp(72) + (lineH * prefs.overlayLines.coerceIn(1, 6)).toInt()
        val estH = if (panelHeightPx > 0) panelHeightPx else maxOf(card.height, estimated)
        val bottomMargin = safe[3] + dp(8)
        // Panel berada di bawah bubble: total tinggi root = dp44 + margin dp6 + panel.
        if (estH > 0 && p.y + dp(50) + estH + bottomMargin > sh) {
            p.y = (sh - dp(50) - estH - bottomMargin).coerceAtLeast(safe[1])
        }
    }

    private fun captionLineHeightPx(): Float {
        val caption = captionView ?: return dp(22).toFloat()
        val fm = caption.paint.fontMetrics
        val mult = caption.lineSpacingMultiplier.takeIf { it > 0f } ?: 1f
        return (fm.descent - fm.ascent) * mult + caption.lineSpacingExtra
    }

    /**
     * Atur tinggi area caption di dalam kartu.
     * Mode ukuran tetap: ScrollView mengisi sisa ruang sehingga grip selalu
     * menempel di dasar kartu. Mode otomatis: tinggi viewport dibatasi
     * "Baris maksimum" (visual) atau sebesar isi bila lebih pendek.
     */
    private fun layoutPanel() {
        val card = panel ?: return
        val scroll = captionScroll ?: return
        val lp = card.layoutParams as? LinearLayout.LayoutParams ?: return
        if (panelHeightPx > 0) {
            lp.height = panelHeightPx
            scroll.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        } else {
            lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
            val visibleLines = prefs.overlayLines.coerceIn(1, 6)
            val capPx = (captionLineHeightPx() * visibleLines).toInt().coerceAtLeast(dp(24))
            val contentH = captionView?.height ?: 0
            val target = if (contentH > 0) minOf(contentH, capPx) else capPx
            scroll.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                target.coerceAtLeast(dp(24))
            )
        }
        card.layoutParams = lp
        // root.requestLayout() cukup: params window tidak berubah, jadi tidak
        // perlu IPC updateViewLayout pada setiap render/resize.
        root?.requestLayout()
    }

    /**
     * Setelah teks berubah: sesuaikan tinggi viewport (mode otomatis) lalu
     * gulir. Gulir dilakukan setelah layout selesai (listener global layout,
     * dua kali bila tinggi viewport berubah) agar tidak ter-clamp ke atas
     * oleh rentang gulir lama.
     */
    private fun afterCaptionLayout(stickToBottom: Boolean, toTop: Boolean = false) {
        val sv = captionScroll ?: return
        val card = panel ?: return
        if (card.visibility != View.VISIBLE) {
            if (panelHeightPx <= 0) layoutPanel()
            return
        }
        // Satu runnable tertunda saja: listener global-layout lama menumpuk
        // di setiap render interim dan memicu kaskade requestLayout/IPC.
        pendingLayout?.let { sv.removeCallbacks(it) }
        pendingScroll?.let { sv.removeCallbacks(it) }
        val r = Runnable {
            if (!expanded) return@Runnable
            if (panelHeightPx <= 0) layoutPanel()
            params?.let { p ->
                val h = card.height
                val sh = screenHeight()
                val safe = screenInsets()
                val bottomMargin = safe[3] + dp(8)
                if (h > 0 && p.y + dp(50) + h + bottomMargin > sh) {
                    p.y = (sh - dp(50) - h - bottomMargin).coerceAtLeast(safe[1])
                    runCatching { wm.updateViewLayout(root, p) }
                }
            }
            val scroll = Runnable {
                if (!expanded) return@Runnable
                when {
                    toTop -> sv.scrollTo(0, 0)
                    stickToBottom -> sv.scrollTo(
                        0, sv.getChildAt(0)?.height ?: Int.MAX_VALUE
                    )
                }
            }
            pendingScroll = scroll
            sv.post(scroll)
        }
        pendingLayout = r
        sv.post(r)
    }

    private fun makeResizable(card: LinearLayout, grip: View) {
        var startW = 0
        var startH = 0
        var startRawX = 0f
        var startRawY = 0f
        var moved = false
        var lastTapAt = 0L

        grip.setOnTouchListener { v, event ->
            val p = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startW = card.width
                    startH = card.height
                    startRawX = event.rawX
                    startRawY = event.rawY
                    moved = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    // pastikan animasi tidak menyisakan skala
                    card.animate().cancel()
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.translationY = 0f
                    card.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (kotlin.math.abs(dx) > dp(4) || kotlin.math.abs(dy) > dp(4)) moved = true
                    val minW = dp(200)
                    val minH = dp(72)
                    val safe = screenInsets()
                    // jangan sampai panel (dan grip) keluar layar/tertutup inset
                    val maxW = (screenWidth() - p.x - safe[2] - dp(8))
                        .coerceAtLeast(minW)
                    val maxH = (screenHeight() - p.y - safe[3] - dp(8) - dp(50))
                        .coerceAtLeast(minH)
                    val w = (startW + dx).toInt().coerceIn(minW, maxW)
                    val h = (startH + dy).toInt().coerceIn(minH, maxH)
                    card.layoutParams = LinearLayout.LayoutParams(w, h).apply {
                        topMargin = dp(6)
                    }
                    panelWidthPx = w
                    panelHeightPx = h
                    layoutPanel()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (moved) {
                        History.prefs.update {
                            it.copy(overlayWidth = panelWidthPx, overlayHeight = panelHeightPx)
                        }
                        layoutPanel()
                    } else {
                        // ketuk dua kali pada grip = kembalikan ukuran awal
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt < 500) {
                            v.performClick()
                            resetPanelSize(card)
                        }
                        lastTapAt = now
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (moved) {
                        History.prefs.update {
                            it.copy(overlayWidth = panelWidthPx, overlayHeight = panelHeightPx)
                        }
                    }
                    layoutPanel()
                    true
                }
                else -> false
            }
        }
    }

    private fun resetPanelSize(card: LinearLayout) {
        val w = dp(300).coerceAtMost(maxPanelWidthPx())
        panelWidthPx = w
        panelHeightPx = 0
        (card.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.width = w
            lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
            card.layoutParams = lp
        }
        History.prefs.update { it.copy(overlayWidth = w, overlayHeight = 0) }
        layoutPanel()
        params?.let { p ->
            clampPosition(p)
            if (expanded) clampExpandedPosition(p, card)
            runCatching { wm.updateViewLayout(root, p) }
        }
        render()
    }

    // ------------------------------------------------------------------ drag

    private fun attachDrag(view: View, onTap: (() -> Unit)? = null, onLongPress: (() -> Unit)? = null) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var downAt = 0L

        view.setOnTouchListener { _, event ->
            val p = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x
                    startY = p.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) moved = true
                    p.x = startX + dx
                    p.y = startY + dy
                    clampPosition(p)
                    runCatching { wm.updateViewLayout(root, p) }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) savePosition()
                    moved = false
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val held = System.currentTimeMillis() - downAt
                    if (moved) savePosition()
                    else if (held >= 500 && onLongPress != null) onLongPress()
                    else {
                        view.performClick()
                        onTap?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ------------------------------------------------------------------ style

    private fun circleBackground(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.parseColor("#8B6CFF"), Color.parseColor("#6EE7C8"))
    ).apply {
        shape = GradientDrawable.OVAL
        alpha = (prefs.overlayBubbleAlpha.coerceIn(0.1f, 1f) * 255).toInt()
    }

    private fun panelBackground(): GradientDrawable {
        val alpha = (prefs.overlayBgAlpha.coerceIn(0.15f, 1f) * 255).toInt()
        val base = prefs.overlayBgColor
        val r = (base shr 16) and 0xFF
        val g = (base shr 8) and 0xFF
        val b = base and 0xFF
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb(alpha, r, g, b))
            setStroke(
                dp(1),
                Color.argb(
                    (alpha * 0.6f).toInt(),
                    (r + 90).coerceAtMost(255),
                    (g + 80).coerceAtMost(255),
                    (b + 130).coerceAtMost(255)
                )
            )
        }
    }

    private fun pillBackground(running: Boolean): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(9).toFloat()
        setColor(Color.parseColor(if (running) "#1AFF7A9A" else "#1A6EE7C8"))
        setStroke(
            dp(1),
            Color.parseColor(if (running) "#66FF7A9A" else "#556EE7C8")
        )
    }

    private fun applyStyle() {
        val caption = captionView ?: return
        // Ukuran dari Pengaturan diterapkan ke overlay yang sedang terbuka.
        clampPanelSize()
        (panel?.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.width = panelWidthPx
            panel?.layoutParams = lp
        }
        caption.typeface = fontTypeface(prefs.overlayFontId, prefs.overlayFontWeight)
        caption.textSize = prefs.overlayFontSize.coerceIn(10f, 40f)
        caption.setTextColor(prefs.overlayTextColor)
        caption.gravity = if (prefs.overlayCenter) Gravity.CENTER_HORIZONTAL else Gravity.START
        panel?.background = panelBackground()
        bubble?.background = circleBackground()
        layoutPanel()
        params?.let { p ->
            clampPosition(p)
            if (expanded) panel?.let { clampExpandedPosition(p, it) }
            runCatching { wm.updateViewLayout(root, p) }
        }
        render()
    }

    private fun fontTypeface(id: String, weight: Int): Typeface {
        val res = Fonts.resId(id)
        val base = if (res != null) {
            runCatching { ResourcesCompat.getFont(this, res) }.getOrNull()
        } else null
        val tf = base ?: Typeface.DEFAULT
        return if (Build.VERSION.SDK_INT >= 28) {
            runCatching { Typeface.create(tf, weight, false) }.getOrDefault(tf)
        } else {
            Typeface.create(tf, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun render() {
        val caption = captionView ?: return
        val lines = SessionBus.lines.value.takeLast(
            if (panelHeightPx > 0) 24 else maxOf(prefs.overlayLines.coerceIn(1, 6) * 3, 6)
        )
        // kunci ke bawah kecuali pengguna sedang menggulir ke atas membaca
        val stickToBottom = captionScroll?.let { !it.canScrollVertically(1) } ?: true
        val interim = SessionBus.interim.value
        val sb = SpannableStringBuilder()

        if (lines.isEmpty() && interim.isBlank()) {
            caption.setTextColor(Color.parseColor("#A3A2BA"))
            caption.text = when (SessionBus.status.value) {
                CaptureStatus.RUNNING -> id.notula.app.core.UiStrings.s169
                CaptureStatus.STARTING -> id.notula.app.core.UiStrings.s173
                CaptureStatus.STOPPING -> id.notula.app.core.UiStrings.s367
                CaptureStatus.ERROR -> SessionBus.statusText.value.ifBlank { UiText.overlayFailed }
                else -> UiText.overlayTapRec
            }
            afterCaptionLayout(stickToBottom = false, toTop = true)
            return
        }

        caption.setTextColor(prefs.overlayTextColor)
        lines.forEachIndexed { idx, line ->
            val start = sb.length
            if (prefs.overlayShowTime) {
                sb.append(Fmt.duration(line.offsetMs)).append("  ")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#7C7B96")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.72f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            line.speaker?.let { spk ->
                val s = sb.length
                sb.append(spk).append(": ")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#8FB9FF")), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.8f), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (line.isSound) {
                val s = sb.length
                sb.append("(").append(line.text).append(")")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#8E8DA8")), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                sb.append(line.text)
            }
            if (idx < lines.lastIndex) sb.append("\n")
        }
        if (interim.isNotBlank()) {
            if (lines.isNotEmpty()) sb.append("\n")
            val s = sb.length
            sb.append(interim)
            sb.setSpan(ForegroundColorSpan(Color.parseColor("#9D7CFF")), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        caption.text = sb
        afterCaptionLayout(stickToBottom = stickToBottom)
    }

    private fun updateRecButton(status: CaptureStatus) {
        // STOPPING tetap tampil seperti "sedang merekam" (tombol STOP) supaya
        // ketukan cepat tidak membuka sesi baru saat sesi lama belum selesai.
        val running = status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING ||
            status == CaptureStatus.STOPPING
        recButton?.text = if (running) "STOP" else "REC"
        recButton?.setTextColor(
            Color.parseColor(if (running) "#FF7A9A" else "#6EE7C8")
        )
        recButton?.background = pillBackground(running)
        dotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (running) Color.parseColor("#6EE7C8") else Color.parseColor("#6E6D86"))
        }
    }

    private fun toggleRecording() {
        val status = SessionBus.status.value
        if (status == CaptureStatus.STOPPING) return
        if (status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING) {
            CaptureService.stop(this)
            return
        }
        // Transkripsi berkas sedang jalan: jangan tabrak sesi live.
        if (SessionGuard.isBusy()) {
            Toast.makeText(this, UiText.busyWaiting, Toast.LENGTH_SHORT).show()
            return
        }
        val p = History.prefs.prefs
        if (p.mode != CaptureMode.MIC) {
            // Audio aplikasi butuh prompt MediaProjection dari aplikasi.
            Toast.makeText(this, UiText.overlayOpenForAudioPermission, Toast.LENGTH_SHORT).show()
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, UiText.micPermissionMissing, Toast.LENGTH_SHORT).show()
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return
        }
        CaptureService.start(this).onFailure {
            val msg = it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.overlayFailed
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun maxPanelWidthPx(): Int {
        val safe = screenInsets()
        return (screenWidth() - safe[0] - safe[2] - dp(24)).coerceAtLeast(dp(200))
    }

    private fun maxPanelHeightPx(): Int {
        val safe = screenInsets()
        return (screenHeight() - safe[1] - safe[3] - dp(50) - dp(16))
            .coerceAtLeast(dp(72))
    }

    private fun clampPanelSize() {
        val maxW = maxPanelWidthPx()
        val maxH = maxPanelHeightPx()
        panelWidthPx = if (prefs.overlayWidth > 0) {
            prefs.overlayWidth.coerceIn(dp(200), maxW)
        } else {
            dp(300).coerceAtMost(maxW)
        }
        panelHeightPx = if (prefs.overlayHeight > dp(70)) {
            prefs.overlayHeight.coerceAtMost(maxH)
        } else 0
    }

    override fun onDestroy() {
        OverlayState.active.value = false
        pendingLayout?.let { captionScroll?.removeCallbacks(it) }
        pendingScroll?.let { captionScroll?.removeCallbacks(it) }
        pendingLayout = null
        pendingScroll = null
        panel?.animate()?.cancel()
        bubble?.animate()?.cancel()
        root?.let { r ->
            if (::wm.isInitialized) runCatching { wm.removeViewImmediate(r) }
        }
        root = null
        bubble = null
        panel = null
        captionView = null
        captionScroll = null
        dotView = null
        recButton = null
        params = null
        scope.cancel()
        super.onDestroy()
    }
}
