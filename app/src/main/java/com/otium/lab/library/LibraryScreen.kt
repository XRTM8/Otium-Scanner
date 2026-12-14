package com.otium.lab.library

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.otium.lab.library.components.*
import com.otium.lab.scanner.PdfExporter
import com.otium.lab.ui.components.ZoetPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    documentStore: DocumentStore,
    refreshKey: Int = 0,
    hasUpdateBadge: Boolean = false,
    onOpenPdf: (Uri, String) -> Unit,
    onStartScan: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var documents by remember { mutableStateOf<List<StoredDocument>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var documentToRename by remember { mutableStateOf<StoredDocument?>(null) }
    var documentToFolder by remember { mutableStateOf<StoredDocument?>(null) }
    var documentToDelete by remember { mutableStateOf<StoredDocument?>(null) }
    var folderToManage by remember { mutableStateOf<String?>(null) }
    var isInitialLoading by remember { mutableStateOf(true) }
    var selectedFilterIndex by remember { mutableIntStateOf(0) }
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var sortByName by remember { mutableStateOf(false) }
    var isGridView by remember { mutableStateOf(true) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isMerging by remember { mutableStateOf(false) }

    LaunchedEffect(refreshKey) {
        documents = withContext(Dispatchers.IO) { documentStore.getDocuments() }
        isInitialLoading = false
    }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val resolvedTitle = DocumentStore.resolveDisplayName(context, uri)
                val pages = PdfExporter.countPdfPages(context, uri)
                documentStore.addOrUpdateDocument(uri, resolvedTitle, isScanned = false, total = pages)
                val updated = documentStore.getDocuments()
                withContext(Dispatchers.Main) { documents = updated; onOpenPdf(uri, resolvedTitle) }
            }
        }
    }

    val folders = remember(documents) { documents.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted() }
    val filtered = documents
        .filter { doc ->
            val matchesCategory = when (selectedFilterIndex) {
                1 -> doc.isScanned
                2 -> !doc.isScanned
                else -> true
            }
            val matchesFolder = selectedFolder == null || doc.folder == selectedFolder
            val matchesSearch = if (searchQuery.isBlank()) true else doc.title.contains(searchQuery.trim(), ignoreCase = true)
            matchesCategory && matchesFolder && matchesSearch
        }
        .let { list -> if (sortByName) list.sortedBy { it.title.lowercase() } else list }

    fun shareDoc(doc: StoredDocument) {
        try {
            val shareUri = if (doc.uri.scheme == "file") {
                val file = File(doc.uri.path ?: "")
                if (!file.exists()) {
                    Toast.makeText(context, "الملف غير موجود للمشاركة", Toast.LENGTH_SHORT).show()
                    return
                }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            } else doc.uri
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "مشاركة المستند"))
        } catch (_: Exception) {
            Toast.makeText(context, "تعذر مشاركة المستند", Toast.LENGTH_SHORT).show()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (selectedUris.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedUris = emptySet() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "إلغاء التحديد")
                    }
                    Text("${selectedUris.size} محدد", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (selectedUris.size >= 2) {
                        TextButton(
                            enabled = !isMerging,
                            onClick = {
                                val targets = documents.filter { it.uriString in selectedUris }
                                isMerging = true
                                scope.launch {
                                    try {
                                        val merged = PdfExporter.mergePdfUris(context, targets.map { it.uri })
                                        val mergedUri = Uri.fromFile(merged)
                                        withContext(Dispatchers.IO) {
                                            val pages = PdfExporter.countPdfPages(context, mergedUri)
                                            documentStore.addOrUpdateDocument(mergedUri, merged.nameWithoutExtension, isScanned = true, total = pages)
                                        }
                                        val updated = withContext(Dispatchers.IO) { documentStore.getDocuments() }
                                        documents = updated
                                        selectedUris = emptySet()
                                        Toast.makeText(context, "تم دمج الملفات بنجاح", Toast.LENGTH_SHORT).show()
                                    } catch (t: Throwable) {
                                        Toast.makeText(context, "تعذر الدمج: ${t.localizedMessage ?: ""}", Toast.LENGTH_LONG).show()
                                    } finally {
                                        isMerging = false
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("دمج PDF")
                        }
                    }
                    IconButton(onClick = {
                        val targets = documents.filter { it.uriString in selectedUris }
                        selectedUris = emptySet()
                        scope.launch(Dispatchers.IO) {
                            targets.forEach { documentStore.deleteDocument(it) }
                            val updated = documentStore.getDocuments()
                            withContext(Dispatchers.Main) { documents = updated }
                        }
                    }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "حذف المحدد", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (isLandscape) 32.dp else 18.dp)
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LibraryHeader(
                documentCount = documents.size,
                hasUpdateBadge = hasUpdateBadge,
                onOpenPdfPicker = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                onOpenSettings = onOpenSettings
            )
            if (documents.isNotEmpty()) {
                DocumentSearchBar(query = searchQuery, onQueryChange = { searchQuery = it })
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        DocumentFilterChips(
                            selectedFilterIndex = selectedFilterIndex,
                            totalCount = documents.size,
                            onSelectFilter = { selectedFilterIndex = it }
                        )
                    }
                    if (documents.size > 1) {
                        Spacer(modifier = Modifier.width(6.dp))
                        ZoetPill(
                            label = if (sortByName) "أبجدي" else "الأحدث",
                            selected = sortByName,
                            onClick = { sortByName = !sortByName }
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { isGridView = !isGridView },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = if (isGridView) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                            contentDescription = if (isGridView) "عرض قائمة" else "عرض شبكة",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            if (folders.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        ZoetPill(
                            label = "كل المجلدات",
                            selected = selectedFolder == null,
                            onClick = { selectedFolder = null }
                        )
                    }
                    items(folders) { folder ->
                        val isSelectedFolder = selectedFolder == folder
                        ZoetPill(
                            label = folder,
                            selected = isSelectedFolder,
                            onClick = { selectedFolder = if (isSelectedFolder) null else folder },
                            onLongClick = { folderToManage = folder }
                        )
                    }
                }
            }
            if (!isInitialLoading) {
                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(bottom = 84.dp), contentAlignment = Alignment.Center) {
                        EmptyLibraryState(onStartScan = onStartScan)
                    }
                } else if (isGridView) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(if (isLandscape) 3 else 2),
                        contentPadding = PaddingValues(bottom = if (isLandscape) 24.dp else 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        gridItems(filtered, key = { it.uriString }) { doc ->
                            val isSelected = doc.uriString in selectedUris
                            DocumentGridCard(
                                doc = doc,
                                isSelected = isSelected,
                                onClick = {
                                    if (selectedUris.isNotEmpty()) {
                                        selectedUris = if (isSelected) selectedUris - doc.uriString else selectedUris + doc.uriString
                                    } else {
                                        onOpenPdf(doc.uri, doc.title)
                                    }
                                },
                                onLongClick = {
                                    selectedUris = if (isSelected) selectedUris - doc.uriString else selectedUris + doc.uriString
                                },
                                onShare = { shareDoc(doc) },
                                onRename = { documentToRename = doc },
                                onAssignFolder = { documentToFolder = doc },
                                onExport = {
                                    scope.launch(Dispatchers.IO) {
                                        val ok = documentStore.exportToDownloads(doc)
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(context, if (ok) "تم حفظ نسخة في التنزيلات" else "تعذر التصدير", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                onDelete = { documentToDelete = doc }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = if (isLandscape) 24.dp else 96.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filtered, key = { it.uriString }) { doc ->
                            val isSelected = doc.uriString in selectedUris
                            DocumentCard(
                                doc = doc,
                                isSelected = isSelected,
                                onClick = {
                                    if (selectedUris.isNotEmpty()) {
                                        selectedUris = if (isSelected) selectedUris - doc.uriString else selectedUris + doc.uriString
                                    } else {
                                        onOpenPdf(doc.uri, doc.title)
                                    }
                                },
                                onLongClick = {
                                    selectedUris = if (isSelected) selectedUris - doc.uriString else selectedUris + doc.uriString
                                },
                                onShare = { shareDoc(doc) },
                                onRename = { documentToRename = doc },
                                onAssignFolder = { documentToFolder = doc },
                                onExport = {
                                    scope.launch(Dispatchers.IO) {
                                        val ok = documentStore.exportToDownloads(doc)
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(context, if (ok) "تم حفظ نسخة في التنزيلات" else "تعذر التصدير", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                onDelete = { documentToDelete = doc }
                            )
                        }
                    }
                }
            }
        }
    }

    if (documentToRename != null) {
        DocumentRenameDialog(
            initialTitle = documentToRename!!.title,
            onConfirm = { newTitle ->
                val doc = documentToRename!!
                documentToRename = null
                scope.launch(Dispatchers.IO) {
                    documentStore.renameDocument(doc, newTitle)
                    val updated = documentStore.getDocuments()
                    withContext(Dispatchers.Main) { documents = updated }
                }
            },
            onDismiss = { documentToRename = null }
        )
    }

    if (documentToFolder != null) {
        DocumentFolderDialog(
            initialFolder = documentToFolder!!.folder,
            existingFolders = folders,
            onConfirm = { newFolder ->
                val doc = documentToFolder!!
                documentToFolder = null
                scope.launch(Dispatchers.IO) {
                    documentStore.updateFolder(doc.uri, newFolder)
                    val updated = documentStore.getDocuments()
                    withContext(Dispatchers.Main) { documents = updated }
                }
            },
            onDismiss = { documentToFolder = null }
        )
    }

    if (documentToDelete != null) {
        DocumentDeleteDialog(
            documentTitle = documentToDelete!!.title,
            onConfirm = {
                val doc = documentToDelete!!
                documentToDelete = null
                scope.launch(Dispatchers.IO) {
                    documentStore.deleteDocument(doc)
                    val updated = documentStore.getDocuments()
                    withContext(Dispatchers.Main) { documents = updated }
                }
            },
            onDismiss = { documentToDelete = null }
        )
    }

    folderToManage?.let { folderName ->
        var newFolderName by remember(folderName) { mutableStateOf(folderName) }
        AlertDialog(
            onDismissRequest = { folderToManage = null },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            title = { Text("إدارة المجلد", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("اسم المجلد") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = folderName
                    val renamed = newFolderName.trim()
                    folderToManage = null
                    if (renamed.isNotBlank() && renamed != target) {
                        scope.launch(Dispatchers.IO) {
                            documentStore.renameFolder(target, renamed)
                            val updated = documentStore.getDocuments()
                            withContext(Dispatchers.Main) {
                                if (selectedFolder == target) selectedFolder = renamed
                                documents = updated
                            }
                        }
                    }
                }) { Text("حفظ الاسم") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val target = folderName
                    folderToManage = null
                    scope.launch(Dispatchers.IO) {
                        documentStore.deleteFolder(target)
                        val updated = documentStore.getDocuments()
                        withContext(Dispatchers.Main) {
                            if (selectedFolder == target) selectedFolder = null
                            documents = updated
                        }
                    }
                }) { Text("إزالة المجلد", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}
