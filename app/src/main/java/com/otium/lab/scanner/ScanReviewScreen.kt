package com.otium.lab.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.BrandingWatermark
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.otium.lab.R
import com.otium.lab.scanner.components.DocumentSaveNameDialog
import com.otium.lab.scanner.components.PageAdjustDialog
import com.otium.lab.scanner.components.PageWatermarkDialog
import com.otium.lab.scanner.components.SignaturePadDialog
import com.otium.lab.scanner.components.SignaturePlacementDialog
import com.otium.lab.scanner.model.ScanFilter
import com.otium.lab.ui.components.ZoetPill
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanReviewScreen(
    pages: List<File>,
    isBusy: Boolean = false,
    onBack: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onRotate: (Int) -> Unit,
    onDeskew: (Int) -> Unit = {},
    onSplitBook: (Int) -> Unit = {},
    canUndoPage: (Int) -> Boolean = { false },
    canRedoPage: (Int) -> Boolean = { false },
    onUndoPage: (Int) -> Unit = {},
    onRedoPage: (Int) -> Unit = {},
    onStampSignature: (Int, Bitmap, Float, Float, Float, Float) -> Unit = { _, _, _, _, _, _ -> },
    onApplyEditBitmap: (Int, Bitmap) -> Unit = { _, _ -> },
    onEditPage: (Int) -> Unit = {},
    onDelete: (Int) -> Unit,
    onApplyFilterAll: (ScanFilter) -> Unit = {},
    onSaveWithOptions: ((String, PdfExportQuality, PdfPageSize) -> Unit)? = null,
    onSave: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var showNameDialog by rememberSaveable { mutableStateOf(false) }
    var previewIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var toolsPageIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var signingPageIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var adjustingPageIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var watermarkingPageIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var placingSignature by remember { mutableStateOf<Pair<Int, Bitmap>?>(null) }
    var activeBatchFilter by remember { mutableStateOf<ScanFilter?>(null) }

    BackHandler {
        when {
            placingSignature != null -> placingSignature = null
            signingPageIndex != null -> signingPageIndex = null
            adjustingPageIndex != null -> adjustingPageIndex = null
            watermarkingPageIndex != null -> watermarkingPageIndex = null
            previewIndex != null -> previewIndex = null
            toolsPageIndex != null -> toolsPageIndex = null
            showNameDialog -> showNameDialog = false
            else -> onBack()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "العودة للكاميرا")
                }
                Text(
                    text = "مراجعة الصفحات (${pages.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onBack) {
                    Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("إضافة")
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Button(
                    onClick = { showNameDialog = true },
                    enabled = pages.isNotEmpty() && !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp)
                ) {
                    Text("حفظ المستند PDF", fontWeight = FontWeight.Bold)
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(ScanFilter.entries) { filter ->
                    ZoetPill(
                        label = "الكل: ${filter.labelAr}",
                        selected = activeBatchFilter == filter,
                        enabled = !isBusy && pages.isNotEmpty(),
                        onClick = {
                            activeBatchFilter = filter
                            onApplyFilterAll(filter)
                        }
                    )
                }
            }
            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(pages, key = { _, file -> file.absolutePath }) { index, file ->
                    val thumbnail by produceState<Bitmap?>(null, file) {
                        value = withContext(Dispatchers.IO) {
                            decodeSampledFile(file, targetWidth = 240, targetHeight = 320)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { previewIndex = index }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 62.dp, height = 84.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                            ) {
                                if (thumbnail != null) {
                                    Image(
                                        bitmap = thumbnail!!.asImageBitmap(),
                                        contentDescription = "الصفحة ${index + 1}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(
                                    text = "الصفحة ${index + 1}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "اضغط للمعاينة والتكبير",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onEditPage(index) }, enabled = !isBusy) {
                                Icon(Icons.Rounded.Crop, contentDescription = "قص وفلتر")
                            }
                            IconButton(onClick = { onRotate(index) }, enabled = !isBusy) {
                                Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = "تدوير 90 درجة")
                            }
                            IconButton(onClick = { toolsPageIndex = index }, enabled = !isBusy) {
                                Icon(Icons.Rounded.Tune, contentDescription = "أدوات الصفحة")
                            }
                            IconButton(onClick = { onDelete(index) }, enabled = !isBusy) {
                                Icon(Icons.Rounded.Delete, contentDescription = "حذف الصفحة", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    toolsPageIndex?.takeIf { it in pages.indices }?.let { idx ->
        ModalBottomSheet(
            onDismissRequest = { toolsPageIndex = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "أدوات الصفحة ${idx + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column {
                        PageToolRow(Icons.Rounded.Straighten, "تعديل الميلان تلقائياً") {
                            toolsPageIndex = null
                            onDeskew(idx)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        PageToolRow(Icons.Rounded.AutoStories, "تقسيم كتاب وإزالة الانحناء") {
                            toolsPageIndex = null
                            onSplitBook(idx)
                        }
                        if (canUndoPage(idx)) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            PageToolRow(Icons.AutoMirrored.Rounded.ArrowBack, "تراجع عن آخر تعديل") {
                                toolsPageIndex = null
                                onUndoPage(idx)
                            }
                        }
                        if (canRedoPage(idx)) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            PageToolRow(Icons.Rounded.Refresh, "إعادة التعديل") {
                                toolsPageIndex = null
                                onRedoPage(idx)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        PageToolRow(Icons.Rounded.BrightnessMedium, stringResource(R.string.tool_adjust_page)) {
                            toolsPageIndex = null
                            adjustingPageIndex = idx
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        PageToolRow(Icons.AutoMirrored.Rounded.BrandingWatermark, stringResource(R.string.tool_watermark_page)) {
                            toolsPageIndex = null
                            watermarkingPageIndex = idx
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        PageToolRow(Icons.Rounded.Draw, "إضافة توقيع إلكتروني") {
                            toolsPageIndex = null
                            signingPageIndex = idx
                        }
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            PageToolRow(Icons.Rounded.ArrowUpward, "تحريك للأعلى") {
                                toolsPageIndex = null
                                onMove(idx, idx - 1)
                            }
                        }
                        if (idx < pages.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            PageToolRow(Icons.Rounded.ArrowDownward, "تحريك للأسفل") {
                                toolsPageIndex = null
                                onMove(idx, idx + 1)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    previewIndex?.takeIf { it in pages.indices }?.let { idx ->
        val file = pages[idx]
        val fullBitmap by produceState<Bitmap?>(null, file) {
            value = withContext(Dispatchers.IO) {
                decodeSampledFile(file, targetWidth = 1440, targetHeight = 1920)
            }
        }
        var containerSize by remember(file) { mutableStateOf(IntSize.Zero) }
        var scale by remember(file) { mutableFloatStateOf(1f) }
        var offsetX by remember(file) { mutableFloatStateOf(0f) }
        var offsetY by remember(file) { mutableFloatStateOf(0f) }
        Dialog(
            onDismissRequest = { previewIndex = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .onSizeChanged { containerSize = it }
            ) {
                if (fullBitmap != null) {
                    Image(
                        bitmap = fullBitmap!!.asImageBitmap(),
                        contentDescription = "معاينة الصفحة ${idx + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(file) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (scale > 1.05f) {
                                            scale = 1f
                                            offsetX = 0f
                                            offsetY = 0f
                                        } else {
                                            scale = 2.5f
                                        }
                                    }
                                )
                            }
                            .pointerInput(file, containerSize) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                    scale = nextScale
                                    if (nextScale > 1f) {
                                        val maxPanX = (containerSize.width * (nextScale - 1f)) / 2f
                                        val maxPanY = (containerSize.height * (nextScale - 1f)) / 2f
                                        offsetX = (offsetX + pan.x).coerceIn(-maxPanX, maxPanX)
                                        offsetY = (offsetY + pan.y).coerceIn(-maxPanY, maxPanY)
                                    } else {
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                }
                            }
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                    )
                } else {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { previewIndex = null }) {
                        Icon(Icons.Rounded.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                    Text("الصفحة ${idx + 1} من ${pages.size}", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { onRotate(idx) }) {
                        Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = "تدوير", tint = Color.White)
                    }
                }
            }
        }
    }

    adjustingPageIndex?.takeIf { it in pages.indices }?.let { idx ->
        PageAdjustDialog(
            pageFile = pages[idx],
            onApply = { edited ->
                adjustingPageIndex = null
                onApplyEditBitmap(idx, edited)
            },
            onDismiss = { adjustingPageIndex = null }
        )
    }

    watermarkingPageIndex?.takeIf { it in pages.indices }?.let { idx ->
        PageWatermarkDialog(
            pageFile = pages[idx],
            onApply = { edited ->
                watermarkingPageIndex = null
                onApplyEditBitmap(idx, edited)
            },
            onDismiss = { watermarkingPageIndex = null }
        )
    }

    signingPageIndex?.let { idx ->
        SignaturePadDialog(
            onConfirm = { bmp ->
                signingPageIndex = null
                placingSignature = idx to bmp
            },
            onDismiss = { signingPageIndex = null }
        )
    }

    placingSignature?.let { (idx, sigBmp) ->
        val file = pages.getOrNull(idx)
        var pageBmp by remember(file) { mutableStateOf<Bitmap?>(null) }
        var loadFailed by remember(file) { mutableStateOf(false) }
        LaunchedEffect(file) {
            if (file == null) {
                loadFailed = true
                return@LaunchedEffect
            }
            val decoded = withContext(Dispatchers.IO) {
                decodeSampledFile(file, targetWidth = 1440, targetHeight = 1920)
            }
            if (decoded != null) {
                pageBmp = decoded
            } else {
                loadFailed = true
            }
        }
        LaunchedEffect(loadFailed) {
            if (loadFailed) {
                Toast.makeText(context, "تعذر تحميل الصفحة لوضع التوقيع", Toast.LENGTH_SHORT).show()
                placingSignature = null
            }
        }
        val readyBmp = pageBmp
        if (readyBmp != null) {
            SignaturePlacementDialog(
                pageBitmap = readyBmp,
                signatureBitmap = sigBmp,
                onConfirm = { nx, ny, nw, rot ->
                    placingSignature = null
                    onStampSignature(idx, sigBmp, nx, ny, nw, rot)
                },
                onDismiss = { placingSignature = null }
            )
        } else if (!loadFailed) {
            Dialog(onDismissRequest = { placingSignature = null }) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
        }
    }

    if (showNameDialog) {
        val defaultName = remember {
            "مستند_ممسوح_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}"
        }
        DocumentSaveNameDialog(
            defaultTitle = defaultName,
            onConfirmWithOptions = { title, q, s ->
                showNameDialog = false
                if (onSaveWithOptions != null) onSaveWithOptions(title, q, s) else onSave(title)
            },
            onDismiss = { showNameDialog = false }
        )
    }
}

private fun decodeSampledFile(file: File, targetWidth: Int, targetHeight: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetWidth && bounds.outHeight / (sample * 2) >= targetHeight) {
        sample *= 2
    }
    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

@Composable
private fun PageToolRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
        Spacer(modifier = Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
