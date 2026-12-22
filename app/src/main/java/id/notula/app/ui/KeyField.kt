package id.notula.app.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import id.notula.app.NotulaApp
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.Prefs
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft

/**
 * Kolom API key: ter-mask default, punya toggle lihat, keyboard tanpa
 * autocorrect/saran, dan hanya menyimpan (enkripsi keystore) saat fokus
 * lepas / field ditutup, bukan tiap ketukan huruf di main thread.
 */
private val KEY_COMMIT_LOCKS = java.util.concurrent.ConcurrentHashMap<Engine, Mutex>()
private val KEY_COMMIT_SEQS = java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicLong>()
private val KEY_COMMITTED_SEQS = java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicLong>()
private val KEY_LIVE_STATES =
    java.util.concurrent.ConcurrentHashMap<Engine, Pair<Any, MutableState<String>>>()

/** Batalkan tulisan antre milik engine dan kosongkan field (dipanggil di Main). */
fun clearApiKeyDraftSync(engine: Engine) {
    val seq = KEY_COMMIT_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }.incrementAndGet()
    KEY_COMMITTED_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }.updateAndGet { maxOf(it, seq) }
    KEY_LIVE_STATES[engine]?.second?.value = ""
}

/**
 * Tulis draf API key saat ini secara langsung (IO) sebelum ModelPicker
 * membuka request, agar key baru tidak tertinggal debounce 500 ms.
 */
suspend fun flushApiKey(engine: Engine): Boolean {
    val raw = KEY_LIVE_STATES[engine]?.second?.value ?: return true
    val seq = KEY_COMMIT_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }.incrementAndGet()
    val committed = KEY_COMMITTED_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }
    val mutex = KEY_COMMIT_LOCKS.computeIfAbsent(engine) { Mutex() }
    return mutex.withLock {
        if (seq <= committed.get()) return@withLock true
        if (raw.trim() == History.prefs.prefs.keyOf(engine)) {
            committed.updateAndGet { maxOf(it, seq) }
            true
        } else {
            val ok = History.prefs.setKey(engine, raw)
            committed.updateAndGet { maxOf(it, seq) }
            ok
        }
    }
}

@Composable
fun ApiKeyField(
    engine: Engine,
    prefs: Prefs,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Semua state dikunci per engine: saat engine berganti, efek onDispose
    // untuk engine lama harus commit nilai milik engine lama — BUKAN nilai
    // engine baru (mencegah kunci API terhapus/tercampur antar-provider).
    val textState = remember(engine) { mutableStateOf(prefs.keyOf(engine)) }
    var visible by remember(engine) { mutableStateOf(false) }
    var focused by remember(engine) { mutableStateOf(false) }
    val commitMutex = KEY_COMMIT_LOCKS.computeIfAbsent(engine) { Mutex() }
    val commitSeq = KEY_COMMIT_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }
    val committedSeq = KEY_COMMITTED_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }
    val liveToken = remember(engine) { Any() }
    DisposableEffect(engine) {
        KEY_LIVE_STATES[engine] = liveToken to textState
        onDispose {
            if (KEY_LIVE_STATES[engine]?.first === liveToken) {
                KEY_LIVE_STATES.remove(engine)
            }
        }
    }

    fun commit(raw: String = textState.value) {
        val target = engine
        // Jangan ada fast-path tanpa menaikkan seq: revert A → B → A harus
        // membatalkan penulisan B yang masih antre.
        val seq = commitSeq.incrementAndGet()
        val appCtx = ctx.applicationContext
        // Enkripsi Keystore tidak boleh di main thread; urutan commit dijaga
        // agar nilai lama yang terlambat tidak menimpa nilai terbaru.
        NotulaApp.appScope.launch(Dispatchers.IO) {
            commitMutex.withLock {
                if (seq <= committedSeq.get()) return@withLock
                if (raw.trim() == History.prefs.prefs.keyOf(target)) {
                    committedSeq.updateAndGet { maxOf(it, seq) }
                    return@withLock
                }
                val ok = History.prefs.setKey(target, raw)
                committedSeq.updateAndGet { maxOf(it, seq) }
                if (!ok) withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appCtx,
                        UiText.couldNotStoreApiKey,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // Simpan juga saat app ke background dan saat field di-dispose (bukan hanya blur).
    DisposableEffect(engine, lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                visible = false
                commit()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            commit()
        }
    }

    // Debounce: simpan otomatis sesudah berhenti mengetik ~500ms.
    LaunchedEffect(engine, textState.value) {
        delay(500)
        commit(textState.value)
    }

    // Sinkronkan bila key berubah dari luar saat field tidak fokus.
    val externalKey = prefs.keyOf(engine)
    LaunchedEffect(engine, externalKey) {
        if (!focused && commitSeq.get() == committedSeq.get() &&
            externalKey != textState.value
        ) {
            textState.value = externalKey
        }
    }

    OutlinedTextField(
        value = textState.value,
        onValueChange = { textState.value = it },
        label = { Text("API key", fontSize = 12.sp) },
        placeholder = { Text(engine.keyHint, fontSize = 12.sp) },
        leadingIcon = {
            Icon(Icons.Rounded.Key, null, tint = TextLow, modifier = Modifier.size(18.dp))
        },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            autoCorrectEnabled = false
        ),
        keyboardActions = KeyboardActions(onDone = {
            commit()
            focusManager.clearFocus()
        }),
        trailingIcon = {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        visible = !visible
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (visible) UiText.apiKeyHide else UiText.apiKeyShow,
                    color = VioletSoft,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        },
        modifier = modifier.onFocusChanged {
            focused = it.isFocused
            if (!it.isFocused) commit()
        }
    )
}
