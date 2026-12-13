// SPDX-License-Identifier: GPL-3.0-only
package com.govorun.lite.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.DownloadSimple
import com.adamglin.phosphoricons.regular.UploadSimple
import com.govorun.lite.settings.ConfigBundle
import com.product.ui.SettingsLinkRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whole-configuration export and import, shown right above the help block. */
@Composable
internal fun ConfigTransferRows(enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var askingImport by remember { mutableStateOf(false) }

    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val error = withContext(Dispatchers.IO) { ConfigBundle.export(context, uri) }
            busy = false
            Toast.makeText(context, error ?: "Настройки сохранены", Toast.LENGTH_SHORT).show()
        }
    }
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val error = withContext(Dispatchers.IO) { ConfigBundle.import(context, uri) }
            busy = false
            if (error == null) {
                Toast.makeText(context, "Настройки импортированы, Говорун перезапустится", Toast.LENGTH_SHORT).show()
                ConfigBundle.restart(context)
            } else {
                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            }
        }
    }

    SettingsLinkRow(
        icon = PhosphorIcons.Regular.DownloadSimple,
        title = "Экспортировать настройки",
        summary = "Настройки, темы и шрифты в один файл",
        enabled = enabled && !busy,
        onClick = { exportPicker.launch(ConfigBundle.suggestedName()) },
    )
    SettingsDivider()
    SettingsLinkRow(
        icon = PhosphorIcons.Regular.UploadSimple,
        title = "Импортировать настройки",
        summary = "Заменить текущие настройки, темы и шрифты файлом",
        enabled = enabled && !busy,
        onClick = { askingImport = true },
    )
    if (askingImport) AlertDialog(
        onDismissRequest = { askingImport = false },
        title = { Text("Импортировать настройки?") },
        text = { Text("Текущие настройки, темы и шрифты будут заменены. Говорун перезапустится.") },
        confirmButton = {
            TextButton(onClick = {
                askingImport = false
                importPicker.launch(arrayOf("*/*"))
            }) { Text("Выбрать файл") }
        },
        dismissButton = { TextButton(onClick = { askingImport = false }) { Text("Отмена") } },
    )
}
