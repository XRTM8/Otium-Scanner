package com.otium.lab.scanner.components

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.otium.lab.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfInfoSheet(
    title: String,
    uri: Uri,
    pageCount: Int,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val file = remember(uri) { if (uri.scheme == "file") File(uri.path ?: "") else null }
    val sizeBytes = remember(uri, file) {
        if (file != null && file.exists()) {
            file.length()
        } else if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
                } ?: 0L
            }.getOrDefault(0L)
        } else {
            0L
        }
    }
    val sizeLabel = remember(sizeBytes) {
        when {
            sizeBytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", sizeBytes / (1024.0 * 1024.0))
            sizeBytes > 0L -> "${(sizeBytes / 1024L).coerceAtLeast(1L)} KB"
            else -> "—"
        }
    }
    val dateLabel = remember(file) {
        val lm = file?.takeIf { it.exists() }?.lastModified() ?: 0L
        if (lm > 0L) SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()).format(Date(lm)) else "—"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.pdf_info_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            InfoRow(stringResource(R.string.pdf_info_name), title)
            InfoRow(stringResource(R.string.pdf_info_pages), pageCount.toString())
            InfoRow(stringResource(R.string.pdf_info_size), sizeLabel)
            InfoRow(stringResource(R.string.pdf_info_modified), dateLabel)
            InfoRow(
                stringResource(R.string.pdf_info_source),
                file?.name ?: uri.lastPathSegment ?: uri.toString()
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp)
        )
    }
}
