package com.otium.lab.library

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.otium.lab.R
import com.otium.lab.library.components.*
import com.otium.lab.scanner.PdfExporter
import com.otium.lab.scanner.components.DraftRecoveryBanner
import com.otium.lab.ui.components.ZoetPill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun LibraryScreen(
    documentStore: DocumentStore,
    refreshKey: Int = 0,
    hasUpdateBadge: Boolean = false,
    recoverableDraftCount: Int = 0,
    onRestoreDraft: () -> Unit = {},
    onDiscardDraft: () -> Unit = {},
    onOpenPdf: (Uri, String) -> Unit,
    onStartScan: () -> Unit = {},
    onImportImages: (List<Uri>) -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var documents by remember { mutableStateOf<List<StoredDocument>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearchBar by remember { mutableStateOf(false) }
    var showQuickTools by remember { mutableStateOf(false) }
    var documentToRename by remember { mutableStateOf<StoredDocument?>(null) }
    var documentToFolder by remember { mutableStateOf<StoredDocument?>(null) }
    var showBatchFolderDialog by remember { mutableStateOf(false) }
    var folderToManage by remember { mutableStateOf<String?>(null) }
    var pendingDeleteUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    val pendingDeleteDocs = remember { mutableStateMapOf<String, StoredDocument>() }
    var isInitialLoading by remember { mutableStateOf(true) }
    var selectedFilterIndex by remember { mutableIntStateOf(0) } // 0=All, 1=Favorites, 2=Scanned, 3=PDF
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var sortByName by remember { mutableStateOf(false) }
    var isGridView by remember { mutableStateOf(true) }
    var selectedUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var isMerging by remember { mutableStateOf(false) }

    DisposableEffect(documentStore) {
        onDispose {
            val remaining = pendingDeleteDocs.values.toList()
            if (remaining.isNotEmpty()) {
                pendingDeleteDocs.clear()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    remaining.forEach { documentStore.deleteDocument(it) }
                }
            }
        }
    }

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

    val galleryImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) onImportImages(uris)
    }

    val visibleDocs = remember(documents, pendingDeleteUris) {
        if (pendingDeleteUris.isEmpty()) documents else documents.filterNot { it.uriString in pendingDeleteUris }
    }
    val folders = remember(visibleDocs) {
        visibleDocs.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val hasFavorites = remember(visibleDocs) { visibleDocs.any { it.isPinned } }

    val filtered = remember(visibleDocs, selectedFilterIndex, selectedFolder, searchQuery, sortByName) {
        visibleDocs
            .filter { doc ->
                val matchesCategory = when (selectedFilterIndex) {
                    1 -> doc.isPinned
                    2 -> doc.isScanned
                    3 -> !doc.isScanned
                    else -> true
                }
                val matchesFolder = selectedFolder == null || doc.folder == selectedFolder
                val query = searchQuery.trim()
                val matchesSearch = query.isBlank() ||
                    doc.title.contains(query, ignoreCase = true) ||
                    doc.folder.contains(query, ignoreCase = true)
                matchesCategory && matchesFolder && matchesSearch
            }
            .let { list ->
                if (sortByName) {
                    list.sortedWith(compareByDescending<StoredDocument> { it.isPinned }.thenBy { it.title.lowercase() })
                } else {
                    list
                }
            }
    }

    fun shareDoc(doc: StoredDocument) {
        try {
            val shareUri = if (doc.uri.scheme == "file") {
                val file = File(doc.uri.path ?: "")
                if (!file.exists()) {
                    Toast.makeText(context, context.getString(R.string.pdf_open_failed), Toast.LENGTH_SHORT).show()
                    return
                }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            } else doc.uri
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_document)))
        } catch (_: Exception) {
            Toast.makeText(context, context.getString(R.string.pdf_open_failed), Toast.LENGTH_SHORT).show()
        }
    }

    fun deleteWithUndo(doc: StoredDocument) {
        pendingDeleteDocs[doc.uriString] = doc
        pendingDeleteUris = pendingDeleteUris + doc.uriString
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = context.getString(R.string.deleted_undo_prompt, doc.title),
                actionLabel = context.getString(R.string.action_undo),
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                pendingDeleteDocs.remove(doc.uriString)
                pendingDeleteUris = pendingDeleteUris - doc.uriString
            } else {
                val removed = pendingDeleteDocs.remove(doc.uriString)
                if (removed != null) {
                    val updated = withContext(Dispatchers.IO) {
                        documentStore.deleteDocument(removed)
                        documentStore.getDocuments()
                    }
                    documents = updated
                }
                pendingDeleteUris = pendingDeleteUris - doc.uriString
            }
        }
    }

    fun togglePin(doc: StoredDocument) {
        scope.launch(Dispatchers.IO) {
            documentStore.togglePinned(doc.uri)
            val updated = documentStore.getDocuments()
            withContext(Dispatchers.Main) { documents = updated }
        }
    }

    val undoLabel = stringResource(R.string.action_undo)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (selectedUris.isEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmallFloatingActionButton(
                        onClick = { showQuickTools = true },
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.tools_fab_desc))
                    }
                    ExtendedFloatingActionButton(
                        onClick = onStartScan,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        icon = { Icon(Icons.Rounded.CameraAlt, contentDescription = null) },
                        text = { Text(stringResource(R.string.scan_fab_label), fontWeight = FontWeight.Bold) }
                    )
                }
            }
        }
    ) { scaffoldPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .statusBarsPadding()
        ) {
            // Contextual multi-select bar OR clean single Top Bar
            if (selectedUris.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { selectedUris = emptyList() }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_cancel))
                        }
                        Text(
                            text = stringResource(R.string.selected_count, selectedUris.size),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            selectedUris = if (selectedUris.size == filtered.size) emptyList()
                            else filtered.map { it.uriString }
                        }) {
                            Icon(Icons.Rounded.SelectAll, contentDescription = stringResource(R.string.select_all))
                        }
                        IconButton(onClick = { showBatchFolderDialog = true }) {
                            Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = stringResource(R.string.move_to_folder))
                        }
                        if (selectedUris.size >= 2) {
                            TextButton(
                                enabled = !isMerging,
                                onClick = {
                                    val docsByUri = visibleDocs.associateBy { it.uriString }
                                    val targets = selectedUris.mapNotNull { docsByUri[it] }
                                    if (targets.size < 2) return@TextButton
                                    isMerging = true
                                    scope.launch {
                                        try {
                                            val updated = withContext(Dispatchers.IO) {
                                                val merged = PdfExporter.mergePdfUris(context, targets.map { it.uri })
                                                val mergedUri = Uri.fromFile(merged)
                                                val pages = PdfExporter.countPdfPages(context, mergedUri)
                                                documentStore.addOrUpdateDocument(
                                                    mergedUri,
                                                    merged.nameWithoutExtension,
                                                    isScanned = true,
                                                    total = pages
                                                )
                                                documentStore.getDocuments()
                                            }
                                            documents = updated
                                            selectedUris = emptyList()
                                            Toast.makeText(context, "تم دمج الملفات بنجاح", Toast.LENGTH_SHORT).show()
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (t: Throwable) {
                                            Toast.makeText(context, t.localizedMessage ?: "", Toast.LENGTH_LONG).show()
                                        } finally {
                                            isMerging = false
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.merge_pdf))
                            }
                        }
                        IconButton(onClick = {
                            val docsByUri = visibleDocs.associateBy { it.uriString }
                            val targets = selectedUris.mapNotNull { docsByUri[it] }
                            val targetUris = targets.map { it.uriString }.toSet()
                            selectedUris = emptyList()
                            targets.forEach { pendingDeleteDocs[it.uriString] = it }
                            pendingDeleteUris = pendingDeleteUris + targetUris
                            scope.launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = context.getString(R.string.selected_count, targets.size),
                                    actionLabel = undoLabel,
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    targetUris.forEach { pendingDeleteDocs.remove(it) }
                                    pendingDeleteUris = pendingDeleteUris - targetUris
                                } else {
                                    val toDelete = targetUris.mapNotNull { pendingDeleteDocs.remove(it) }
                                    if (toDelete.isNotEmpty()) {
                                        val updated = withContext(Dispatchers.IO) {
                                            toDelete.forEach { documentStore.deleteDocument(it) }
                                            documentStore.getDocuments()
                                        }
                                        documents = updated
                                    }
                                    pendingDeleteUris = pendingDeleteUris - targetUris
                                }
                            }
                        }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.delete_selected),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (isLandscape) 28.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Single compact calm Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (visibleDocs.isEmpty()) stringResource(R.string.empty_library_title)
                            else stringResource(R.string.library_local_count, visibleDocs.size),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (visibleDocs.isNotEmpty()) {
                            IconButton(onClick = {
                                showSearchBar = !showSearchBar
                                if (!showSearchBar) searchQuery = ""
                            }) {
                                Icon(
                                    imageVector = if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search,
                                    contentDescription = stringResource(R.string.search_label)
                                )
                            }
                            IconButton(onClick = { isGridView = !isGridView }) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                                    contentDescription = stringResource(if (isGridView) R.string.view_list else R.string.view_grid)
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            BadgedBox(
                                badge = {
                                    if (hasUpdateBadge) Badge(containerColor = MaterialTheme.colorScheme.primary)
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = stringResource(R.string.settings)
                                )
                            }
                        }
                    }
                }

                // Non-blocking draft recovery banner
                if (recoverableDraftCount > 0) {
                    DraftRecoveryBanner(
                        pageCount = recoverableDraftCount,
                        onRestore = onRestoreDraft,
                        onDiscard = onDiscardDraft
                    )
                }

                // Collapsible Search Bar (zero wasted vertical space by default)
                AnimatedVisibility(visible = showSearchBar || searchQuery.isNotEmpty()) {
                    DocumentSearchBar(query = searchQuery, onQueryChange = { searchQuery = it })
                }

                // ONE unified Smart Filter Strip (Categories + User Folders + Sort toggle)
                if (visibleDocs.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item {
                            ZoetPill(
                                label = stringResource(R.string.all_documents),
                                selected = selectedFilterIndex == 0 && selectedFolder == null,
                                onClick = { selectedFilterIndex = 0; selectedFolder = null }
                            )
                        }
                        if (hasFavorites || selectedFilterIndex == 1) {
                            item {
                                ZoetPill(
                                    label = stringResource(R.string.filter_favorites),
                                    selected = selectedFilterIndex == 1,
                                    onClick = { selectedFilterIndex = if (selectedFilterIndex == 1) 0 else 1 }
                                )
                            }
                        }
                        item {
                            ZoetPill(
                                label = stringResource(R.string.filter_scanned),
                                selected = selectedFilterIndex == 2,
                                onClick = { selectedFilterIndex = if (selectedFilterIndex == 2) 0 else 2 }
                            )
                        }
                        item {
                            ZoetPill(
                                label = stringResource(R.string.filter_pdf),
                                selected = selectedFilterIndex == 3,
                                onClick = { selectedFilterIndex = if (selectedFilterIndex == 3) 0 else 3 }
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
                        if (visibleDocs.size > 1) {
                            item {
                                ZoetPill(
                                    label = stringResource(if (sortByName) R.string.sort_alpha else R.string.sort_recent),
                                    selected = sortByName,
                                    onClick = { sortByName = !sortByName }
                                )
                            }
                        }
                    }
                }

                if (!isInitialLoading) {
                    if (visibleDocs.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize().padding(bottom = 84.dp), contentAlignment = Alignment.Center) {
                            EmptyLibraryState(onStartScan = onStartScan)
                        }
                    } else if (filtered.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize().padding(bottom = 84.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(stringResource(R.string.search_empty_title), fontWeight = FontWeight.Bold)
                                OutlinedButton(onClick = {
                                    searchQuery = ""
                                    selectedFilterIndex = 0
                                    selectedFolder = null
                                }) {
                                    Text(stringResource(R.string.search_empty_clear))
                                }
                            }
                        }
                    } else if (isGridView) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (isLandscape) 3 else 2),
                            contentPadding = PaddingValues(bottom = 96.dp),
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
                                    onTogglePin = { togglePin(doc) },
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
                                    onDelete = { deleteWithUndo(doc) }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                    onTogglePin = { togglePin(doc) },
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
                                    onDelete = { deleteWithUndo(doc) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQuickTools) {
        QuickToolsSheet(
            onScanCamera = onStartScan,
            onImportPdf = { openPdfLauncher.launch(arrayOf("application/pdf")) },
            onImagesToPdf = { galleryImportLauncher.launch("image/*") },
            onMergePdfs = {
                if (visibleDocs.size >= 2) {
                    selectedUris = visibleDocs.take(2).map { it.uriString }
                } else {
                    openPdfLauncher.launch(arrayOf("application/pdf"))
                }
            },
            onDismiss = { showQuickTools = false }
        )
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

    if (showBatchFolderDialog) {
        DocumentFolderDialog(
            initialFolder = "",
            existingFolders = folders,
            onConfirm = { newFolder ->
                val docsByUri = visibleDocs.associateBy { it.uriString }
                val uris = selectedUris.mapNotNull { docsByUri[it]?.uri }
                showBatchFolderDialog = false
                selectedUris = emptyList()
                scope.launch(Dispatchers.IO) {
                    documentStore.updateFolderBatch(uris, newFolder)
                    val updated = documentStore.getDocuments()
                    withContext(Dispatchers.Main) { documents = updated }
                }
            },
            onDismiss = { showBatchFolderDialog = false }
        )
    }

    folderToManage?.let { folderName ->
        var newFolderName by remember(folderName) { mutableStateOf(folderName) }
        AlertDialog(
            onDismissRequest = { folderToManage = null },
            shape = RoundedCornerShape(20.dp),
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
                }) { Text(stringResource(R.string.action_save)) }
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
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}
