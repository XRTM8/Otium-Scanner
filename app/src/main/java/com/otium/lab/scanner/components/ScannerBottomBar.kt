package com.otium.lab.scanner.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.otium.lab.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ScannerBottomBar(
    pageCount: Int,
    lastPageFile: File? = null,
    stabilityProgress: Float = 0f,
    isCapturing: Boolean,
    primaryColor: Color,
    onOpenGallery: () -> Unit,
    onCapture: () -> Unit,
    onFinishBatch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val ringColor = Color(0xFF4ADE80)
    val lastThumb by produceState<Bitmap?>(null, lastPageFile) {
        value = if (lastPageFile != null && lastPageFile.exists()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                    BitmapFactory.decodeFile(lastPageFile.absolutePath, opts)
                }.getOrNull()
            }
        } else null
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 26.dp, start = 28.dp, end = 28.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onOpenGallery,
            modifier = Modifier
                .size(52.dp)
                .background(Color.Black.copy(alpha = 0.60f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
        ) {
            Icon(
                Icons.Rounded.PhotoLibrary,
                contentDescription = stringResource(R.string.scanner_gallery),
                tint = Color.White,
                modifier = Modifier.size(23.dp)
            )
        }

        // High-contrast Dual-Ring Shutter with integrated Auto-Capture progress ring
        Box(
            modifier = Modifier.size(84.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 4.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 0.85f),
                    style = Stroke(width = strokeWidth)
                )
                if (stabilityProgress > 0.02f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * stabilityProgress.coerceIn(0f, 1f),
                        useCenter = false,
                        style = Stroke(width = strokeWidth + 1.5.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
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
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 3.dp
                    )
                }
            }
        }

        if (pageCount > 0) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clickable(onClick = onFinishBatch),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.5.dp, Color.White, RoundedCornerShape(12.dp))
                ) {
                    val thumb = lastThumb
                    if (thumb != null && !thumb.isRecycled) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = stringResource(R.string.cam_review_pages, pageCount),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = stringResource(R.string.scanner_finish_save),
                                tint = Color.Black,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = ringColor,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = pageCount.toString(),
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.size(54.dp))
        }
    }
}
