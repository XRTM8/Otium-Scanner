package com.otium.lab.scanner.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.otium.lab.R

@Composable
fun ScannerBottomBar(
    pageCount: Int,
    isCapturing: Boolean,
    primaryColor: Color,
    onOpenGallery: () -> Unit,
    onCapture: () -> Unit,
    onFinishBatch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 28.dp, start = 24.dp, end = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onOpenGallery,
            modifier = Modifier
                .size(52.dp)
                .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
        ) {
            Icon(
                Icons.Rounded.PhotoLibrary,
                contentDescription = stringResource(R.string.scanner_gallery),
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }

        // High-contrast Dual-Ring Shutter Button (visible over both white paper and dark surfaces)
        Box(
            modifier = Modifier
                .size(82.dp)
                .background(Color.Black.copy(alpha = 0.48f), CircleShape)
                .border(3.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onCapture()
                },
                enabled = !isCapturing,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    disabledContainerColor = Color.White.copy(alpha = 0.45f)
                ),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(64.dp)
            ) {
                if (isCapturing) {
                    CircularProgressIndicator(
                        color = Color.Black,
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 3.dp
                    )
                }
            }
        }

        if (pageCount > 0) {
            Button(
                onClick = onFinishBatch,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .size(52.dp)
                    .border(2.dp, Color.Black.copy(alpha = 0.35f), CircleShape)
            ) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.scanner_finish_save),
                    tint = Color.Black,
                    modifier = Modifier.size(26.dp)
                )
            }
        } else {
            Spacer(modifier = Modifier.size(52.dp))
        }
    }
}
