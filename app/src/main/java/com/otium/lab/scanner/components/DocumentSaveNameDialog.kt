package com.otium.lab.scanner.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.otium.lab.R
import com.otium.lab.scanner.PdfExportQuality
import com.otium.lab.scanner.PdfPageSize
import com.otium.lab.scanner.store.ScanPreferences
import com.otium.lab.ui.components.ZoetPill

@Composable
fun DocumentSaveNameDialog(
    defaultTitle: String,
    onConfirmWithOptions: ((String, PdfExportQuality, PdfPageSize) -> Unit)? = null,
    onConfirm: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scanPreferences = remember { ScanPreferences(context) }
    var title by remember { mutableStateOf(defaultTitle) }
    var selectedQuality by remember { mutableStateOf(scanPreferences.defaultQuality) }
    var selectedPageSize by remember { mutableStateOf(scanPreferences.defaultPageSize) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Rounded.PictureAsPdf,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = stringResource(R.string.save_pdf_title),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.save_pdf_prompt),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (onConfirmWithOptions != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(stringResource(R.string.save_pdf_quality), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfExportQuality.entries.forEach { q ->
                            ZoetPill(
                                label = q.labelAr,
                                selected = selectedQuality == q,
                                onClick = { selectedQuality = q }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(stringResource(R.string.save_pdf_page_size), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfPageSize.entries.forEach { s ->
                            ZoetPill(
                                label = s.labelAr,
                                selected = selectedPageSize == s,
                                onClick = { selectedPageSize = s }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val clean = title.trim().ifEmpty { defaultTitle }
                    if (onConfirmWithOptions != null) onConfirmWithOptions(clean, selectedQuality, selectedPageSize)
                    else onConfirm(clean)
                },
                enabled = title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(stringResource(R.string.save_pdf_confirm), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    )
}
