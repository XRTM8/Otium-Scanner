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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Share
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
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pageCount by remember(uri) { mutableIntStateOf(0) }
    var errorMsg by remember(uri) { mutableStateOf<String?>(null) }
    var isExportingImages by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var pdfHandle by remember(uri) { mutableStateOf<SafePdfHandle?>(null) }
    val pageCache = remember(uri) {
        object : LruCache<Int, Bitmap>(8) {
            override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) {
                if (evicted && !oldValue.isRecycled) oldValue.recycle()
            }
        }
    }

    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            try {
                val pfd = if (uri.scheme == "file") {
                    ParcelFileDescriptor.open(File(uri.path ?: ""), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(uri, "r")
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

    DisposableEffect(uri) {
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
            val shareUri = if (uri.scheme == "file") {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(uri.path ?: ""))
            } else uri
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
                    IconButton(
                        enabled = !isExportingImages && pageCount > 0,
                        onClick = {
                            isExportingImages = true
                            scope.launch {
                                val count = PdfExporter.exportPdfAsJpegs(context, uri, title)
                                isExportingImages = false
                                Toast.makeText(
                                    context,
                                    if (count > 0) "تم تصدير $count صورة إلى المعرض" else "تعذر تصدير الصور",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = "تصدير كصور JPEG")
                    }
                    IconButton(onClick = { shareOrOpenExternal(openExternal = true) }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "فتح في تطبيق آخر")
                    }
                    IconButton(onClick = { shareOrOpenExternal(openExternal = false) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "مشاركة")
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .background(MaterialTheme.colorScheme.background)
                    .pointerInput(uri) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (zoomScale * zoom).coerceIn(1f, 3.5f)
                            zoomScale = nextScale
                            if (nextScale > 1f) {
                                panX = (panX + pan.x).coerceIn(-600f, 600f)
                            } else {
                                panX = 0f
                            }
                        }
                    }
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panX
                    ),
                contentPadding = PaddingValues(16.dp),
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
        }
    }
}
