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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import id.notula.app.core.UiStrings

/** Dialog untuk mengganti/memberi nama pembicara pada satu baris transkrip. */
@Composable
fun SpeakerRenameDialog(
    initial: String,
    genderHint: String?,
    hasVoiceSample: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial) }
    val profiles by History.voices.profiles.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiStrings.s204) },
        text = {
            Column {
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
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        profiles.take(4).forEach { p ->
                            Text(
                                p.name,
                                color = VioletSoft, fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Violet.copy(alpha = 0.14f))
                                    .border(1.dp, Violet.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                                    .clickable { name = p.name }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                if (!hasVoiceSample) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        UiStrings.s259 +
                            UiStrings.s340,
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
                onClick = { if (name.isNotBlank()) onConfirm(name) },
                enabled = name.isNotBlank()
            ) { Text(UiStrings.s279, color = VioletSoft) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiStrings.s029) } },
        containerColor = Surface1
    )
}

/** Kelola profil suara + unduh model pengenal + rekam sampel baru. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeakerSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val profiles by History.voices.profiles.collectAsStateWithLifecycle()
    val voiceIssue by History.voices.issue.collectAsStateWithLifecycle()
    val voiceReady by History.voices.ready.collectAsStateWithLifecycle()
    val progress by SpeakerModel.progress.collectAsStateWithLifecycle()
    val sessionStatus by SessionBus.status.collectAsStateWithLifecycle()
    val fileBusy by id.notula.app.stt.FileJob.state.collectAsStateWithLifecycle()
    val guardOwned by id.notula.app.core.SessionGuard.owned.collectAsStateWithLifecycle()
    val captureBusy = guardOwned ||
        sessionStatus == CaptureStatus.RUNNING ||
        sessionStatus == CaptureStatus.STARTING ||
        sessionStatus == CaptureStatus.STOPPING || fileBusy.active
    var installed by remember { mutableStateOf(SpeakerModel.installed(ctx)) }
    var recording by remember { mutableStateOf(false) }
    var pendingEmb by remember { mutableStateOf<FloatArray?>(null) }
    var pendingGender by remember { mutableStateOf<String?>(null) }
    var pendingName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var rev by remember { mutableIntStateOf(0) }
    var pendingDelete by remember { mutableStateOf<VoiceProfile?>(null) }
    var confirmDiscardProfiles by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(progress.done) {
        if (progress.done) {
            installed = SpeakerModel.installed(ctx)
            Toast.makeText(ctx, UiStrings.s199, Toast.LENGTH_SHORT).show()
        }
    }

    fun startRecording() {
        if (captureBusy) {
            Toast.makeText(
                ctx,
                UiStrings.s110,
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(ctx, UiStrings.s039, Toast.LENGTH_SHORT).show()
            return
        }
        val mem = MemoryGuard.info(ctx)
        if (mem.availMb < 450) {
            Toast.makeText(
                ctx,
                UiText.lowRamForEnroll(mem.availMb),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (!SpeakerModel.installed(ctx)) {
            Toast.makeText(ctx, UiStrings.s326, Toast.LENGTH_SHORT).show()
            return
        }
        recording = true
        pendingEmb = null
        scope.launch {
            val pcm = runCatching { recordSample(5) }.getOrNull()
            recording = false
            if (pcm == null) {
                Toast.makeText(ctx, UiStrings.s089, Toast.LENGTH_SHORT).show()
                return@launch
            }
            // Tolak sampel sunyi/terlalu pelan: embedding sunyi tetap terbentuk
            // dan akan mencemari profil. Ukur energi suara asli.
            var sumSq = 0.0
            for (v in pcm) sumSq += v.toDouble() * v
            val rms = kotlin.math.sqrt(sumSq / pcm.size.coerceAtLeast(1))
            android.util.Log.d("SpeakerSheet", "record rms=$rms")
            if (rms < 0.004) {
                Toast.makeText(
                    ctx,
                    UiStrings.s284,
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            val guess = withContext(Dispatchers.Default) {
                runCatching { SpeakerIdentifier(ctx).use { it.identify(pcm) } }.getOrNull()
            }
            val emb = guess?.emb
            if (emb == null) {
                Toast.makeText(ctx, UiStrings.s285, Toast.LENGTH_SHORT)
                    .show()
                return@launch
            }
            pendingEmb = emb
            pendingGender = guess.profile?.gender ?: guess.gender
            pendingName = guess.profile?.name ?: guess.name.orEmpty()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(UiStrings.s237, color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                UiStrings.s064 +
                    UiStrings.s335,
                color = TextLow, fontSize = 11.5.sp, lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))

            if (!installed) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Surface2)
                        .border(1.dp, Line, RoundedCornerShape(13.dp))
                        .clickable(enabled = !progress.active) {
                            if (id.notula.app.core.SessionGuard.isBusy()) {
                                Toast.makeText(ctx, UiStrings.s109, Toast.LENGTH_SHORT).show()
                            } else {
                                SpeakerModel.download(ctx)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Download, null, tint = VioletSoft, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (progress.active) UiText.downloadingModel((progress.fraction * 100).toInt())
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
                            progress = { progress.fraction },
                            modifier = Modifier.size(20.dp),
                            color = VioletSoft, trackColor = Surface3, strokeWidth = 2.dp
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            } else if (pendingEmb == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Mint.copy(alpha = 0.10f))
                        .border(1.dp, Mint.copy(alpha = 0.35f), RoundedCornerShape(13.dp))
                        .clickable(enabled = !recording && !captureBusy) { startRecording() }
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
                                captureBusy -> UiStrings.s311
                                else -> UiStrings.s063
                            },
                            color = if (captureBusy) TextMid else TextHigh,
                            fontSize = 12.5.sp, fontWeight = FontWeight.Medium
                        )
                        Text(
                            when {
                                recording -> UiStrings.s317
                                captureBusy -> UiStrings.s110
                                else -> UiStrings.s247
                            },
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    if (recording) {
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
                        onValueChange = { pendingName = it.take(40) },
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            UiStrings.s279,
                            color = Color(0xFF0B0B12), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(11.dp))
                                .background(Violet)
                                .clickable(enabled = voiceReady && pendingName.isNotBlank() && !busy) {
                                    val emb = pendingEmb ?: return@clickable
                                    val name = pendingName
                                    busy = true
                                    scope.launch {
                                        val ok = runCatching {
                                            History.voices.enroll(name, pendingGender ?: "?", emb)
                                        }.getOrNull() != null
                                        busy = false
                                        if (ok) {
                                            pendingEmb = null
                                            pendingName = ""
                                            rev++
                                        }
                                        Toast.makeText(
                                            ctx,
                                            if (ok) UiStrings.s238 else UiStrings.s088,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                        Text(
                            UiStrings.s320,
                            color = TextMid, fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(11.dp))
                                .background(Surface1)
                                .clickable {
                                    pendingEmb = null
                                    startRecording()
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            if (!voiceReady && voiceIssue == null) {
                Spacer(Modifier.height(10.dp))
                Text(UiText.voiceProfilesLoading, color = TextLow, fontSize = 11.sp)
            }
            voiceIssue?.let { issue ->
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Coral.copy(alpha = 0.10f))
                        .border(1.dp, Coral.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Text(UiText.voiceProfilesRecoveryTitle, color = Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when (issue) {
                            VoiceStore.Issue.LEGACY_MIGRATION_FAILED -> UiText.voiceProfilesLegacyFailed
                            VoiceStore.Issue.DECRYPT_FAILED -> UiText.voiceProfilesDecryptFailed
                            VoiceStore.Issue.WRITE_FAILED -> UiText.voiceProfilesWriteFailed
                        },
                        color = TextMid, fontSize = 11.sp, lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(UiText.voiceProfilesRecoveryBlocked, color = Coral, fontSize = 10.5.sp, lineHeight = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            UiText.voiceProfilesRetry,
                            color = VioletSoft, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(Violet.copy(alpha = 0.16f))
                                .clickable {
                                    scope.launch {
                                        val ok = runCatching { History.voices.retryRecovery() }.getOrDefault(false)
                                        if (!ok) Toast.makeText(ctx, UiText.voiceProfilesWriteFailed, Toast.LENGTH_LONG).show()
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        Text(
                            UiText.voiceProfilesDeleteStored,
                            color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(Coral.copy(alpha = 0.12f))
                                .clickable { confirmDiscardProfiles = true }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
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
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .navigationBarsPadding()
                ) {
                    items(profiles, key = { it.id }) { p ->
                        ProfileRow(p, enabled = voiceReady) { pendingDelete = p }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }

    pendingDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(UiText.voiceProfileDeleteTitle) },
            text = {
                Column {
                    Text(profile.name, color = TextHigh, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(UiText.voiceProfileDeleteExplanation, color = TextMid, fontSize = 12.sp, lineHeight = 18.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        val ok = runCatching { History.voices.delete(profile.id) }.getOrDefault(false)
                        if (ok) rev++
                        else Toast.makeText(ctx, UiText.voiceProfileDeleteFailed, Toast.LENGTH_LONG).show()
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }

    if (confirmDiscardProfiles) {
        AlertDialog(
            onDismissRequest = { confirmDiscardProfiles = false },
            title = { Text(UiText.voiceProfilesDeleteStored) },
            text = { Text(UiText.voiceProfilesDeleteStoredConfirm, color = TextMid, fontSize = 12.sp, lineHeight = 18.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscardProfiles = false
                    scope.launch {
                        val ok = runCatching { History.voices.discardStoredProfiles() }.getOrDefault(false)
                        if (!ok) Toast.makeText(ctx, UiText.voiceProfileDeleteFailed, Toast.LENGTH_LONG).show()
                        else rev++
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardProfiles = false }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }
}

@Composable
private fun ProfileRow(p: VoiceProfile, enabled: Boolean = true, onDelete: () -> Unit) {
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
                    "${p.samples} sampel"
                ).joinToString(" · "),
                color = TextLow, fontSize = 10.5.sp
            )
        }
        Icon(
            Icons.Rounded.Close, UiStrings.s101,
            tint = TextLow,
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled) { onDelete() }
        )
    }
}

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
            .setBufferSizeInBytes(maxOf(min * 2, rate))
            .build()
    }.getOrNull() ?: return@withContext null
    if (rec.state != AudioRecord.STATE_INITIALIZED) {
        try { rec.release() } catch (_: Throwable) {}
        return@withContext null
    }
    val total = rate * seconds
    val out = ShortArray(total)
    var off = 0
    try {
        rec.startRecording()
        while (off < total) {
            val n = rec.read(out, off, minOf(min, total - off))
            if (n <= 0) break
            off += n
        }
    } catch (_: Throwable) {}
    try { rec.stop() } catch (_: Throwable) {}
    try { rec.release() } catch (_: Throwable) {}
    if (off < rate / 2) return@withContext null
    val f = FloatArray(off)
    for (i in 0 until off) f[i] = out[i] / 32768f
    f
}
