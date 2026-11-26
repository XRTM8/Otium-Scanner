package com.otium.lab.scanner

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerPdfPreviewScreen(
    uri: Uri,
    title: String,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var pageCount by remember(uri) { mutableIntStateOf(0) }
    var errorMsg by remember(uri) { mutableStateOf<String?>(null) }

    val rendererHolder = remember(uri) {
        mutableStateOf<Pair<ParcelFileDescriptor, PdfRenderer>?>(null)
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
                val r = PdfRenderer(pfd)
                pageCount = r.pageCount
                rendererHolder.value = pfd to r
            } catch (t: Throwable) {
                errorMsg = t.localizedMessage ?: "تعذر معاينة المستند"
            }
        }
    }

    DisposableEffect(uri) {
        onDispose {
            rendererHolder.value?.let { (pfd, r) ->
                runCatching { r.close() }
                runCatching { pfd.close() }
            }
        }
    }

    BackHandler(onBack = onClose)

    fun shareOrOpenExternal(preferOtiumReader: Boolean) {
        try {
            val shareUri = if (uri.scheme == "file") {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(uri.path ?: ""))
            } else uri
            val intent = Intent(if (preferOtiumReader) Intent.ACTION_VIEW else Intent.ACTION_SEND).apply {
                if (preferOtiumReader) {
                    setDataAndType(shareUri, "application/pdf")
                    setPackage("com.otium.lab")
                } else {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (preferOtiumReader) {
                try {
                    context.startActivity(intent)
                } catch (_: Exception) {
                    val generic = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(shareUri, "application/pdf")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(generic, "فتح بواسطة"))
                }
            } else {
                context.startActivity(Intent.createChooser(intent, "مشاركة المستند"))
            }
        } catch (_: Exception) {
            Toast.makeText(context, "تعذر فتح المستند", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = { shareOrOpenExternal(preferOtiumReader = true) }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "فتح في Otium Reader")
                    }
                    IconButton(onClick = { shareOrOpenExternal(preferOtiumReader = false) }) {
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
                modifier = Modifier.fillMaxSize().padding(padding).background(Color(0xFF111827)),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(pageCount) { index ->
                    val bmp by produceState<Bitmap?>(null, rendererHolder.value, index) {
                        val pair = rendererHolder.value ?: return@produceState
                        value = withContext(Dispatchers.IO) {
                            synchronized(pair.second) {
                                val page = pair.second.openPage(index)
                                try {
                                    val w = 1080
                                    val h = (w * (page.height.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(100)
                                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                                        eraseColor(AndroidColor.WHITE)
                                        page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                } finally {
                                    page.close()
                                }
                            }
                        }
                    }
                    Surface(shape = RoundedCornerShape(10.dp), color = Color.White) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp!!.asImageBitmap(),
                                contentDescription = "الصفحة ${index + 1}",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Box(Modifier.fillMaxWidth().height(420.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}
