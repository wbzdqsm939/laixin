package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

@Composable
internal fun SpeechField(label: String, value: String, presets: List<String> = emptyList(), change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = if (label == "API Key") PasswordVisualTransformation() else VisualTransformation.None)
    if (presets.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
        presets.forEach { choice -> TextButton(onClick = { change(choice) }) { Text(choice) } }
    }
}
