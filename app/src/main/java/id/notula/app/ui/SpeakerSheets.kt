package id.notula.app.ui

import id.notula.app.core.UiText
import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.notula.app.NotulaApp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.core.CaptureStatus
import id.notula.app.core.History
import id.notula.app.core.MemoryGuard
import id.notula.app.core.SessionBus
import id.notula.app.stt.SpeakerIdentifier
import id.notula.app.stt.SpeakerModel
import id.notula.app.stt.VoiceProfile
import id.notula.app.stt.VoiceStore
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.Surface3
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import id.notula.app.core.UiStrings

/** Dialog untuk mengganti/memberi nama pembicara pada satu baris transkrip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakerRenameDialog(
    initial: String,
    genderHint: String?,
    hasVoiceSample: Boolean,
    hasLinkedProfile: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val ctx = LocalContext.current
    var name by rememberSaveable { mutableStateOf(initial) }
    val profiles by History.voices.profiles.collectAsStateWithLifecycle()
    val speakerModelInstalled by produceState<Boolean?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            runCatching { SpeakerModel.installed(ctx) }.getOrDefault(false)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiStrings.s204) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    UiStrings.s041,
                    color = TextLow, fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    singleLine = true,
                    placeholder = { Text(UiStrings.s339, fontSize = 13.sp) },
                    shape = RoundedCornerShape(13.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet,
                        unfocusedBorderColor = Line,
                        focusedContainerColor = Surface2,
                        unfocusedContainerColor = Surface2
                    )
                )
                if (profiles.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(UiStrings.s239, color = TextMid, fontSize = 11.sp)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        profiles.forEach { p ->
                            Box(
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Violet.copy(alpha = 0.14f))
                                    .border(1.dp, Violet.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                                    .clickable(role = Role.Button) { name = p.name }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    p.name,
                                    color = VioletSoft, fontSize = 11.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (!hasVoiceSample) {
                    Spacer(Modifier.height(10.dp))
                    val text = if (speakerModelInstalled == false) {
                        UiStrings.s259 + UiStrings.s340
                    } else if (hasLinkedProfile) {
                        UiText.renameLinkedNote
                    } else {
                        UiText.renameShortSampleNote
                    }
                    Text(
                        text,
                        color = Coral, fontSize = 10.5.sp, lineHeight = 15.sp
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        UiStrings.s027,
                        color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
                    )
                }
                VoiceStore.label(genderHint)?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(UiStrings.s361.format(it), color = TextLow, fontSize = 10.5.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) { Text(UiStrings.s279) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiStrings.s029) } },
        containerColor = Surface1
    )
}

/** Penanda enrollment sukses agar draf saveable tidak tersisa setelah rotasi. */
private object SpeakerEnrollGuard {
    data class Saved(val emb: String, val gender: String?, val name: String)
    data class Draft(
        val emb: String? = null,
        val gender: String? = null,
        val name: String = "",
        val edited: Boolean = false
    )
    /** Save yang sedang berjalan (bertahan lintas rotasi). */
    val saving = MutableStateFlow<Saved?>(null)
    /** Draf sampel/ nama (bertahan lintas rotasi, dibersihkan setelah sukses/tutup). */
    val draft = MutableStateFlow(Draft())
}

/** Kelola profil suara + unduh model pengenal + rekam sampel baru. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeakerSheet(
    onDismiss: () -> Unit,
    onRequestPermission: ((String) -> Unit)? = null
) {
    val ctx = LocalContext.current
    val appCtx = remember(ctx) { ctx.applicationContext }
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val profiles by History.voices.profiles.collectAsStateWithLifecycle()
    val progress by SpeakerModel.progress.collectAsStateWithLifecycle()
    val sessionStatus by SessionBus.status.collectAsStateWithLifecycle()
    val fileBusy by id.notula.app.stt.FileJob.state.collectAsStateWithLifecycle()
    val localCount by id.notula.app.core.SessionGuard.localCountFlow
        .collectAsStateWithLifecycle()
    val captureBusy = sessionStatus == CaptureStatus.RUNNING ||
        sessionStatus == CaptureStatus.STARTING ||
        sessionStatus == CaptureStatus.STOPPING || fileBusy.active
    var installed by remember { mutableStateOf<Boolean?>(null) }
    var recording by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var analyzing by remember { mutableStateOf(false) }
    val localBusy = localCount > 0 && !recording && !analyzing
    val busyAny = captureBusy || localBusy
    val savingKey by SpeakerEnrollGuard.saving.collectAsStateWithLifecycle()
    val draftState by SpeakerEnrollGuard.draft.collectAsStateWithLifecycle()
    val savingInFlight = savingKey != null
    // Embedding/gender/name disimpan di StateFlow singleton agar rekaman 5
    // detik tidak hilang saat rotasi dan bisa dibersihkan dari appScope.
    val pendingEmbB64 = draftState.emb
    val pendingGender = draftState.gender
    val pendingName = draftState.name
    val pendingEmb: FloatArray? = remember(pendingEmbB64) {
        VoiceStore.decodeEmb(pendingEmbB64)
    }
    var busy by remember { mutableStateOf(false) }
    var deleteProfile by remember { mutableStateOf<VoiceProfile?>(null) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        installed = withContext(Dispatchers.IO) { SpeakerModel.installed(appCtx) }
    }

    // Konsumsi flag done: toast hanya pada transisi selesai saat sheet
    // terbuka, bukan tiap sheet dibuka ulang setelah unduhan lama selesai.
    var doneToastShown by remember { mutableStateOf(progress.done) }
    androidx.compose.runtime.LaunchedEffect(progress.done) {
        if (progress.done) {
            installed = withContext(Dispatchers.IO) { SpeakerModel.installed(appCtx) }
            if (!doneToastShown && installed == true) {
                doneToastShown = true
                Toast.makeText(appCtx, UiStrings.s199, Toast.LENGTH_SHORT).show()
            }
        } else {
            doneToastShown = false
        }
    }

    fun startRecording() {
        val session = SessionBus.status.value
        if (session == CaptureStatus.RUNNING || session == CaptureStatus.STARTING ||
            session == CaptureStatus.STOPPING ||
            id.notula.app.stt.FileJob.state.value.active
        ) {
            Toast.makeText(
                appCtx,
                UiStrings.s110,
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            if (onRequestPermission != null) {
                onRequestPermission(Manifest.permission.RECORD_AUDIO)
            } else {
                Toast.makeText(appCtx, UiStrings.s039, Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (id.notula.app.core.SessionGuard.localCountFlow.value > 0) {
            Toast.makeText(appCtx, UiText.busyWaiting, Toast.LENGTH_SHORT).show()
            return
        }
        val mem = MemoryGuard.info(appCtx)
        if (mem.availMb < 450) {
            Toast.makeText(
                appCtx,
                UiText.lowRamForEnroll(mem.availMb),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (recording || analyzing || starting ||
            SpeakerEnrollGuard.saving.value != null
        ) return
        starting = true
        scope.launch {
            if (!id.notula.app.core.SessionGuard.tryEnterLocal()) {
                starting = false
                Toast.makeText(appCtx, UiText.busyWaiting, Toast.LENGTH_SHORT).show()
                return@launch
            }
            recording = true
            try {
                val installedNow = withContext(Dispatchers.IO) {
                    runCatching { SpeakerModel.installed(appCtx) }.getOrDefault(false)
                }
                if (!installedNow) {
                    installed = false
                    Toast.makeText(appCtx, UiStrings.s326, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val pcm = try {
                    recordSample(5)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    null
                }
                recording = false
                analyzing = true
                if (pcm == null) {
                    Toast.makeText(appCtx, UiStrings.s089, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                // Tolak sampel sunyi/terlalu pelan dan hitung RMS off-main.
                val rms = withContext(Dispatchers.Default) {
                    var sumSq = 0.0
                    for (v in pcm) sumSq += v.toDouble() * v
                    kotlin.math.sqrt(sumSq / pcm.size.coerceAtLeast(1))
                }
                if (rms < 0.004) {
                    Toast.makeText(appCtx, UiStrings.s284, Toast.LENGTH_LONG).show()
                    return@launch
                }
                val guess = withContext(Dispatchers.Default) {
                    try {
                        SpeakerIdentifier(appCtx).use { it.identify(pcm) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        null
                    }
                }
                if (guess == null) {
                    Toast.makeText(appCtx, UiStrings.s285, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val emb = guess.emb
                if (emb == null) {
                    Toast.makeText(appCtx, UiStrings.s285, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val cur = SpeakerEnrollGuard.draft.value
                // Jangan prefill label generik "Suara Wanita/Pria" sebagai nama
                // profil; hanya profil terdaftar yang boleh diisi otomatis.
                // Nama yang sudah diketik pengguna tidak boleh ditimpa.
                val keepName = cur.edited && cur.name.isNotBlank()
                SpeakerEnrollGuard.draft.value = SpeakerEnrollGuard.Draft(
                    emb = VoiceStore.encodeEmb(emb),
                    gender = guess.profile?.gender ?: guess.gender,
                    name = if (keepName) cur.name else guess.profile?.name.orEmpty(),
                    edited = keepName
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                recording = false
                starting = false
                analyzing = false
                id.notula.app.core.SessionGuard.exitLocal()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (SpeakerEnrollGuard.saving.value == null) {
                SpeakerEnrollGuard.draft.value = SpeakerEnrollGuard.Draft()
            }
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .imePadding()
                .navigationBarsPadding()
        ) {
            Text(UiStrings.s237, color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                UiStrings.s064 +
                    UiStrings.s335,
                color = TextLow, fontSize = 11.5.sp, lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))

            if (installed == false) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Surface2)
                        .border(1.dp, Line, RoundedCornerShape(13.dp))
                        .clickable(enabled = !progress.active, role = Role.Button) {
                            if (id.notula.app.core.SessionGuard.isBusy()) {
                                Toast.makeText(appCtx, UiStrings.s109, Toast.LENGTH_SHORT).show()
                            } else {
                                SpeakerModel.download(appCtx)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Download, null, tint = VioletSoft, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (progress.active) UiText.downloadingModel((progress.fraction.coerceIn(0f, 1f) * 100).roundToInt())
                            else UiStrings.s325,
                            color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium
                        )
                        Text(
                            progress.error ?: UiStrings.s263,
                            color = if (progress.error != null) Coral else TextLow,
                            fontSize = 10.5.sp
                        )
                    }
                    if (progress.active) {
                        CircularProgressIndicator(
                            progress = { progress.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.size(20.dp),
                            color = VioletSoft, trackColor = Surface3, strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(min = 48.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Coral.copy(alpha = 0.12f))
                                .clickable(role = Role.Button) { SpeakerModel.cancel() }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(UiStrings.s029, color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            } else if (pendingEmb == null || recording || analyzing || starting) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Mint.copy(alpha = 0.10f))
                        .border(1.dp, Mint.copy(alpha = 0.35f), RoundedCornerShape(13.dp))
                        .clickable(
                            enabled = installed == true && !recording && !starting &&
                                !busyAny && !analyzing,
                            role = Role.Button
                        ) { startRecording() }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (recording) Icons.Rounded.Mic else Icons.Rounded.Person, null,
                        tint = Mint, modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                recording -> UiStrings.s178
                                analyzing -> UiStrings.s168
                                captureBusy || localBusy -> UiStrings.s311
                                else -> UiStrings.s063
                            },
                            color = if (busyAny) TextMid else TextHigh,
                            fontSize = 12.5.sp, fontWeight = FontWeight.Medium
                        )
                        Text(
                            when {
                                recording -> UiStrings.s317
                                analyzing -> UiStrings.s167
                                captureBusy -> UiStrings.s110
                                localBusy -> UiText.busyWaiting
                                else -> UiStrings.s247
                            },
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    if (recording || analyzing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Mint, trackColor = Surface3, strokeWidth = 2.dp
                        )
                    }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Surface2)
                        .border(1.dp, Violet.copy(alpha = 0.45f), RoundedCornerShape(13.dp))
                        .padding(12.dp)
                ) {
                    Text(UiStrings.s260, color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pendingName,
                        onValueChange = {
                            SpeakerEnrollGuard.draft.value =
                                SpeakerEnrollGuard.draft.value.copy(
                                    name = it.take(40), edited = true
                                )
                        },
                        enabled = !recording && !analyzing && !starting && !busy &&
                            !savingInFlight,
                        singleLine = true,
                        label = { Text(UiStrings.s204, fontSize = 12.sp) },
                        placeholder = { Text(UiStrings.s338, fontSize = 13.sp) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Violet,
                            unfocusedBorderColor = Line,
                            focusedContainerColor = Surface1,
                            unfocusedContainerColor = Surface1
                        )
                    )
                    VoiceStore.label(pendingGender)?.let {
                        Spacer(Modifier.height(5.dp))
                        Text(UiStrings.s362.format(it), color = TextLow, fontSize = 10.5.sp)
                    }
                    Spacer(Modifier.height(9.dp))
                    val canSave = pendingName.isNotBlank() && !busy && !recording &&
                        !starting && !analyzing && !busyAny && !savingInFlight
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(min = 48.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (canSave) Violet else Surface1)
                                .clickable(enabled = canSave, role = Role.Button) {
                                    val emb = pendingEmb ?: return@clickable
                                    val name = pendingName.trim()
                                    if (name.isBlank()) return@clickable
                                    val embKey = pendingEmbB64.orEmpty()
                                    val genderKey = pendingGender
                                    val savedKey = SpeakerEnrollGuard.Saved(
                                        embKey, genderKey, name
                                    )
                                    if (!SpeakerEnrollGuard.saving.compareAndSet(null, savedKey)) {
                                        return@clickable
                                    }
                                    busy = true
                                    NotulaApp.appScope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching {
                                                History.voices.enroll(name, genderKey ?: "?", emb) != null
                                            }.getOrDefault(false)
                                        }
                                        withContext(Dispatchers.Main) {
                                            if (SpeakerEnrollGuard.saving.value == savedKey) {
                                                SpeakerEnrollGuard.saving.value = null
                                            }
                                            busy = false
                                            if (ok) {
                                                val cur = SpeakerEnrollGuard.draft.value
                                                if (cur.emb == savedKey.emb &&
                                                    cur.gender == savedKey.gender &&
                                                    cur.name.trim() == savedKey.name
                                                ) {
                                                    SpeakerEnrollGuard.draft.value =
                                                        SpeakerEnrollGuard.Draft()
                                                }
                                            }
                                            Toast.makeText(
                                                appCtx,
                                                if (ok) UiStrings.s238 else UiStrings.s088,
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                UiStrings.s279,
                                color = if (canSave) Color(0xFF0B0B12) else TextLow,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(min = 48.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(Surface1)
                                .clickable(
                                    enabled = installed == true && !busy && !recording &&
                                        !starting && !analyzing && !busyAny && !savingInFlight,
                                    role = Role.Button
                                ) { startRecording() }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                UiStrings.s320,
                                color = if (busy || recording || starting ||
                                    analyzing || busyAny || savingInFlight
                                ) TextLow else TextMid,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                UiText.savedProfiles(profiles.size),
                color = TextMid, fontSize = 12.sp
            )
            Spacer(Modifier.height(6.dp))
            if (profiles.isEmpty()) {
                Text(
                    UiStrings.s034 +
                        UiStrings.s337,
                    color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
                )
            } else {
                Column(Modifier.fillMaxWidth()) {
                    profiles.forEach { p ->
                        ProfileRow(p) { deleteProfile = p }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }

    deleteProfile?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteProfile = null },
            title = { Text(UiStrings.s099) },
            text = {
                Text(
                    UiText.deleteVoiceProfileConfirm(p.name)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteProfile = null
                    NotulaApp.appScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { History.voices.delete(p.id) }.getOrDefault(false)
                        }
                        if (!ok) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    appCtx, UiText.deleteProfileFailed, Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { deleteProfile = null }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }
}

@Composable
private fun ProfileRow(p: VoiceProfile, onDelete: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Surface2.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(
                    when (p.gender) {
                        "W" -> Violet.copy(alpha = 0.20f)
                        "M" -> Mint.copy(alpha = 0.16f)
                        else -> Surface3
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Person, null,
                tint = when (p.gender) {
                    "W" -> VioletSoft
                    "M" -> Mint
                    else -> TextMid
                },
                modifier = Modifier.size(15.dp)
            )
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            Text(
                listOfNotNull(
                    VoiceStore.label(p.gender),
                    UiText.samplesCount(p.samples)
                ).joinToString(" · "),
                color = TextLow, fontSize = 10.5.sp
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Rounded.Close, UiStrings.s101 + " " + p.name,
                tint = TextLow,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.InternalCoroutinesApi::class)
@SuppressLint("MissingPermission")
private suspend fun recordSample(seconds: Int): FloatArray? = withContext(Dispatchers.IO) {
    val rate = 16000
    val min = AudioRecord.getMinBufferSize(
        rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
    )
    if (min <= 0) return@withContext null
    val rec = runCatching {
        AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(min * 2, rate * 2))
            .build()
    }.getOrNull() ?: return@withContext null
    if (rec.state != AudioRecord.STATE_INITIALIZED) {
        runCatching { rec.release() }
        return@withContext null
    }
    val total = rate * seconds
    val out = ShortArray(total)
    var off = 0
    val recLock = Any()
    var started = false
    var released = false
    // Sheet ditutup -> coroutine dibatalkan -> stop() membuka read() yang
    // blocking; recLock menjaga stop/start/release tidak balapan.
    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion(
        onCancelling = true
    ) { cause ->
        if (cause != null) {
            // Callback bisa berjalan di Main; jangan blok UI dengan stop().
            runCatching {
                Thread({
                    synchronized(recLock) {
                        if (started && !released) runCatching { rec.stop() }
                    }
                }, "notula-rec-cancel").apply { isDaemon = true }.start()
            }
        }
    }
    try {
        runCatching {
            var startFailed = false
            synchronized(recLock) {
                if (!isActive) {
                    released = true
                    runCatching { rec.release() }
                    return@withContext null
                }
                try {
                    rec.startRecording()
                    started = true
                } catch (t: Throwable) {
                    startFailed = true
                }
            }
            if (startFailed) return@withContext null
            val chunkShorts = (min / 2).coerceAtLeast(1)
            while (off < total && isActive) {
                val n = rec.read(out, off, minOf(chunkShorts, total - off))
                if (n <= 0) break
                off += n
            }
        }
    } finally {
        cancelHandle?.dispose()
        synchronized(recLock) {
            if (!released) {
                released = true
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }
    }
    if (!isActive || off < rate) return@withContext null
    val f = FloatArray(off)
    for (i in 0 until off) f[i] = out[i] / 32768f
    f
}
