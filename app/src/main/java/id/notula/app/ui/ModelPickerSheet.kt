package id.notula.app.ui

import id.notula.app.core.UiText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.notula.app.core.Engine
import id.notula.app.stt.ApiModel
import id.notula.app.stt.ModelCatalog
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import id.notula.app.core.UiStrings

/**
 * Daftar model diambil langsung dari penyedia memakai API key pengguna.
 * Pengguna tinggal memilih; input manual tetap tersedia sebagai cadangan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    engine: Engine,
    apiKey: String,
    baseUrl: String,
    current: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf<List<ApiModel>>(emptyList()) }
    var manual by rememberSaveable(engine, baseUrl) { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(engine, apiKey, baseUrl, reload) {
        loading = true
        error = null
        notice = null
        val result = ModelCatalog.fetch(engine, apiKey, baseUrl)
        result.onSuccess { list ->
            if (list.isEmpty()) {
                notice = UiText.providerNoModels
                models = ModelCatalog.fallback(engine).distinctBy { it.id }
            } else {
                models = list.distinctBy { it.id }
            }
        }.onFailure { e ->
            error = e.message ?: UiStrings.s086
            models = ModelCatalog.fallback(engine).distinctBy { it.id }
        }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .imePadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(UiStrings.s231, color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(
                        UiStrings.s360.format(UiText.engineTitle(engine)),
                        color = TextLow, fontSize = 11.5.sp
                    )
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Surface2)
                        .clickable(
                            enabled = !loading,
                            role = Role.Button,
                            onClickLabel = UiStrings.s202
                        ) { if (!loading) reload++ },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Refresh, null,
                        tint = if (loading) TextLow else TextMid,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.Close, UiStrings.s315,
                        tint = TextMid, modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            when {
                loading -> Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 26.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = VioletSoft, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(UiStrings.s170, color = TextMid, fontSize = 12.5.sp)
                }

                else -> {
                    if (error != null) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .clip(RoundedCornerShape(12.dp))
                                .background(Amber.copy(alpha = 0.10f))
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.CloudOff, null, tint = Amber, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(UiStrings.s166, color = Amber, fontSize = 11.5.sp)
                                Text(error ?: "", color = TextLow, fontSize = 10.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    notice?.let { msg ->
                        Text(
                            msg,
                            color = Amber,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .padding(bottom = 8.dp)
                        )
                    }

                    LazyColumn(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 380.dp)
                            .selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        items(models, key = { it.id }) { model ->
                            ModelRow(model = model, selected = model.id == current) {
                                onSelect(model.id)
                                onDismiss()
                            }
                        }
                    }


                }
            }

            Spacer(Modifier.height(12.dp))
            DividerLine()
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = manual,
                onValueChange = { manual = it },
                label = { Text(UiStrings.s013, fontSize = 11.5.sp) },
                placeholder = { Text(current.ifBlank { engine.defaultModel.ifBlank { UiStrings.s013 } }, fontSize = 12.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = {
                    if (manual.isNotBlank()) {
                        onSelect(manual.trim())
                        onDismiss()
                    }
                }),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Violet,
                    unfocusedBorderColor = Line,
                    focusedContainerColor = Surface2,
                    unfocusedContainerColor = Surface2
                ),
                trailingIcon = {
                    if (manual.isNotBlank()) {
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(min = 48.dp)
                                .clickable(role = Role.Button) {
                                    onSelect(manual.trim())
                                    onDismiss()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                UiStrings.s214,
                                color = Mint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            )
                        }
                    }
                }
            )
            Spacer(Modifier.height(24.dp))
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun ModelRow(model: ApiModel, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (selected) Violet.copy(alpha = 0.16f) else Surface2.copy(alpha = 0.55f))
            .border(
                1.dp,
                if (selected) Violet.copy(alpha = 0.55f) else Line.copy(alpha = 0.6f),
                RoundedCornerShape(13.dp)
            )
            .selectable(selected = selected, role = Role.RadioButton) { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(if (selected) Violet else Color.Transparent)
                .border(1.5.dp, if (selected) Violet else TextLow, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = Color(0xFF0B0B12), modifier = Modifier.size(11.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    model.id,
                    color = TextHigh,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                    fontWeight = if (model.recommended) FontWeight.SemiBold else FontWeight.Normal
                )
                if (model.recommended) {
                    Spacer(Modifier.width(6.dp))
                    Badge(UiStrings.s249, VioletSoft)
                }
                if (model.free) {
                    Spacer(Modifier.width(5.dp))
                    Badge(UiStrings.s095, Mint)
                }
            }
            if (model.note.isNotBlank()) {
                Text(model.note, color = TextLow, fontSize = 10.sp)
            }
        }
        if (model.recommended) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = VioletSoft, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun Badge(text: String, tone: Color) {
    Text(
        text,
        color = tone,
        fontSize = 8.5.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(tone.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    )
}
