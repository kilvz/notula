package id.notula.app.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import id.notula.app.MainActivity
import id.notula.app.R
import id.notula.app.core.CaptureStatus
import id.notula.app.core.History
import id.notula.app.core.Prefs
import id.notula.app.core.SessionBus
import id.notula.app.core.CaptureMode
import id.notula.app.service.CaptureService
import id.notula.app.ui.Fonts
import id.notula.app.util.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object OverlayState {
    val active = MutableStateFlow(false)

    /** true saat aplikasi Notula sendiri sedang terbuka. */
    val appVisible = MutableStateFlow(false)
}

/**
 * Caption mengambang di atas aplikasi lain: cocok untuk menonton film/video.
 * Bisa dipindah, diatur huruf/ukuran/warnanya, dan disembunyikan tanpa menutup transkripsi.
 */
class OverlayService : Service() {

    companion object {
        fun start(context: Context) {
            context.startService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, OverlayService::class.java).apply { action = "stop" }
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private var bubble: FrameLayout? = null
    private var panel: LinearLayout? = null
    private var captionView: TextView? = null
    private var recButton: TextView? = null
    private var dotView: View? = null
    private var prefs: Prefs = Prefs()
    private var panelVisible = true

    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = History.prefs.prefs
        buildBubble()
        buildPanel()
        OverlayState.active.value = true

        scope.launch {
            combine(SessionBus.lines, SessionBus.interim, SessionBus.statusText) { lines, interim, status ->
                Triple(lines, interim, status)
            }.collect {
                withContext(Dispatchers.Main) { render() }
            }
        }
        scope.launch {
            SessionBus.status.collect { st -> withContext(Dispatchers.Main) { updateRecButton(st) } }
        }
        scope.launch {
            OverlayState.appVisible.collect { visible ->
                withContext(Dispatchers.Main) {
                    bubble?.visibility = if (visible) View.GONE else View.VISIBLE
                    panel?.visibility = if (visible || !panelVisible) View.GONE else View.VISIBLE
                }
            }
        }
        scope.launch {
            History.prefs.state.collect { p ->
                prefs = p
                withContext(Dispatchers.Main) { applyStyle() }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            prefs = History.prefs.prefs
            History.prefs.update { it.copy(overlayEnabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    // ------------------------------------------------------------------ bubble

    private fun buildBubble() {
        val size = dp(54)
        val root = FrameLayout(this)
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#8B6CFF"), Color.parseColor("#6EE7C8"))
        ).apply { shape = GradientDrawable.OVAL }
        root.background = bg

        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_stat_wave)
        icon.setColorFilter(Color.WHITE)
        val ip = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
        root.addView(icon, ip)

        val p = WindowManager.LayoutParams(
            size, size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.overlayX > 0) prefs.overlayX else dp(12)
            y = if (prefs.overlayY > 0) prefs.overlayY else dp(180)
        }
        bubbleParams = p
        attachDrag(
            root, p,
            onTap = { togglePanel() },
            onLongPress = { toggleRecording() },
            onDragEnd = { saveBubblePosition() }
        )
        wm.addView(root, p)
        bubble = root
    }

    private fun saveBubblePosition() {
        val p = bubbleParams ?: return
        History.prefs.update { it.copy(overlayX = p.x, overlayY = p.y) }
    }

    // ------------------------------------------------------------------ panel

    private fun buildPanel() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(13))
            background = panelBackground()
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(this)
        val dp6 = dp(6)
        header.addView(dot, LinearLayout.LayoutParams(dp6, dp6).apply { marginEnd = dp(6) })
        dotView = dot

        val title = TextView(this).apply {
            text = "NOTULA"
            setTextColor(Color.parseColor("#B9A6FF"))
            textSize = 9.5f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        fun toolButton(label: String, size: Float = 12f, action: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#B9A6FF"))
                textSize = size
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(7), dp(4), dp(7), dp(4))
                setOnClickListener { action() }
            }

        header.addView(toolButton("A−") {
            val next = (prefs.overlayFontSize - 2f).coerceAtLeast(10f)
            History.prefs.update { it.copy(overlayFontSize = next) }
        })
        header.addView(toolButton("A+") {
            val next = (prefs.overlayFontSize + 2f).coerceAtMost(40f)
            History.prefs.update { it.copy(overlayFontSize = next) }
        })
        header.addView(toolButton("Aa", 11f) {
            val choices = Fonts.choices
            val idx = choices.indexOfFirst { it.id == prefs.overlayFontId }
            val next = choices[(idx + 1).coerceAtLeast(0) % choices.size]
            History.prefs.update { it.copy(overlayFontId = next.id) }
            Toast.makeText(this, "Font: ${next.title}", Toast.LENGTH_SHORT).show()
        })

        val record = TextView(this).apply {
            text = "REC"
            setTextColor(Color.parseColor("#6EE7C8"))
            textSize = 9.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor("#1A6EE7C8"))
                setStroke(dp(1), Color.parseColor("#556EE7C8"))
            }
            setOnClickListener { toggleRecording() }
        }
        recButton = record
        header.addView(
            record,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(4) }
        )

        val close = TextView(this).apply {
            text = "×"
            setTextColor(Color.parseColor("#8B8AA6"))
            textSize = 18f
            setPadding(dp(8), 0, dp(2), 0)
            setOnClickListener {
                History.prefs.update { it.copy(overlayEnabled = false) }
                stopSelf()
            }
        }
        header.addView(close)

        card.addView(header)
        val spacer = View(this)
        card.addView(spacer, LinearLayout.LayoutParams(1, dp(6)))

        val caption = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(dp(3).toFloat(), 1f)
            setShadowLayer(7f, 0f, 1f, Color.parseColor("#CC000000"))
        }
        card.addView(caption, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        captionView = caption

        val grip = TextView(this).apply {
            text = "◢"
            setTextColor(Color.parseColor("#7C7B96"))
            textSize = 15f
            gravity = Gravity.END
            setPadding(0, dp(2), 0, 0)
        }
        card.addView(
            grip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(18)
            ).apply { gravity = Gravity.END }
        )
        makeResizable(card, grip)

        val maxW = resources.displayMetrics.widthPixels - dp(24)
        val width = if (prefs.overlayWidth in dp(160)..maxW) prefs.overlayWidth else maxW
        val height = if (prefs.overlayHeight > dp(70)) prefs.overlayHeight
        else WindowManager.LayoutParams.WRAP_CONTENT
        val p = WindowManager.LayoutParams(
            width,
            height,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = if (prefs.overlayPanelY > 0) prefs.overlayPanelY
            else (resources.displayMetrics.heightPixels * 0.62f).toInt()
        }
        panelParams = p
        attachDrag(card, p, onDragEnd = { savePanelPosition() })
        wm.addView(card, p)
        panel = card
        applyStyle()
        render()
    }

    private fun savePanelPosition() {
        val p = panelParams ?: return
        History.prefs.update { it.copy(overlayPanelY = p.y) }
    }

    private fun panelBackground(): GradientDrawable {
        val alpha = (prefs.overlayBgAlpha.coerceIn(0.15f, 1f) * 255).toInt()
        val base = prefs.overlayBgColor
        val r = (base shr 16) and 0xFF
        val g = (base shr 8) and 0xFF
        val b = base and 0xFF
        val stroke = Color.argb(
            (alpha * 0.6f).toInt(),
            (r + 90).coerceAtMost(255),
            (g + 80).coerceAtMost(255),
            (b + 130).coerceAtMost(255)
        )
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb(alpha, r, g, b))
            setStroke(dp(1), stroke)
        }
    }

    private fun applyStyle() {
        val caption = captionView ?: return
        val tf = fontTypeface(prefs.overlayFontId, prefs.overlayFontWeight)
        caption.typeface = tf
        caption.textSize = prefs.overlayFontSize.coerceIn(10f, 40f)
        caption.maxLines = if (prefs.overlayHeight > 0) 12 else prefs.overlayLines.coerceIn(1, 6)
        caption.setTextColor(prefs.overlayTextColor)
        caption.gravity = if (prefs.overlayCenter) Gravity.CENTER_HORIZONTAL else Gravity.START
        panel?.background = panelBackground()
        dotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (SessionBus.status.value == CaptureStatus.RUNNING) Color.parseColor("#6EE7C8") else Color.parseColor("#6E6D86"))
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
        val lines = SessionBus.lines.value.takeLast(prefs.overlayLines.coerceIn(1, 6))
        val interim = SessionBus.interim.value
        val sb = SpannableStringBuilder()

        if (lines.isEmpty() && interim.isBlank()) {
            val status = SessionBus.status.value
            caption.setTextColor(Color.parseColor("#A3A2BA"))
            caption.text = when (status) {
                CaptureStatus.RUNNING -> "Mendengarkan…"
                CaptureStatus.STARTING -> "Menyiapkan…"
                CaptureStatus.ERROR -> "Gagal — buka Notula"
                else -> "Tekan rekam di Notula, caption muncul di sini."
            }
            return
        }

        caption.setTextColor(prefs.overlayTextColor)
        lines.forEach { line ->
            val start = sb.length
            if (prefs.overlayShowTime) {
                sb.append(Fmt.duration(line.offsetMs)).append("  ")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#7C7B96")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.72f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            sb.append(line.text)
            if (line != lines.last()) sb.append("\n")
        }
        if (interim.isNotBlank()) {
            if (lines.isNotEmpty()) sb.append("\n")
            val s = sb.length
            sb.append(interim)
            sb.setSpan(ForegroundColorSpan(Color.parseColor("#9D7CFF")), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        caption.text = sb
        panelParams?.let {
            // biarkan tinggi mengikuti isi
            it.height = WindowManager.LayoutParams.WRAP_CONTENT
            runCatching { wm.updateViewLayout(panel, it) }
        }
    }

    private fun togglePanel() {
        val p = panel ?: return
        panelVisible = !panelVisible
        p.visibility = if (panelVisible) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------ util

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun makeResizable(card: LinearLayout, grip: View) {
        var startW = 0
        var startH = 0
        var startX = 0f
        var startY = 0f
        val metrics = resources.displayMetrics
        val minW = dp(170)
        val maxW = metrics.widthPixels - dp(24)
        val minH = dp(72)
        val maxH = (metrics.heightPixels * 0.65f).toInt()

        grip.setOnTouchListener { _, event ->
            val params = panelParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startW = if (params.width > 0) params.width else card.width
                    startH = if (params.height > 0) params.height else card.height
                    startX = event.rawX
                    startY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val w = (startW + (event.rawX - startX)).toInt().coerceIn(minW, maxW)
                    val h = (startH + (event.rawY - startY)).toInt().coerceIn(minH, maxH)
                    params.width = w
                    params.height = h
                    runCatching { wm.updateViewLayout(card, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    History.prefs.update {
                        it.copy(overlayWidth = params.width, overlayHeight = params.height)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun attachDrag(
        view: View,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null,
        onLongPress: (() -> Unit)? = null,
        onDragEnd: () -> Unit = {}
    ) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var downAt = 0L

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > dp(6) || kotlin.math.abs(dy) > dp(6)) moved = true
                    params.x = startX + dx
                    params.y = startY + dy
                    runCatching { wm.updateViewLayout(view, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val held = System.currentTimeMillis() - downAt
                    if (!moved) {
                        if (held >= 500 && onLongPress != null) onLongPress() else onTap?.invoke()
                    } else {
                        onDragEnd()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateRecButton(status: CaptureStatus) {
        val running = status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING
        recButton?.text = if (running) "STOP" else "REC"
        recButton?.setTextColor(
            if (running) Color.parseColor("#FF7A9A") else Color.parseColor("#6EE7C8")
        )
        recButton?.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(
                if (running) Color.parseColor("#1AFF7A9A") else Color.parseColor("#1A6EE7C8")
            )
            setStroke(
                dp(1),
                if (running) Color.parseColor("#66FF7A9A") else Color.parseColor("#556EE7C8")
            )
        }
        dotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (running) Color.parseColor("#6EE7C8") else Color.parseColor("#6E6D86"))
        }
    }

    private fun toggleRecording() {
        val running = SessionBus.status.value == CaptureStatus.RUNNING ||
            SessionBus.status.value == CaptureStatus.STARTING
        if (running) {
            CaptureService.stop(this)
            return
        }
        val p = History.prefs.prefs
        if (p.mode != CaptureMode.MIC) {
            Toast.makeText(this, "Buka Notula untuk memberi izin audio aplikasi", Toast.LENGTH_SHORT).show()
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, "Izin mikrofon belum diberikan", Toast.LENGTH_SHORT).show()
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        CaptureService.start(this)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        OverlayState.active.value = false
        bubble?.let { runCatching { wm.removeView(it) } }
        panel?.let { runCatching { wm.removeView(it) } }
        bubble = null
        panel = null
        scope.cancel()
        super.onDestroy()
    }
}
