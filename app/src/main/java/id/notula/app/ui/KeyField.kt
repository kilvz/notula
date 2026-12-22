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
import id.notula.app.core.PrefsStore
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
private val KEY_DIRTY =
    java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicBoolean>()
private val KEY_CLEAR_EPOCHS =
    java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicLong>()
private val KEY_EDIT_KEY_EPOCHS =
    java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicInteger>()
private val KEY_IN_FLIGHT =
    java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicInteger>()
private val KEY_USER_EDITS =
    java.util.concurrent.ConcurrentHashMap<Engine, java.util.concurrent.atomic.AtomicLong>()
private data class PendingDraft(val editGen: Long, val clearEpoch: Long, val raw: String)
private val KEY_PENDING_DRAFTS =
    java.util.concurrent.ConcurrentHashMap<Engine, PendingDraft>()
private val KEY_STATE_LOCKS =
    java.util.concurrent.ConcurrentHashMap<Engine, Any>()
private fun stateLock(engine: Engine) = KEY_STATE_LOCKS.computeIfAbsent(engine) { Any() }

private fun dirtyFlag(engine: Engine) = KEY_DIRTY.computeIfAbsent(engine) {
    java.util.concurrent.atomic.AtomicBoolean(false)
}
private fun clearEpoch(engine: Engine) = KEY_CLEAR_EPOCHS.computeIfAbsent(engine) {
    java.util.concurrent.atomic.AtomicLong(0)
}
private fun editKeyEpoch(engine: Engine) = KEY_EDIT_KEY_EPOCHS.computeIfAbsent(engine) {
    java.util.concurrent.atomic.AtomicInteger(0)
}
private fun inFlight(engine: Engine) = KEY_IN_FLIGHT.computeIfAbsent(engine) {
    java.util.concurrent.atomic.AtomicInteger(0)
}
private fun userEdits(engine: Engine) = KEY_USER_EDITS.computeIfAbsent(engine) {
    java.util.concurrent.atomic.AtomicLong(0)
}

/** Generasi suntingan pengguna untuk engine (dipakai mendeteksi edit saat commit origin). */
fun apiKeyEditGeneration(engine: Engine): Long = userEdits(engine).get()

/** Ikat ulang draf yang diketik saat origin berubah ke epoch kunci origin baru. */
fun rebindApiKeyDraftEpoch(engine: Engine) {
    editKeyEpoch(engine).set(History.prefs.keyWriteEpoch(engine))
    synchronized(stateLock(engine)) {
        KEY_PENDING_DRAFTS[engine]?.let { pending ->
            KEY_PENDING_DRAFTS[engine] =
                pending.copy(clearEpoch = clearEpoch(engine).get())
        }
    }
}

/** Selesaikan draf yang baru tersimpan secara atomik terhadap onValueChange. */
private fun clearPendingIfSaved(
    engine: Engine,
    raw: String,
    epoch: Long,
    editGen: Long,
    expectedText: String? = null
): Boolean = synchronized(stateLock(engine)) {
    val pending = KEY_PENDING_DRAFTS[engine] ?: return false
    if (pending.raw != raw || pending.editGen != editGen ||
        pending.clearEpoch != epoch
    ) return false
    if (clearEpoch(engine).get() != epoch || userEdits(engine).get() != editGen) {
        return false
    }
    if (expectedText != null && expectedText != raw) return false
    KEY_PENDING_DRAFTS.remove(engine, pending)
    dirtyFlag(engine).set(false)
    true
}

/** Batalkan commit key yang sedang antre karena origin server akan berubah. */
fun markOriginChangeInFlight(engine: Engine) {
    synchronized(stateLock(engine)) {
        clearEpoch(engine).incrementAndGet()
    }
}

/** Batalkan tulisan antre milik engine dan kosongkan field (dipanggil di Main). */
fun clearApiKeyDraftSync(engine: Engine) {
    val seq = KEY_COMMIT_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }.incrementAndGet()
    KEY_COMMITTED_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }.updateAndGet { maxOf(it, seq) }
    // Programatik: bukan suntingan pengguna, jadi jangan pernah memicu
    // commit("") tertunda dari blur/lifecycle/debounce.
    synchronized(stateLock(engine)) {
        clearEpoch(engine).incrementAndGet()
        dirtyFlag(engine).set(false)
        KEY_PENDING_DRAFTS.remove(engine)
        KEY_LIVE_STATES[engine]?.second?.value = ""
    }
}

/**
 * Tulis draf API key saat ini secara langsung (IO) sebelum ModelPicker
 * membuka request, agar key baru tidak tertinggal debounce 500 ms.
 */
suspend fun flushApiKey(engine: Engine): Boolean {
    val (epochNow, pendingNow) = synchronized(stateLock(engine)) {
        clearEpoch(engine).get() to KEY_PENDING_DRAFTS[engine]
    }
    // Draf sudah diinvalidasi (origin berubah) tapi belum dibersihkan: jangan
    // fallback ke teks live lama dan jangan simpan ke origin baru.
    if (pendingNow != null && pendingNow.clearEpoch != epochNow) return true
    val liveState = KEY_LIVE_STATES[engine]?.second
    val raw = pendingNow?.raw ?: liveState?.value ?: return true
    val editGen = pendingNow?.editGen ?: userEdits(engine).get()
    val dirty = dirtyFlag(engine)
    val epoch = epochNow
    val seq = KEY_COMMIT_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }.incrementAndGet()
    val committed = KEY_COMMITTED_SEQS.computeIfAbsent(engine) {
        java.util.concurrent.atomic.AtomicLong(0)
    }
    val mutex = KEY_COMMIT_LOCKS.computeIfAbsent(engine) { Mutex() }
    val flight = inFlight(engine)
    flight.incrementAndGet()
    try {
    return mutex.withLock {
        if (seq <= committed.get()) return@withLock true
        if (clearEpoch(engine).get() != epoch) return@withLock true
        if (!dirty.get()) {
            committed.updateAndGet { maxOf(it, seq) }
            return@withLock true
        }
        // Dibaca di dalam mutex: commit kosong sebelumnya bisa saja baru
        // memajukan epoch milik field ini; perubahan origin eksternal tidak
        // memajukan editKeyEpoch sehingga tetap terdeteksi STALE_EPOCH.
        val keyEpoch = editKeyEpoch(engine).get()
        if (!History.prefs.keyLoadFailed() &&
            raw.trim() == History.prefs.prefs.keyOf(engine)
        ) {
            committed.updateAndGet { maxOf(it, seq) }
            clearPendingIfSaved(engine, raw, epoch, editGen)
            true
        } else {
            val result = History.prefs.setKey(engine, raw, keyEpoch)
            when (result.status) {
                PrefsStore.SetKeyStatus.SAVED -> {
                    committed.updateAndGet { maxOf(it, seq) }
                    // Tulis kosong milik field ini menaikkan epoch; majukan
                    // editKeyEpoch agar ketikan baru selama IO tidak basi.
                    editKeyEpoch(engine).compareAndSet(keyEpoch, result.epoch)
                    clearPendingIfSaved(engine, raw, epoch, editGen)
                    true
                }
                PrefsStore.SetKeyStatus.STALE_EPOCH -> {
                    if (clearEpoch(engine).get() != epoch) return@withLock true
                    // Draf untuk origin/state kunci lama: jangan diam-diam
                    // dibuang; biarkan tetap di field dan laporkan gagal.
                    false
                }
                PrefsStore.SetKeyStatus.FAILED -> {
                    if (clearEpoch(engine).get() != epoch) return@withLock true
                    false
                }
            }
        }
    }
    } finally {
        flight.decrementAndGet()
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
    val textState = remember(engine) {
        val initial = synchronized(stateLock(engine)) {
            val epoch = clearEpoch(engine).get()
            KEY_PENDING_DRAFTS[engine]?.takeIf { it.clearEpoch == epoch }?.raw
        }
        mutableStateOf(initial ?: prefs.keyOf(engine))
    }
    var visible by remember(engine) { mutableStateOf(false) }
    var focused by remember(engine) { mutableStateOf(false) }
    // Hanya suntingan pengguna yang memicu debounce; perubahan programatik
    // (clearApiKeyDraftSync / sinkronisasi eksternal) tidak boleh commit ulang.
    var editSeq by remember(engine) { mutableStateOf(0L) }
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
        val dirty = dirtyFlag(target)
        val snap = synchronized(stateLock(target)) {
            val gen = userEdits(target).get()
            val epoch = clearEpoch(target).get()
            val pending = KEY_PENDING_DRAFTS[target]
            if (!dirty.get() || pending == null || pending.raw != raw ||
                pending.editGen != gen || pending.clearEpoch != epoch
            ) null else Triple(epoch, gen, pending)
        }
        // Hanya suntingan pengguna yang valid untuk epoch saat ini yang boleh
        // ditulis; draf yang sudah diinvalidasi tidak boleh dikirim.
        if (snap == null) return
        val epoch = snap.first
        val editGen = snap.second
        // Jangan ada fast-path tanpa menaikkan seq: revert A → B → A harus
        // membatalkan penulisan B yang masih antre.
        val seq = commitSeq.incrementAndGet()
        val appCtx = ctx.applicationContext
        val flight = inFlight(target)
        flight.incrementAndGet()
        // Enkripsi Keystore tidak boleh di main thread; urutan commit dijaga
        // agar nilai lama yang terlambat tidak menimpa nilai terbaru.
        NotulaApp.appScope.launch(Dispatchers.IO) {
            try {
            commitMutex.withLock {
                if (seq <= committedSeq.get()) return@withLock
                if (clearEpoch(target).get() != epoch) return@withLock
                if (!dirty.get()) {
                    committedSeq.updateAndGet { maxOf(it, seq) }
                    return@withLock
                }
                val keyEpoch = editKeyEpoch(target).get()
                if (!History.prefs.keyLoadFailed() &&
                    raw.trim() == History.prefs.prefs.keyOf(target)
                ) {
                    committedSeq.updateAndGet { maxOf(it, seq) }
                    clearPendingIfSaved(target, raw, epoch, editGen, textState.value)
                    return@withLock
                }
                var showError = false
                val result = History.prefs.setKey(target, raw, keyEpoch)
                when (result.status) {
                    PrefsStore.SetKeyStatus.SAVED -> {
                        committedSeq.updateAndGet { maxOf(it, seq) }
                        editKeyEpoch(target).compareAndSet(keyEpoch, result.epoch)
                        clearPendingIfSaved(target, raw, epoch, editGen, textState.value)
                    }
                    PrefsStore.SetKeyStatus.STALE_EPOCH -> {
                        // Konteks berubah (origin/kunci dipulihkan): biarkan
                        // draf tampil & dirty. Jika pengguna sudah mengetik
                        // lagi (epoch edit maju), commit baru yang menangani.
                        if (clearEpoch(target).get() == epoch &&
                            editKeyEpoch(target).get() == keyEpoch
                        ) showError = true
                    }
                    PrefsStore.SetKeyStatus.FAILED -> {
                        if (clearEpoch(target).get() == epoch) showError = true
                    }
                }
                if (showError) withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appCtx,
                        UiText.couldNotStoreApiKey,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            } finally {
                flight.decrementAndGet()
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

    // Field baru dimulai dari prefs: tunggu commit onDispose lama selesai,
    // dan jangan sentuh bila pengguna sudah mengetik sejak mount.
    LaunchedEffect(engine) {
        val genAtMount = userEdits(engine).get()
        while (inFlight(engine).get() > 0) delay(16)
        commitMutex.withLock {
            if (userEdits(engine).get() != genAtMount) return@withLock
            synchronized(stateLock(engine)) {
                val epochBefore = clearEpoch(engine).get()
                val pendingDraft = KEY_PENDING_DRAFTS[engine]
                if (pendingDraft != null && pendingDraft.clearEpoch == epochBefore) {
                    // Draf yang gagal/tertunda tetap dipertahankan saat field
                    // di-scroll keluar lalu masuk kembali.
                    dirtyFlag(engine).set(true)
                    textState.value = pendingDraft.raw
                    return@withLock
                }
                if (pendingDraft != null && pendingDraft.clearEpoch != epochBefore) {
                    // Draf sudah diinvalidasi perubahan origin: buang agar tidak
                    // hidup kembali saat rebind/remount berikutnya.
                    KEY_PENDING_DRAFTS.remove(engine, pendingDraft)
                }
                val stored = History.prefs.prefs.keyOf(engine)
                val hadDirty = dirtyFlag(engine).get()
                val behind = commitSeq.get() > committedSeq.get()
                if (hadDirty || behind || textState.value.trim() != stored) {
                    dirtyFlag(engine).set(false)
                    committedSeq.updateAndGet { maxOf(it, commitSeq.get()) }
                    textState.value = stored
                    editKeyEpoch(engine).set(History.prefs.keyWriteEpoch(engine))
                }
            }
        }
    }

    // Debounce: simpan otomatis sesudah berhenti mengetik ~500ms.
    LaunchedEffect(engine, editSeq) {
        if (editSeq == 0L) return@LaunchedEffect
        delay(500)
        commit(textState.value)
    }

    // Sinkronkan bila key berubah dari luar saat field tidak fokus.
    val externalKey = prefs.keyOf(engine)
    LaunchedEffect(engine, externalKey, focused) {
        if (!focused && !dirtyFlag(engine).get() &&
            commitSeq.get() == committedSeq.get() &&
            externalKey != textState.value
        ) {
            textState.value = externalKey
        }
    }

    OutlinedTextField(
        value = textState.value,
        onValueChange = {
            val nextText = it.replace("\r", "").replace("\n", "")
            textState.value = nextText
            synchronized(stateLock(engine)) {
                val gen = userEdits(engine).incrementAndGet()
                val epoch = clearEpoch(engine).get()
                editKeyEpoch(engine).set(History.prefs.keyWriteEpoch(engine))
                dirtyFlag(engine).set(true)
                KEY_PENDING_DRAFTS[engine] = PendingDraft(gen, epoch, nextText)
            }
            editSeq++
        },
        label = { Text(UiText.apiKeyLabel, fontSize = 12.sp) },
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
