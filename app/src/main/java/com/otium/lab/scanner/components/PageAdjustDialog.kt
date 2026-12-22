package com.otium.lab.scanner.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.otium.lab.R
import com.otium.lab.scanner.util.PageEditEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PageAdjustDialog(
    pageFile: File,
    onApply: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }

    val basePreview by produceState<Bitmap?>(null, pageFile) {
        value = withContext(Dispatchers.IO) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(pageFile.absolutePath, opts)
        }
    }
    var adjustedPreview by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(basePreview, brightness, contrast) {
        val base = basePreview ?: return@LaunchedEffect
        val next = withContext(Dispatchers.Default) {
            PageEditEngine.applyBrightnessContrast(base, brightness, contrast)
        }
        val prev = adjustedPreview
        adjustedPreview = next
        if (prev != null && prev !== next && !prev.isRecycled) prev.recycle()
    }

    DisposableEffect(Unit) {
        onDispose {
            adjustedPreview?.takeIf { !it.isRecycled }?.recycle()
            adjustedPreview = null
            basePreview?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(stringResource(R.string.tool_adjust_page), fontWeight = FontWeight.Bold, fontSize = 17.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = adjustedPreview
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
                Text(
                    text = "${stringResource(R.string.adjust_brightness)}: ${brightness.toInt()}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it },
                    valueRange = -80f..80f
                )
                Text(
                    text = "${stringResource(R.string.adjust_contrast)}: ${String.format(java.util.Locale.US, "%.2f", contrast)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = contrast,
                    onValueChange = { contrast = it },
                    valueRange = 0.6f..1.8f
                )
            }
        },
        confirmButton = {
            Button(
                enabled = basePreview != null,
                onClick = {
                    val full = BitmapFactory.decodeFile(pageFile.absolutePath)
                    if (full != null) {
                        val result = PageEditEngine.applyBrightnessContrast(full, brightness, contrast)
                        full.recycle()
                        onApply(result)
                    } else {
                        onDismiss()
                    }
                }
            ) {
                Text(stringResource(R.string.action_apply), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
