package com.example.audiobookstreamer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.ui.common.FileSizeFormatter

/**
 * Settings screen for WebDAV credentials and bounded disk cache configuration.
 */
@Composable
fun SettingsScreen(
    formState: SettingsFormState,
    onBaseUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSaveClick: () -> Unit,
    onMaxCacheSizeChange: (Int) -> Unit,
    onMaxCacheSizeCommitted: () -> Unit,
    onClearCacheClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var passwordVisible by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Koneksi WebDAV",
            style = MaterialTheme.typography.titleLarge
        )
        Text(
            text = "Password disimpan terenkripsi menggunakan Android Keystore.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = formState.baseUrl,
            onValueChange = onBaseUrlChange,
            label = { Text("URL WebDAV") },
            placeholder = { Text("https://app.koofr.net/dav/Koofr/") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = formState.username,
            onValueChange = onUsernameChange,
            label = { Text("Username / Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = formState.password,
            onValueChange = onPasswordChange,
            label = { Text("App Password") },
            singleLine = true,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                TextButton(onClick = { passwordVisible = !passwordVisible }) {
                    Text(if (passwordVisible) "Sembunyikan" else "Lihat")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = onSaveClick,
            enabled = !formState.isSaving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (formState.isSaving) "Menyimpan..." else "Simpan Pengaturan")
        }

        val feedback = formState.feedbackMessage
        if (feedback != null) {
            Text(
                text = feedback,
                style = MaterialTheme.typography.bodyMedium,
                color = if (formState.isError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Cache Penyimpanan Terbatas",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Disimpan di folder cache internal aplikasi dengan eviksi otomatis LRU (tidak mengunduh seluruh file).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val usedLabel = if (formState.currentCacheBytes == 0L) {
                    "0 B"
                } else {
                    FileSizeFormatter.format(formState.currentCacheBytes)
                }
                Text(
                    text = "Ukuran cache saat ini: $usedLabel / ${formState.maxCacheSizeMb} MB",
                    style = MaterialTheme.typography.bodyMedium
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Batas maksimum",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "${formState.maxCacheSizeMb} MB",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Slider(
                    value = formState.maxCacheSizeMb.toFloat(),
                    onValueChange = { value ->
                        onMaxCacheSizeChange(CacheConfig.snapCacheMb(value))
                    },
                    onValueChangeFinished = onMaxCacheSizeCommitted,
                    valueRange = CacheConfig.MIN_CACHE_MB.toFloat()..CacheConfig.MAX_CACHE_MB.toFloat(),
                    steps = 9, // 100..200 in 10 MB steps
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedButton(
                    onClick = onClearCacheClick,
                    enabled = !formState.isClearingCache,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (formState.isClearingCache) "Menghapus cache..." else "Hapus cache")
                }

                val cacheMsg = formState.cacheFeedbackMessage
                if (cacheMsg != null) {
                    Text(
                        text = cacheMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
