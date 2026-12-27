package com.otium.lab.library

import android.net.Uri

data class StoredDocument(
    val uriString: String,
    val title: String,
    val isScanned: Boolean,
    val timestamp: Long,
    val lastPage: Int = 1,
    val totalPages: Int = 0,
    val scrollOffset: Int = 0,
    val folder: String = "",
    val isPinned: Boolean = false,
    val fileSizeBytes: Long = -1L
) {
    val uri: Uri get() = Uri.parse(uriString)
}
