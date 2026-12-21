package com.otium.lab.ui

import android.app.Activity
import android.content.res.Configuration
import android.net.Uri
import android.view.View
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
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
import com.otium.lab.scanner.components.DraftRecoveryDialog
import com.otium.lab.ui.components.AppDestination
import com.otium.lab.ui.components.AppNavigationShell
import com.otium.lab.ui.components.SettingsSheet
import com.otium.lab.ui.theme.OtiumShapes
import com.otium.lab.ui.theme.OtiumTypography
import com.otium.lab.ui.theme.ThemePreferences
import com.otium.lab.update.UpdateManager
import com.otium.lab.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OtiumApp(
    initialPdfUri: Uri? = null,
    initialPdfTitle: String? = null,
    incomingImageUris: List<Uri> = emptyList(),
    onConsumedIncomingImages: () -> Unit = {},
    launchQuickScan: Boolean = false,
    onConsumedQuickScan: () -> Unit = {}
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
    val updateManager = remember { UpdateManager(context) }

    var currentDestination by remember { mutableStateOf(AppDestination.LIBRARY) }
    var activePdfUri by remember { mutableStateOf(initialPdfUri) }
    var activePdfTitle by remember { mutableStateOf(initialPdfTitle ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    val libraryChangeVersion by documentStore.changes.collectAsState()
    var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var lastBackPressedTime by remember { mutableLongStateOf(0L) }
    val exitPromptText = stringResource(R.string.exit_prompt)

    LaunchedEffect(Unit) {
        updateManager.checkForUpdates().collect { updateState = it }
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

    LaunchedEffect(launchQuickScan) {
        if (launchQuickScan) {
            activePdfUri = null
            scanSession.clearSession()
            currentDestination = AppDestination.SCANNER
            onConsumedQuickScan()
        }
    }

    BackHandler(enabled = activePdfUri != null) { activePdfUri = null }
    BackHandler(enabled = activePdfUri == null && scanSession.capturedImageBytes != null) {
        if (!scanSession.isStagingPage) scanSession.cancelCropOrEdit()
    }
    BackHandler(enabled = activePdfUri == null && scanSession.isReviewingBatch) {
        scanSession.closeReview()
    }
    BackHandler(
        enabled = activePdfUri == null && scanSession.capturedImageBytes == null &&
            !scanSession.isReviewingBatch && currentDestination == AppDestination.SCANNER
    ) {
        scanSession.clearSession()
        currentDestination = AppDestination.LIBRARY
    }
    BackHandler(
        enabled = activePdfUri == null && scanSession.capturedImageBytes == null &&
            currentDestination == AppDestination.LIBRARY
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
            insetsController.isAppearanceLightStatusBars = currentTheme.isLightAppearance
            insetsController.isAppearanceLightNavigationBars = currentTheme.isLightAppearance
        }
    }

    val layoutDirection = if (LocalConfiguration.current.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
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
                        onStampSignature = scanSession::stampSignatureOnPage,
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
                        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                        AppNavigationShell(
                            currentDestination = currentDestination,
                            isLandscape = isLandscape,
                            onSelectDestination = { destination ->
                                if (destination == AppDestination.SCANNER) scanSession.clearSession()
                                currentDestination = destination
                            }
                        ) {
                            LibraryScreen(
                                documentStore = documentStore,
                                refreshKey = libraryChangeVersion,
                                hasUpdateBadge = updateState is UpdateState.Available || updateState is UpdateState.ReadyToInstall,
                                onOpenPdf = { uri, title -> activePdfUri = uri; activePdfTitle = title },
                                onStartScan = {
                                    scanSession.clearSession()
                                    currentDestination = AppDestination.SCANNER
                                },
                                onOpenSettings = { showSettings = true }
                            )
                        }
                    }
                }

                if (showSettings) {
                    SettingsSheet(
                        themePreferences = themePreferences,
                        documentStore = documentStore,
                        updateState = updateState,
                        onCheckUpdates = {
                            scope.launch { updateManager.checkForUpdates().collect { updateState = it } }
                        },
                        onDownloadUpdate = { info ->
                            scope.launch { updateManager.downloadUpdate(info).collect { updateState = it } }
                        },
                        onInstallUpdate = { file -> updateManager.installApk(file) },
                        onLibraryChanged = { documentStore.notifyChanged() },
                        onDismiss = { showSettings = false }
                    )
                }

                if (scanSession.hasRecoverableDraft && activePdfUri == null &&
                    scanSession.capturedImageBytes == null && !scanSession.isReviewingBatch &&
                    currentDestination == AppDestination.LIBRARY
                ) {
                    DraftRecoveryDialog(
                        pageCount = scanSession.recoverableDraftCount,
                        onRestore = {
                            scanSession.restoreDraft {
                                currentDestination = AppDestination.SCANNER
                            }
                        },
                        onDiscard = { scanSession.discardDraft() }
                    )
                }

                if (scanSession.isExportingPdf || scanSession.isStagingPage) {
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
}
