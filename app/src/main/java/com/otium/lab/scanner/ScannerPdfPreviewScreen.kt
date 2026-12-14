package com.otium.lab.scanner

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private class SafePdfHandle(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    private val mutex = Mutex()
    private var closed = false
    val pageCount: Int = renderer.pageCount

    suspend fun renderPage(index: Int, targetWidth: Int = 1080): Bitmap? = mutex.withLock {
        if (closed || index !in 0 until pageCount) return@withLock null
        val page = renderer.openPage(index)
        try {
            val h = (targetWidth * (page.height.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(100)
            Bitmap.createBitmap(targetWidth, h, Bitmap.Config.ARGB_8888).apply {
                eraseColor(AndroidColor.WHITE)
                page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        } finally {
            page.close()
        }
    }

    suspend fun closeSafely() = mutex.withLock {
        if (!closed) {
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }
}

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
    var pageCount by remember(activeUri) { mutableIntStateOf(0) }
    var errorMsg by remember(activeUri) { mutableStateOf<String?>(null) }
    var isExportingImages by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var isRebuildingPdf by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()
    val currentPageNum by remember { derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) } }
    var pdfHandle by remember(activeUri) { mutableStateOf<SafePdfHandle?>(null) }
    val pageCache = remember(activeUri) {
        object : LruCache<Int, Bitmap>(8) {
            override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) {
                if (evicted && !oldValue.isRecycled) oldValue.recycle()
            }
        }
    }

    LaunchedEffect(activeUri) {
        withContext(Dispatchers.IO) {
            try {
                val pfd = if (activeUri.scheme == "file") {
                    ParcelFileDescriptor.open(File(activeUri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(activeUri, "r")
                        ?: throw IllegalArgumentException("تعذر فتح الملف")
                }
                val handle = SafePdfHandle(pfd, PdfRenderer(pfd))
                pageCount = handle.pageCount
                pdfHandle = handle
            } catch (t: Throwable) {
                errorMsg = t.localizedMessage ?: "تعذر معاينة المستند"
            }
        }
    }

    DisposableEffect(activeUri) {
        onDispose {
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
            context.startActivity(
                Intent.createChooser(intent, if (openExternal) "فتح بواسطة" else "مشاركة المستند")
            )
        } catch (_: Exception) {
            Toast.makeText(context, "تعذر فتح المستند", Toast.LENGTH_SHORT).show()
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
                                text = "$pageCount صفحة",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = { shareOrOpenExternal(openExternal = false) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "مشاركة")
                    }
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "خيارات")
                        }
                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            if (pageCount > 1) {
                                DropdownMenuItem(
                                    text = { Text("إدارة الصفحات") },
                                    leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                    enabled = !isRebuildingPdf,
                                    onClick = { showMoreMenu = false; showPageManager = true }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("تصدير كصور JPEG") },
                                leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) },
                                enabled = !isExportingImages && pageCount > 0,
                                onClick = {
                                    showMoreMenu = false
                                    isExportingImages = true
                                    scope.launch {
                                        val count = PdfExporter.exportPdfAsJpegs(context, activeUri, title)
                                        isExportingImages = false
                                        Toast.makeText(
                                            context,
                                            if (count > 0) "تم تصدير $count صورة إلى المعرض" else "تعذر تصدير الصور",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("فتح في تطبيق آخر") },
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
                        .pointerInput(activeUri) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2 || zoomScale > 1.02f) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        if (zoomChange != 1f || (zoomScale > 1.02f && panChange != androidx.compose.ui.geometry.Offset.Zero)) {
                                            val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                                            zoomScale = nextScale
                                            panX = if (nextScale > 1f) {
                                                (panX + panChange.x).coerceIn(-600f, 600f)
                                            } else {
                                                0f
                                            }
                                            if (pressedCount >= 2) {
                                                event.changes.forEach { it.consume() }
                                            }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale,
                            translationX = panX
                        ),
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
                                    contentDescription = "الصفحة ${index + 1}",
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
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 14.dp)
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

    if (showPageManager && pageCount > 1) {
        val editableOrder = remember(activeUri, pageCount) {
            mutableStateListOf<Int>().apply { addAll(0 until pageCount) }
        }
        ModalBottomSheet(
            onDismissRequest = { if (!isRebuildingPdf) showPageManager = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "إدارة صفحات المستند (${editableOrder.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(editableOrder, key = { _, pageIdx -> pageIdx }) { pos, pageIdx ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "الصفحة ${pageIdx + 1}",
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    enabled = pos > 0 && !isRebuildingPdf,
                                    onClick = {
                                        val item = editableOrder.removeAt(pos)
                                        editableOrder.add(pos - 1, item)
                                    }
                                ) {
                                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "أعلى")
                                }
                                IconButton(
                                    enabled = pos < editableOrder.lastIndex && !isRebuildingPdf,
                                    onClick = {
                                        val item = editableOrder.removeAt(pos)
                                        editableOrder.add(pos + 1, item)
                                    }
                                ) {
                                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "أسفل")
                                }
                                IconButton(
                                    enabled = editableOrder.size > 1 && !isRebuildingPdf,
                                    onClick = { editableOrder.removeAt(pos) }
                                ) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = "حذف الصفحة",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
                Button(
                    enabled = !isRebuildingPdf && editableOrder.isNotEmpty(),
                    onClick = {
                        val orderSnapshot = editableOrder.toList()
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
                                showPageManager = false
                                Toast.makeText(context, "تم تحديث صفحات المستند", Toast.LENGTH_SHORT).show()
                            } catch (t: Throwable) {
                                Toast.makeText(context, "تعذر تعديل الصفحات: ${t.localizedMessage ?: ""}", Toast.LENGTH_SHORT).show()
                            } finally {
                                isRebuildingPdf = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isRebuildingPdf) "جارٍ الحفظ..." else "حفظ الترتيب والحذف", fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }
}
