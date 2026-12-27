package com.otium.lab.ui

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.otium.lab.R
import com.otium.lab.core.extensions.findActivity
import com.otium.lab.library.DocumentStore
import com.otium.lab.library.LibraryScreen
import com.otium.lab.scanner.CameraScannerScreen
import com.otium.lab.scanner.CropAndFilterScreen
import com.otium.lab.scanner.ScanReviewScreen
import com.otium.lab.scanner.ScanSessionState
import com.otium.lab.scanner.ScannerPdfPreviewScreen
import com.otium.lab.ui.components.AppDestination
import com.otium.lab.ui.components.SettingsSheet
import com.otium.lab.ui.theme.OtiumShapes
import com.otium.lab.ui.theme.OtiumTypography
import com.otium.lab.ui.theme.ThemePreferences
import com.otium.lab.update.UpdateManager
import com.otium.lab.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val UPDATE_PREFS_NAME = "otium_update_prefs"
private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
private const val UPDATE_CHECK_COOLDOWN_MS = 24L * 60L * 60L * 1000L

@Composable
fun OtiumApp(
    initialPdfUri: Uri? = null,
    initialPdfTitle: String? = null,
    onPdfUriConsumed: () -> Unit = {},
    incomingImageUris: List<Uri> = emptyList(),
    onConsumedIncomingImages: () -> Unit = {},
    launchQuickScan: Boolean = false,
    onConsumedQuickScan: () -> Unit = {},
    volumeShutterTick: Int = 0,
    onScannerActiveChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val documentStore = remember { DocumentStore(context) }
    val themePreferences = remember { ThemePreferences(context) }
    val scanSession = remember {
        ScanSessionState(
            context = context,
            scope = scope,
            documentStore = documentStore,
            onMessage = { message, isLong ->
                val duration = if (isLong) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                Toast.makeText(context, message, duration).show()
            }
        )
    }
    val updateManager = remember { UpdateManager(context.applicationContext) }
    val updatePrefs = remember {
        context.applicationContext.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)
    }

    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.LIBRARY) }
    var activePdfUri by rememberSaveable { mutableStateOf(initialPdfUri) }
    var activePdfTitle by rememberSaveable { mutableStateOf(initialPdfTitle ?: "") }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val libraryChangeVersion by documentStore.changes.collectAsState()
    var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var updateCheckJob by remember { mutableStateOf<Job?>(null) }
    var updateDownloadJob by remember { mutableStateOf<Job?>(null) }
    var lastBackPressedTime by remember { mutableLongStateOf(0L) }
    val exitPromptText = stringResource(R.string.exit_prompt)

    val triggerUpdateCheck: (Boolean) -> Unit = remember(updateManager, updatePrefs, scope) {
        { force ->
            if (updateCheckJob?.isActive != true) {
                val now = System.currentTimeMillis()
                val lastCheck = updatePrefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)
                if (force || now - lastCheck >= UPDATE_CHECK_COOLDOWN_MS) {
                    updatePrefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, now).apply()
                    updateCheckJob = scope.launch {
                        updateManager.checkForUpdates().collect { updateState = it }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        triggerUpdateCheck(false)
    }

    LaunchedEffect(initialPdfUri) {
        if (initialPdfUri != null) {
            val resolved = withContext(Dispatchers.IO) {
                val title = initialPdfTitle ?: DocumentStore.resolveDisplayName(context, initialPdfUri)
                documentStore.addOrUpdateDocument(initialPdfUri, title)
                title
            }
            activePdfTitle = resolved
            activePdfUri = initialPdfUri
            onPdfUriConsumed()
        }
    }

    LaunchedEffect(incomingImageUris) {
        if (incomingImageUris.isNotEmpty()) {
            activePdfUri = null
            scanSession.clearSession()
            currentDestination = AppDestination.SCANNER
            scanSession.importGalleryImages(incomingImageUris)
            onConsumedIncomingImages()
        }
    }

    val scannerVisible = activePdfUri == null &&
        scanSession.capturedImageBytes == null &&
        !scanSession.isReviewingBatch &&
        currentDestination == AppDestination.SCANNER

    LaunchedEffect(scannerVisible) {
        onScannerActiveChanged(scannerVisible)
    }

    LaunchedEffect(launchQuickScan) {
        if (launchQuickScan) {
            activePdfUri = null
            scanSession.clearSession()
            currentDestination = AppDestination.SCANNER
            onConsumedQuickScan()
        }
    }

    val isBlockingBusy = scanSession.isExportingPdf || scanSession.isStagingPage

    BackHandler(enabled = !isBlockingBusy && activePdfUri != null) { activePdfUri = null }
    BackHandler(enabled = !isBlockingBusy && activePdfUri == null && scanSession.capturedImageBytes != null) {
        scanSession.cancelCropOrEdit()
    }
    BackHandler(enabled = !isBlockingBusy && activePdfUri == null && scanSession.isReviewingBatch) {
        scanSession.closeReview()
    }
    BackHandler(
        enabled = !isBlockingBusy && activePdfUri == null && scanSession.capturedImageBytes == null &&
            !scanSession.isReviewingBatch && currentDestination == AppDestination.SCANNER
    ) {
        scanSession.clearSession()
        currentDestination = AppDestination.LIBRARY
    }
    BackHandler(
        enabled = !isBlockingBusy && activePdfUri == null && scanSession.capturedImageBytes == null &&
            !scanSession.isReviewingBatch && currentDestination == AppDestination.LIBRARY
    ) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressedTime < 2000L) (context as? Activity)?.finish()
        else {
            lastBackPressedTime = now
            Toast.makeText(context, exitPromptText, Toast.LENGTH_SHORT).show()
        }
    }

    val view = LocalView.current
    val currentTheme = themePreferences.currentTheme.value
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = currentTheme.isLightAppearance && !scannerVisible
            insetsController.isAppearanceLightNavigationBars = currentTheme.isLightAppearance
        }
    }

    MaterialTheme(
        colorScheme = themePreferences.getColorScheme(),
        typography = OtiumTypography,
        shapes = OtiumShapes
    ) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when {
                activePdfUri != null -> ScannerPdfPreviewScreen(
                    uri = activePdfUri!!,
                    title = activePdfTitle,
                    onPdfModified = { newUri, newTitle, newPages ->
                        scope.launch(Dispatchers.IO) {
                            documentStore.addOrUpdateDocument(
                                uri = newUri,
                                title = newTitle,
                                isScanned = true,
                                total = newPages
                            )
                        }
                        activePdfUri = newUri
                        activePdfTitle = newTitle
                    },
                    onClose = { activePdfUri = null }
                )
                scanSession.capturedImageBytes != null -> CropAndFilterScreen(
                    rawImageBytes = scanSession.capturedImageBytes!!,
                    pageNumber = (scanSession.editingPageIndex ?: scanSession.accumulatedPageFiles.size) + 1,
                    onAddMore = { bmp -> scanSession.addPageAndContinue(bmp) },
                    onSavePdfWithOptions = { bmp, title, quality, pageSize ->
                        scanSession.saveWithLastPage(bmp, title, quality, pageSize) { uri, savedTitle ->
                            activePdfUri = uri
                            activePdfTitle = savedTitle
                            currentDestination = AppDestination.LIBRARY
                        }
                    },
                    onCancel = { scanSession.cancelCropOrEdit() }
                )
                scanSession.isReviewingBatch -> ScanReviewScreen(
                    pages = scanSession.accumulatedPageFiles.toList(),
                    isBusy = scanSession.isStagingPage || scanSession.isExportingPdf,
                    onBack = { scanSession.closeReview() },
                    onMove = scanSession::movePage,
                    onRotate = scanSession::rotatePage,
                    onDeskew = scanSession::deskewPage,
                    onSplitBook = { idx -> scanSession.splitBookPage(idx, applyDewarp = true) },
                    canUndoPage = scanSession::canUndoPage,
                    canRedoPage = scanSession::canRedoPage,
                    onUndoPage = scanSession::undoPageEdit,
                    onRedoPage = scanSession::redoPageEdit,
                    onStampSignature = scanSession::stampSignatureOnPage,
                    onApplyEditBitmap = scanSession::updatePageWithBitmap,
                    onEditPage = scanSession::startReEditPage,
                    onDelete = scanSession::removePage,
                    onApplyFilterAll = scanSession::applyFilterToAllPages,
                    onSaveWithOptions = { title, quality, pageSize ->
                        scanSession.saveBatch(title, quality, pageSize) { uri, savedTitle ->
                            activePdfUri = uri
                            activePdfTitle = savedTitle
                            currentDestination = AppDestination.LIBRARY
                        }
                    }
                )
                currentDestination == AppDestination.SCANNER -> CameraScannerScreen(
                    pageCount = scanSession.accumulatedPageFiles.size,
                    lastPageFile = scanSession.accumulatedPageFiles.lastOrNull(),
                    volumeShutterTick = volumeShutterTick,
                    onImageCaptured = { bytes -> scanSession.capturedImageBytes = bytes },
                    onQuickBatchCapture = { bytes -> scanSession.quickProcessAndStagePage(bytes) },
                    onMultipleGallerySelected = { uris -> scanSession.importGalleryImages(uris) },
                    onIdCardCaptured = { front, back -> scanSession.stitchIdCardAndStage(front, back) },
                    onFinishBatch = { scanSession.reviewBatch() },
                    onClose = {
                        scanSession.clearSession()
                        currentDestination = AppDestination.LIBRARY
                    }
                )
                else -> {
                    LibraryScreen(
                        documentStore = documentStore,
                        refreshKey = libraryChangeVersion,
                        hasUpdateBadge = updateState is UpdateState.Available || updateState is UpdateState.ReadyToInstall,
                        recoverableDraftCount = if (scanSession.hasRecoverableDraft) scanSession.recoverableDraftCount else 0,
                        onRestoreDraft = {
                            scanSession.restoreDraft {
                                currentDestination = AppDestination.SCANNER
                            }
                        },
                        onDiscardDraft = { scanSession.discardDraft() },
                        onOpenPdf = { uri, title -> activePdfUri = uri; activePdfTitle = title },
                        onStartScan = {
                            scanSession.clearSession()
                            currentDestination = AppDestination.SCANNER
                        },
                        onImportImages = { uris ->
                            scanSession.clearSession()
                            currentDestination = AppDestination.SCANNER
                            scanSession.importGalleryImages(uris)
                        },
                        onOpenSettings = { showSettings = true }
                    )
                }
            }

            if (showSettings) {
                SettingsSheet(
                    themePreferences = themePreferences,
                    documentStore = documentStore,
                    updateState = updateState,
                    onCheckUpdates = { triggerUpdateCheck(true) },
                    onDownloadUpdate = { info ->
                        if (updateDownloadJob?.isActive != true) {
                            updateDownloadJob = scope.launch {
                                updateManager.downloadUpdate(info).collect { updateState = it }
                            }
                        }
                    },
                    onInstallUpdate = { file -> updateManager.installApk(file) },
                    onLibraryChanged = { documentStore.notifyChanged() },
                    onDismiss = { showSettings = false }
                )
            }

            if (isBlockingBusy) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                stringResource(
                                    if (scanSession.isExportingPdf) R.string.creating_pdf
                                    else R.string.processing_page
                                ),
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
