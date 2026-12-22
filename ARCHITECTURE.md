# Otium Scanner — Modular Architecture & Engineering Standard

> **Rule:** Every feature must stay decoupled into single-responsibility modules: UI orchestrators, reusable components, pure domain/processing helpers, and durable storage.

---

## 1. Current Modular Feature Registry (v2.5 / v3.0 Phase 1)

| Feature Module | Core Orchestrator | Sub-Components | Storage / Processing / Models |
| :--- | :--- | :--- | :--- |
| **App Shell & Navigation** | `ui/OtiumApp.kt` | `ui/components/` (`AppNavigationShell`, `SettingsSheet`, `ZoetPill`) | `ui/theme/` (`ThemeManager`, `OtiumTypography`), `update/UpdateManager.kt` |
| **Document Library** | `library/LibraryScreen.kt` | `library/components/` (`DocumentCard`, `DocumentSearchBar`, `DocumentFilterChips`, `DocumentFolderDialog`, `DocumentRenameDialog`, `DocumentDeleteDialog`, `EmptyLibraryState`, `LibraryHeader`) | `library/DocumentStore.kt` (exposes reactive `changes: StateFlow<Int>`), `library/StoredDocument.kt`, `library/util/` (`DocumentExporter`, `DocumentNameResolver`, `LibraryBackupManager`, `PdfThumbnailLoader`), `core/database/OtiumDbHelper.kt` |
| **Camera Scanner & Crop** | `scanner/CameraScannerScreen.kt`, `scanner/CropAndFilterScreen.kt`, `scanner/ScanReviewScreen.kt` | `scanner/components/` (`ScannerViewfinder`, `ScannerTopBar`, `ScannerBottomBar`, `ScannerPermissionGate`, `DocumentCropOverlay`, `CropBottomActionBar`, `CropFilterBottomBar`, `CropFilterTopBar`, `DocumentSaveNameDialog`, `SignaturePadDialog`, `DraftRecoveryDialog`) | `scanner/ScanSessionState.kt`, `scanner/store/ScanDraftStorage.kt` (durable `filesDir/scan_draft` + `draft.json`), `scanner/util/ScanPageProcessor.kt`, `DocumentEdgeDetector.kt`, `DocumentRegionDetector.kt`, `ScanFilterEngine.kt`, `ImageProcessingUtils.kt`, `ScannerLiveAnalyzer.kt`, `ScannerCaptureHelper.kt`, `ScannerFocusHelper.kt`, `scanner/model/` (`CropFilterState`, `NormalizedQuad`, `ScanFilter`) |
| **PDF Export & Preview** | `scanner/ScannerPdfPreviewScreen.kt` | `scanner/components/` (`PdfPageManagerSheet`, `PdfInfoSheet`, `PdfThumbnailScrubber`) | `scanner/PdfExporter.kt`, `scanner/pdf/` (`SafePdfHandle`, `PdfPrintHelper`), `scanner/util/CompactPdfWriter.kt` |

---

## 2. Core Engineering Standards

1. **Durable Draft Persistence:**
   - In-progress scan pages live under `filesDir/scan_draft` via `ScanDraftStorage` with an atomic `draft.json` manifest.
   - Cache cleanup (`cacheDir`) never deletes active user drafts.
2. **Decoupled Processing:**
   - Image filtering, perspective warping, ID-card stitching, and signature stamping live in pure Kotlin helpers (`ScanPageProcessor`, `ScanFilterEngine`, `DocumentEdgeDetector`, `DocumentRegionDetector`), never inside Compose screens or state holders.
3. **Reactive Data Changes:**
   - `DocumentStore` exposes `changes: StateFlow<Int>` incremented on every mutation instead of requiring manual refresh counters in parent composables.
4. **Localization & Directionality:**
   - User-facing shell strings live in `res/values/strings.xml` and `res/values-en/strings.xml`.
   - `LayoutDirection` follows the active locale configuration rather than hardcoding RTL.
5. **Back Navigation Integrity:**
   - Every sub-screen, preview, crop editor, and batch review registers an explicit `BackHandler` returning to its logical parent.
6. **File Size Targets:**
   - Screen orchestrators: target **< 200–250 lines**.
   - Reusable components: target **< 150 lines**.
   - Dialogs and sheets live in dedicated files under `components/`.

---

## 3. Overhaul Roadmap

- **Phase 1 (Implemented):** Durable `ScanDraftStorage` + draft recovery dialog, pure `ScanPageProcessor`, decoupled `ScanSessionState` (callback-based messaging), reactive `DocumentStore.changes`, localized `OtiumApp` shell with dynamic LTR/RTL, synced `ARCHITECTURE.md`.
- **Phase 2 (Implemented — OSS Benchmarks):** Pure-Kotlin zero-dependency `CompactPdfWriter` (`/DCTDecode` direct JPEG-stream embedding inspired by OpenScan, UTF-16BE Arabic metadata, smart quality profiles), `com.otium.scanner.action.SCAN_TO_PDF` external intent (FairScan pattern), and Android launcher Quick Scan shortcut (`res/xml/shortcuts.xml`).
- **Phase 3 (Implemented — Modularity, i18n & CI):** Extracted `SafePdfHandle` and `PdfPageManagerSheet` from `ScannerPdfPreviewScreen`, localized preview/page-manager and all `ScanSessionState` messages in Arabic & English, added `.github/workflows/ci.yml` for automated push/PR unit tests & debug APK verification, and expanded `ScanDraftStorageTest` orphan-cleanup coverage.
- **Phase 4 (Next):** Lossless PDF merge/reorder engine (`pdfbox-android` or `qpdf`/NDK) + password protection, native/accelerated CV pipeline with golden test dataset, offline Arabic/English OCR for searchable PDFs (OSS-DocumentScanner pattern), book split & dewarping, biometric encrypted vault, and final string extraction across `CameraScannerScreen` / `LibraryScreen` / `SettingsSheet`.
