package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.SyncClock
import com.example.data.SettingsEntity
import com.example.data.SyncStatusState
import com.example.l10n.LocalStrings
import com.example.sync.RemoteDriveFile
import com.example.ui.theme.JetBrainsMono

@Composable
fun SettingsScreen(
    settings: SettingsEntity,
    syncStatus: SyncStatusState,
    conflictCount: Int,
    pinEnabled: Boolean,
    backups: List<RemoteDriveFile>,
    onLanguageChange: (String) -> Unit,
    onThemeChange: (String) -> Unit,
    onUpdateSettings: ((SettingsEntity) -> SettingsEntity) -> Unit,
    onSyncNow: () -> Unit,
    onOpenConflicts: () -> Unit,
    onSetPin: (String) -> Unit,
    onRemovePin: () -> Unit,
    onRestoreBackup: (RemoteDriveFile) -> Unit,
    onExportZip: () -> Unit,
    onImportZip: (Uri) -> Unit,
    onReplayOnboarding: () -> Unit
) {
    val s = LocalStrings.current
    var shopName by remember(settings.shopName) { mutableStateOf(settings.shopName) }
    var shopPhone by remember(settings.shopPhone) { mutableStateOf(settings.shopPhone) }
    var shopAddr by remember(settings.shopAddress) { mutableStateOf(settings.shopAddress) }
    var vatNum by remember(settings.vatNumber) { mutableStateOf(settings.vatNumber) }
    var footer by remember(settings.invoiceFooter) { mutableStateOf(settings.invoiceFooter) }
    var currency by remember(settings.currencySymbol) { mutableStateOf(settings.currencySymbol) }
    var prefix by remember(settings.invoicePrefix) { mutableStateOf(settings.invoicePrefix) }
    var showPinDialog by remember { mutableStateOf(false) }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Sync & Drive card
        item {
            ElevatedCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(s.googleDriveSync, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${s.pendingChanges}: ${syncStatus.pendingCount}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        "${s.lastSynced}: ${if (syncStatus.lastSyncedAtIso != null) SyncClock.formatLocalDisplay(syncStatus.lastSyncedAtIso) else s.never}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
                        Text(s.localStagingNotice, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onSyncNow, modifier = Modifier.weight(1f).testTag("settings_sync_now")) {
                            Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(s.syncNow)
                        }
                        OutlinedButton(onClick = onOpenConflicts, modifier = Modifier.weight(1f)) {
                            Text("${s.conflicts} ($conflictCount)")
                        }
                    }
                    Text(
                        s.driveWarning,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Language & Theme
        item {
            ElevatedCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.language, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = settings.language == "en", onClick = { onLanguageChange("en") }, label = { Text("English") }, modifier = Modifier.testTag("settings_lang_en"))
                        FilterChip(selected = settings.language == "bn", onClick = { onLanguageChange("bn") }, label = { Text("বাংলা") }, modifier = Modifier.testTag("settings_lang_bn"))
                    }
                    Text(s.theme, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = settings.themeMode == "SYSTEM", onClick = { onThemeChange("SYSTEM") }, label = { Text(s.themeSystem) })
                        FilterChip(selected = settings.themeMode == "LIGHT", onClick = { onThemeChange("LIGHT") }, label = { Text(s.themeLight) })
                        FilterChip(selected = settings.themeMode == "DARK", onClick = { onThemeChange("DARK") }, label = { Text(s.themeDark) })
                    }
                }
            }
        }

        // Shop Profile & Receipt config
        item {
            ElevatedCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(s.shopProfile, style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = shopName, onValueChange = { shopName = it }, label = { Text(s.shopName) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = shopPhone, onValueChange = { shopPhone = it }, label = { Text(s.phone) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = shopAddr, onValueChange = { shopAddr = it }, label = { Text(s.address) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = vatNum, onValueChange = { vatNum = it }, label = { Text(s.vatNumber) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = currency, onValueChange = { currency = it }, label = { Text(s.currency) }, singleLine = true, modifier = Modifier.weight(0.6f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = prefix, onValueChange = { prefix = it }, label = { Text(s.invoicePrefix) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(
                            value = settings.invoiceSequence.toString(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(s.invoiceSequence) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(value = footer, onValueChange = { footer = it }, label = { Text(s.invoiceFooter) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s.receiptWidth, style = MaterialTheme.typography.bodyMedium)
                        FilterChip(selected = settings.receiptWidthMm == 58, onClick = { onUpdateSettings { it.copy(receiptWidthMm = 58) } }, label = { Text("58mm") })
                        FilterChip(selected = settings.receiptWidthMm == 80, onClick = { onUpdateSettings { it.copy(receiptWidthMm = 80) } }, label = { Text("80mm") })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(s.allowOverselling, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.allowOverselling,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(allowOverselling = checked) } }
                        )
                    }
                    Button(
                        onClick = {
                            onUpdateSettings {
                                it.copy(
                                    shopName = shopName.trim().ifEmpty { it.shopName },
                                    shopPhone = shopPhone.trim(),
                                    shopAddress = shopAddr.trim(),
                                    vatNumber = vatNum.trim(),
                                    invoiceFooter = footer.trim(),
                                    currencySymbol = currency.trim().ifEmpty { "৳" },
                                    invoicePrefix = prefix.trim().ifEmpty { "INV" }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(s.save) }
                }
            }
        }

        // Security (PIN Lock)
        item {
            ElevatedCard(shape = RoundedCornerShape(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.pinLock, style = MaterialTheme.typography.titleMedium)
                        Text(if (pinEnabled) "Active (salted SHA-256)" else "Disabled", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (pinEnabled) {
                        OutlinedButton(onClick = onRemovePin) { Text(s.removePin) }
                    } else {
                        Button(onClick = { showPinDialog = true }) { Text(s.setPin) }
                    }
                }
            }
        }

        // Backups & ZIP Export/Import
        item {
            ElevatedCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(s.backupRestore, style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onExportZip, modifier = Modifier.weight(1f)) { Text(s.exportZip) }
                        OutlinedButton(onClick = { zipPicker.launch(arrayOf("application/zip", "*/*")) }, modifier = Modifier.weight(1f)) { Text(s.importZip) }
                    }
                    if (backups.isNotEmpty()) {
                        backups.take(5).forEach { b ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(b.name.removePrefix("backups/"), style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono))
                                TextButton(onClick = { onRestoreBackup(b) }) { Text(s.restoreBackup) }
                            }
                        }
                    }
                    TextButton(onClick = onReplayOnboarding) { Text(s.replayOnboarding) }
                }
            }
        }
    }

    if (showPinDialog) {
        var pinInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text(s.setPin) },
            text = {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) pinInput = it },
                    label = { Text("4-Digit PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(enabled = pinInput.length == 4, onClick = { onSetPin(pinInput); showPinDialog = false }) { Text(s.save) }
            },
            dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text(s.cancel) } }
        )
    }
}
