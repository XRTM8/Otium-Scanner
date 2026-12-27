package com.otium.lab.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.ui.graphics.vector.ImageVector
import com.otium.lab.R

enum class AppDestination(val labelRes: Int, val icon: ImageVector) {
    LIBRARY(R.string.nav_library, Icons.Rounded.FolderOpen),
    SCANNER(R.string.nav_scanner, Icons.Rounded.CameraAlt)
}
