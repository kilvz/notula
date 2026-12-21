package id.notula.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.Prefs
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
@Composable
fun ApiKeyField(
    engine: Engine,
    prefs: Prefs,
    modifier: Modifier = Modifier
) {
    var text by remember(engine) { mutableStateOf(prefs.keyOf(engine)) }
    var visible by remember(engine) { mutableStateOf(false) }
    fun commit() {
        if (text.trim() != History.prefs.prefs.keyOf(engine)) {
            History.prefs.setKey(engine, text)
        }
    }
    DisposableEffect(engine) {
        onDispose { commit() }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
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
        trailingIcon = {
            Text(
                if (visible) "Hide" else "Show",
                color = VioletSoft,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable { visible = !visible }
                    .padding(horizontal = 8.dp, vertical = 12.dp)
            )
        },
        modifier = modifier.onFocusChanged { if (!it.isFocused) commit() }
    )
}
