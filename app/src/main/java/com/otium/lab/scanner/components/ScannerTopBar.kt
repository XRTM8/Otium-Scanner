package com.otium.lab.scanner.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.otium.lab.R

@Composable
fun ScannerTopBar(
    pageCount: Int,
    isFlashOn: Boolean,
    showGrid: Boolean = false,
    showExposure: Boolean = false,
    autoCaptureEnabled: Boolean = true,
    primaryColor: Color,
    statusText: String? = null,
    onClose: () -> Unit,
    onToggleFlash: () -> Unit,
    onToggleGrid: () -> Unit = {},
    onToggleExposure: () -> Unit = {},
    onToggleAutoCapture: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeHudColor = Color(0xFF4ADE80)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(42.dp)
                    .background(Color.Black.copy(alpha = 0.60f), CircleShape)
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = Color.White
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = onToggleAutoCapture,
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color.Black.copy(alpha = 0.60f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoMode,
                        contentDescription = stringResource(R.string.cam_auto_toggle),
                        tint = if (autoCaptureEnabled) activeHudColor else Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onToggleExposure,
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color.Black.copy(alpha = 0.60f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Exposure,
                        contentDescription = stringResource(R.string.scanner_exposure),
                        tint = if (showExposure) activeHudColor else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onToggleGrid,
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color.Black.copy(alpha = 0.60f), CircleShape)
                ) {
                    Icon(
                        imageVector = if (showGrid) Icons.Rounded.GridOn else Icons.Rounded.GridOff,
                        contentDescription = stringResource(R.string.scanner_grid),
                        tint = if (showGrid) activeHudColor else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onToggleFlash,
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color.Black.copy(alpha = 0.60f), CircleShape)
                ) {
                    Icon(
                        imageVector = if (isFlashOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                        contentDescription = stringResource(R.string.scanner_flash),
                        tint = if (isFlashOn) Color(0xFFFBBF24) else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.68f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
        ) {
            Text(
                text = statusText ?: if (pageCount > 0) {
                    stringResource(R.string.scanner_captured_count, pageCount)
                } else {
                    stringResource(R.string.scanner_point_hint)
                },
                color = if (statusText != null || pageCount > 0) activeHudColor else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
    }
}
