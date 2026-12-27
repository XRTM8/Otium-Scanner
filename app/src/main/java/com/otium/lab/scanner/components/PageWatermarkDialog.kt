package com.otium.lab.scanner.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import com.otium.lab.ui.components.ZoetPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PageWatermarkDialog(
    pageFile: File,
    onApply: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val presetPrivate = stringResource(R.string.watermark_preset_private)
    val presetReview = stringResource(R.string.watermark_preset_review)
    var watermarkText by remember { mutableStateOf(presetPrivate) }
    var opacity by remember { mutableFloatStateOf(55f) }
    var isApplying by remember { mutableStateOf(false) }

    val basePreview by produceState<Bitmap?>(null, pageFile) {
        value = withContext(Dispatchers.IO) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(pageFile.absolutePath, opts)
        }
    }
    var preview by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(basePreview, watermarkText, opacity) {
        val base = basePreview ?: return@LaunchedEffect
        val next = withContext(Dispatchers.Default) {
            PageEditEngine.applyWatermark(base, watermarkText, alpha = opacity.toInt())
        }
        val prev = preview
        preview = next
        if (prev != null && prev !== next && !prev.isRecycled) prev.recycle()
    }

    DisposableEffect(Unit) {
        onDispose {
            preview = null
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isApplying) onDismiss() },
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(stringResource(R.string.tool_watermark_page), fontWeight = FontWeight.Bold, fontSize = 17.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = preview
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
                OutlinedTextField(
                    value = watermarkText,
                    onValueChange = { watermarkText = it },
                    label = { Text(stringResource(R.string.watermark_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(presetPrivate, presetReview, "CONFIDENTIAL")) { preset ->
                        ZoetPill(
                            label = preset,
                            selected = watermarkText == preset,
                            onClick = { watermarkText = preset }
                        )
                    }
                }
                Text(
                    text = "${stringResource(R.string.watermark_opacity)}: ${(opacity / 200f * 100f).toInt()}%",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = opacity,
                    onValueChange = { opacity = it },
                    valueRange = 20f..160f
                )
            }
        },
        confirmButton = {
            Button(
                enabled = basePreview != null && watermarkText.isNotBlank() && !isApplying,
                onClick = {
                    isApplying = true
                    scope.launch {
                        val result = withContext(Dispatchers.Default) {
                            val full = runCatching { BitmapFactory.decodeFile(pageFile.absolutePath) }.getOrNull()
                                ?: return@withContext null
                            try {
                                PageEditEngine.applyWatermark(full, watermarkText, alpha = opacity.toInt())
                            } finally {
                                if (!full.isRecycled) full.recycle()
                            }
                        }
                        isApplying = false
                        if (result != null) onApply(result) else onDismiss()
                    }
                }
            ) {
                if (isApplying) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.action_apply), fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isApplying) {
                Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
