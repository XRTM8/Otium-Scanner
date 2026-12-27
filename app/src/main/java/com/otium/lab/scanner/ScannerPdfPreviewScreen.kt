package com.otium.lab.scanner

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.otium.lab.R
import com.otium.lab.scanner.components.PdfInfoSheet
import com.otium.lab.scanner.components.PdfPageManagerSheet
import com.otium.lab.scanner.components.PdfThumbnailScrubber
import com.otium.lab.scanner.pdf.PdfPrintHelper
import com.otium.lab.scanner.pdf.SafePdfHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerPdfPreviewScreen(
    uri: Uri,
    title: String,
    onPdfModified: (Uri, String, Int) -> Unit = { _, _, _ -> },
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeUri by remember(uri) { mutableStateOf(uri) }
    var reloadNonce by remember(uri) { mutableIntStateOf(0) }
    var pageCount by remember(activeUri, reloadNonce) { mutableIntStateOf(0) }
    var errorMsg by remember(activeUri, reloadNonce) { mutableStateOf<String?>(null) }
    var isExportingImages by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showScrubber by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var isRebuildingPdf by remember { mutableStateOf(false) }
    var zoomScale by remember(activeUri, reloadNonce) { mutableFloatStateOf(1f) }
    var panX by remember(activeUri, reloadNonce) { mutableFloatStateOf(0f) }
    var panY by remember(activeUri, reloadNonce) { mutableFloatStateOf(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val listState = rememberLazyListState()
    val currentPageNum by remember { derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) } }
    var pdfHandle by remember(activeUri, reloadNonce) { mutableStateOf<SafePdfHandle?>(null) }
    val pageCache = remember(activeUri, reloadNonce) {
        val maxCacheBytes = 20 * 1024 * 1024
        object : LruCache<Int, Bitmap>(maxCacheBytes) {
            override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
        }
    }

    val openWithLabel = stringResource(R.string.pdf_open_with)
    val shareLabel = stringResource(R.string.share_document)
    val openFailedLabel = stringResource(R.string.pdf_open_failed)
    val previewFailedLabel = stringResource(R.string.pdf_preview_failed)
    val pagesUpdatedLabel = stringResource(R.string.pdf_pages_updated)

    DisposableEffect(activeUri, reloadNonce) {
        var disposed = false
        val job = scope.launch(Dispatchers.IO) {
            var pfd: ParcelFileDescriptor? = null
            var createdHandle: SafePdfHandle? = null
            try {
                pfd = if (activeUri.scheme == "file") {
                    ParcelFileDescriptor.open(File(activeUri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(activeUri, "r")
                        ?: throw IllegalArgumentException(openFailedLabel)
                }
                val renderer = PdfRenderer(pfd)
                val handle = SafePdfHandle(pfd, renderer)
                createdHandle = handle
                pfd = null // owned by handle now
                withContext(Dispatchers.Main) {
                    if (disposed) {
                        scope.launch(Dispatchers.IO) { handle.closeSafely() }
                    } else {
                        pageCount = handle.pageCount
                        pdfHandle = handle
                        createdHandle = null
                    }
                }
            } catch (t: Throwable) {
                runCatching { pfd?.close() }
                createdHandle?.closeSafely()
                if (!disposed) {
                    withContext(Dispatchers.Main) {
                        errorMsg = t.localizedMessage ?: previewFailedLabel
                    }
                }
            }
        }
        onDispose {
            disposed = true
            job.cancel()
            val handle = pdfHandle
            pdfHandle = null
            pageCache.evictAll()
            if (handle != null) {
                scope.launch(Dispatchers.IO) { handle.closeSafely() }
            }
        }
    }

    BackHandler(onBack = onClose)

    fun shareOrOpenExternal(openExternal: Boolean) {
        try {
            val shareUri = if (activeUri.scheme == "file") {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(activeUri.path ?: ""))
            } else activeUri
            val intent = if (openExternal) {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(shareUri, "application/pdf")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            context.startActivity(Intent.createChooser(intent, if (openExternal) openWithLabel else shareLabel))
        } catch (_: Exception) {
            Toast.makeText(context, openFailedLabel, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        if (pageCount > 0) {
                            Text(
                                text = stringResource(R.string.pdf_pages_count, pageCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        enabled = pageCount > 0,
                        onClick = {
                            val ok = PdfPrintHelper.printPdf(context, activeUri, title, pageCount = pageCount)
                            if (!ok) {
                                Toast.makeText(context, context.getString(R.string.pdf_print_failed), Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.Print, contentDescription = stringResource(R.string.pdf_print))
                    }
                    IconButton(onClick = { shareOrOpenExternal(openExternal = false) }) {
                        Icon(Icons.Rounded.Share, contentDescription = shareLabel)
                    }
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.more_options))
                        }
                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            if (pageCount > 1) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.pdf_manage_pages)) },
                                    leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                    enabled = !isRebuildingPdf,
                                    onClick = { showMoreMenu = false; showPageManager = true }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pdf_info_title)) },
                                leadingIcon = { Icon(Icons.Rounded.Info, contentDescription = null) },
                                onClick = { showMoreMenu = false; showInfoSheet = true }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pdf_export_jpegs)) },
                                leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) },
                                enabled = !isExportingImages && pageCount > 0,
                                onClick = {
                                    showMoreMenu = false
                                    isExportingImages = true
                                    scope.launch {
                                        val count = PdfExporter.exportPdfAsJpegs(context, activeUri, title)
                                        isExportingImages = false
                                        val msg = if (count > 0) {
                                            context.getString(R.string.pdf_export_jpegs_done, count)
                                        } else {
                                            context.getString(R.string.pdf_export_jpegs_failed)
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pdf_open_external)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
                                onClick = { showMoreMenu = false; shareOrOpenExternal(openExternal = true) }
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (errorMsg != null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(errorMsg!!, color = MaterialTheme.colorScheme.error)
            }
        } else {
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .onSizeChanged { viewportSize = it }
                        .pointerInput(activeUri, reloadNonce) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        zoomScale = 2.2f
                                    }
                                }
                            )
                        }
                        .pointerInput(activeUri, reloadNonce) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2 || zoomScale > 1.02f) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        if (zoomChange != 1f || (zoomScale > 1.02f && panChange != Offset.Zero)) {
                                            val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                                            zoomScale = nextScale
                                            val maxPanX = (viewportSize.width * (nextScale - 1f)) / 2f
                                            val maxPanY = (viewportSize.height * (nextScale - 1f)) / 2f
                                            if (nextScale > 1.01f) {
                                                panX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                                panY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                            } else {
                                                panX = 0f
                                                panY = 0f
                                            }
                                            if (pressedCount >= 2) event.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .graphicsLayer(scaleX = zoomScale, scaleY = zoomScale, translationX = panX, translationY = panY),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 72.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(pageCount, key = { it }) { index ->
                        val bmp by produceState<Bitmap?>(pageCache.get(index)?.takeIf { !it.isRecycled }, pdfHandle, index) {
                            val cached = pageCache.get(index)?.takeIf { !it.isRecycled }
                            if (cached != null) {
                                value = cached
                                return@produceState
                            }
                            val handle = pdfHandle ?: return@produceState
                            val rendered = withContext(Dispatchers.IO) { handle.renderPage(index) }
                            if (rendered != null) {
                                pageCache.put(index, rendered)
                                value = rendered
                            }
                        }
                        Surface(shape = RoundedCornerShape(12.dp), color = Color.White) {
                            if (bmp != null && !bmp!!.isRecycled) {
                                Image(
                                    bitmap = bmp!!.asImageBitmap(),
                                    contentDescription = stringResource(R.string.pdf_page_number, index + 1),
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Box(Modifier.fillMaxWidth().height(420.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }

                if (pageCount > 1) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showScrubber) {
                            PdfThumbnailScrubber(
                                pageCount = pageCount,
                                currentPageIndex = (currentPageNum - 1).coerceIn(0, pageCount - 1),
                                onJumpToPage = { idx ->
                                    scope.launch { listState.animateScrollToItem(idx) }
                                }
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.clickable { showScrubber = !showScrubber }
                        ) {
                            Text(
                                text = "$currentPageNum / $pageCount",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showInfoSheet) {
        PdfInfoSheet(
            title = title,
            uri = activeUri,
            pageCount = pageCount,
            onDismiss = { showInfoSheet = false }
        )
    }

    if (showPageManager && pageCount > 1) {
        PdfPageManagerSheet(
            key = activeUri,
            pageCount = pageCount,
            isBusy = isRebuildingPdf,
            onDismiss = { showPageManager = false },
            onSaveOrder = { orderSnapshot ->
                isRebuildingPdf = true
                scope.launch {
                    try {
                        pdfHandle?.closeSafely()
                        pdfHandle = null
                        pageCache.evictAll()
                        val rebuilt = PdfExporter.rebuildPdfWithPageOrder(context, activeUri, orderSnapshot)
                        val newUri = Uri.fromFile(rebuilt)
                        onPdfModified(newUri, rebuilt.nameWithoutExtension, orderSnapshot.size)
                        activeUri = newUri
                        reloadNonce++
                        showPageManager = false
                        Toast.makeText(context, pagesUpdatedLabel, Toast.LENGTH_SHORT).show()
                    } catch (t: Throwable) {
                        Toast.makeText(context, t.localizedMessage ?: previewFailedLabel, Toast.LENGTH_SHORT).show()
                    } finally {
                        isRebuildingPdf = false
                    }
                }
            }
        )
    }
}
