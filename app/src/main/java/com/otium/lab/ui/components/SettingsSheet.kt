package com.otium.lab.ui.components

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.otium.lab.BuildConfig
import com.otium.lab.R
import com.otium.lab.library.DocumentStore
import com.otium.lab.library.util.LibraryBackupManager
import com.otium.lab.scanner.PdfExportQuality
import com.otium.lab.scanner.PdfPageSize
import com.otium.lab.scanner.model.ScanFilter
import com.otium.lab.scanner.store.ScanPreferences
import com.otium.lab.ui.theme.AppThemeMode
import com.otium.lab.ui.theme.ThemePreferences
import com.otium.lab.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    themePreferences: ThemePreferences,
    documentStore: DocumentStore,
    updateState: UpdateState,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (com.otium.lab.update.UpdateInfo) -> Unit,
    onInstallUpdate: (java.io.File) -> Unit,
    onLibraryChanged: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentTheme = themePreferences.currentTheme.value
    var storageBytes by remember { mutableLongStateOf(0L) }
    var isBackingUp by remember { mutableStateOf(false) }
    val scanPreferences = remember { ScanPreferences(context) }
    var autoCaptureDefault by remember { mutableStateOf(scanPreferences.autoCaptureDefault) }
    var defaultFilter by remember { mutableStateOf(scanPreferences.defaultFilter) }
    var defaultQuality by remember { mutableStateOf(scanPreferences.defaultQuality) }
    var defaultPageSize by remember { mutableStateOf(scanPreferences.defaultPageSize) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            isBackingUp = true
            scope.launch {
                val count = runCatching { LibraryBackupManager.exportBackupZip(context, documentStore, uri) }.getOrDefault(-1)
                isBackingUp = false
                Toast.makeText(
                    context,
                    if (count >= 0) context.getString(R.string.backup_export_success, count)
                    else context.getString(R.string.backup_export_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isBackingUp = true
            scope.launch {
                val count = runCatching { LibraryBackupManager.importBackupZip(context, documentStore, uri) }.getOrDefault(-1)
                isBackingUp = false
                if (count > 0) onLibraryChanged()
                val msg = when {
                    count > 0 -> context.getString(R.string.backup_restore_success, count)
                    count == 0 -> context.getString(R.string.backup_restore_empty)
                    else -> context.getString(R.string.backup_restore_invalid)
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        storageBytes = withContext(Dispatchers.IO) { documentStore.getStorageUsageBytes() }
    }

    val formattedStorage = remember(storageBytes) {
        if (storageBytes > 1024 * 1024) {
            String.format(Locale.US, "%.1f MB", storageBytes / (1024.0 * 1024.0))
        } else {
            String.format(Locale.US, "%.1f KB", storageBytes / 1024.0)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Scan defaults card
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_scan_defaults),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings_auto_capture),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = autoCaptureDefault,
                            onCheckedChange = { enabled ->
                                autoCaptureDefault = enabled
                                scanPreferences.autoCaptureDefault = enabled
                            }
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_default_filter),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ScanFilter.entries) { filter ->
                            ZoetPill(
                                label = stringResource(filter.labelRes),
                                selected = defaultFilter == filter,
                                onClick = {
                                    defaultFilter = filter
                                    scanPreferences.defaultFilter = filter
                                }
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.settings_default_quality),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PdfExportQuality.entries) { quality ->
                            val labelRes = when (quality) {
                                PdfExportQuality.HIGH -> R.string.quality_high
                                PdfExportQuality.BALANCED -> R.string.quality_balanced
                                PdfExportQuality.COMPACT -> R.string.quality_compact
                            }
                            ZoetPill(
                                label = stringResource(labelRes),
                                selected = defaultQuality == quality,
                                onClick = {
                                    defaultQuality = quality
                                    scanPreferences.defaultQuality = quality
                                }
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.settings_default_page_size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfPageSize.entries.forEach { size ->
                            val labelRes = when (size) {
                                PdfPageSize.A4 -> R.string.page_size_a4
                                PdfPageSize.FIT_IMAGE -> R.string.page_size_fit
                            }
                            ZoetPill(
                                label = stringResource(labelRes),
                                selected = defaultPageSize == size,
                                onClick = {
                                    defaultPageSize = size
                                    scanPreferences.defaultPageSize = size
                                }
                            )
                        }
                    }
                }
            }

            // Update card
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.settings_updates_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.settings_current_version, BuildConfig.VERSION_NAME),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (updateState is UpdateState.Available) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = "v${updateState.update.version}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    when (updateState) {
                        is UpdateState.Checking -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.settings_update_checking),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        is UpdateState.Available -> {
                            if (updateState.update.notes.isNotBlank()) {
                                Text(
                                    text = updateState.update.notes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = { onDownloadUpdate(updateState.update) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.settings_update_download_install), fontWeight = FontWeight.Bold)
                            }
                        }
                        is UpdateState.Downloading -> {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(
                                        R.string.settings_update_downloading,
                                        updateState.downloadedMb,
                                        updateState.totalMb
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                LinearProgressIndicator(
                                    progress = { updateState.progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        is UpdateState.ReadyToInstall -> {
                            Button(
                                onClick = { onInstallUpdate(updateState.file) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.settings_update_install_now), fontWeight = FontWeight.Bold)
                            }
                        }
                        is UpdateState.UpToDate -> {
                            Text(
                                text = stringResource(R.string.settings_update_up_to_date),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(onClick = onCheckUpdates, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.settings_update_recheck))
                            }
                        }
                        is UpdateState.Error -> {
                            Text(
                                text = updateState.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(onClick = onCheckUpdates, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.settings_update_retry))
                            }
                        }
                        UpdateState.Idle -> {
                            Button(onClick = onCheckUpdates, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.settings_update_check), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Preferences & Storage card
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    SettingsRow(
                        icon = Icons.Rounded.Palette,
                        title = stringResource(R.string.settings_appearance_title),
                        subtitle = stringResource(currentTheme.labelRes),
                        onClick = {
                            val next = if (currentTheme == AppThemeMode.AMOLED) AppThemeMode.LIGHT else AppThemeMode.AMOLED
                            themePreferences.setTheme(next)
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsRow(
                        icon = Icons.Rounded.Upload,
                        title = stringResource(R.string.settings_backup_export_title),
                        subtitle = stringResource(
                            if (isBackingUp) R.string.settings_backup_processing
                            else R.string.settings_backup_export_sub
                        ),
                        onClick = { if (!isBackingUp) exportBackupLauncher.launch("otium-scanner-backup.zip") }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsRow(
                        icon = Icons.Rounded.Download,
                        title = stringResource(R.string.settings_backup_restore_title),
                        subtitle = stringResource(R.string.settings_backup_restore_sub),
                        onClick = { if (!isBackingUp) importBackupLauncher.launch(arrayOf("application/zip", "*/*")) }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsRow(
                        icon = Icons.Rounded.CleaningServices,
                        title = stringResource(R.string.settings_clear_cache_title),
                        subtitle = stringResource(R.string.settings_storage_used, formattedStorage),
                        onClick = {
                            scope.launch {
                                val updated = withContext(Dispatchers.IO) {
                                    documentStore.clearTemporaryCache()
                                    documentStore.getStorageUsageBytes()
                                }
                                storageBytes = updated
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.settings_cache_cleared),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingsRow(
                        icon = Icons.Rounded.Info,
                        title = stringResource(R.string.settings_about_title),
                        subtitle = stringResource(
                            R.string.settings_about_sub,
                            Build.SUPPORTED_ABIS.firstOrNull() ?: "ARM64"
                        ),
                        onClick = {}
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
