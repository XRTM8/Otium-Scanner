package com.otium.lab.scanner.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.otium.lab.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropFilterTopBar(
    pageNumber: Int,
    isCropping: Boolean,
    onCancel: () -> Unit,
    onRotate: () -> Unit,
    onToggleCropMode: () -> Unit
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = stringResource(
                        if (isCropping) R.string.crop_top_title_crop else R.string.crop_top_title_filter
                    ),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isCropping) {
                        stringResource(R.string.crop_top_subtitle_crop)
                    } else {
                        stringResource(R.string.pdf_page_number, pageNumber)
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onCancel) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.crop_cancel_retake))
            }
        },
        actions = {
            if (!isCropping) {
                IconButton(onClick = onToggleCropMode) {
                    Icon(Icons.Rounded.Crop, contentDescription = stringResource(R.string.crop_edit))
                }
            }
            IconButton(onClick = onRotate) {
                @Suppress("DEPRECATION")
                Icon(Icons.Rounded.RotateRight, contentDescription = stringResource(R.string.rotate_90))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    )
}
