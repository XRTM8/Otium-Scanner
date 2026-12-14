package com.otium.lab.scanner.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ScannerTopBar(
    pageCount: Int,
    isFlashOn: Boolean,
    showGrid: Boolean = false,
    showExposure: Boolean = false,
    primaryColor: Color,
    statusText: String? = null,
    onClose: () -> Unit,
    onToggleFlash: () -> Unit,
    onToggleGrid: () -> Unit = {},
    onToggleExposure: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeHudColor = Color(0xFF4ADE80)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(42.dp)
                .background(Color.Black.copy(alpha = 0.60f), CircleShape)
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "رجوع",
                tint = Color.White
            )
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.68f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(horizontal = 8.dp)
        ) {
            Text(
                text = statusText ?: if (pageCount > 0) "تم التقاط $pageCount صفحة" else "وجّه الكاميرا نحو المستند",
                color = if (statusText != null || pageCount > 0) activeHudColor else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(
                onClick = onToggleExposure,
                modifier = Modifier
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.60f), CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Exposure,
                    contentDescription = "تعديل الإضاءة",
                    tint = if (showExposure) activeHudColor else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onToggleGrid,
                modifier = Modifier
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.60f), CircleShape)
            ) {
                Icon(
                    imageVector = if (showGrid) Icons.Rounded.GridOn else Icons.Rounded.GridOff,
                    contentDescription = "شبكة المحاذاة",
                    tint = if (showGrid) activeHudColor else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onToggleFlash,
                modifier = Modifier
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.60f), CircleShape)
            ) {
                Icon(
                    imageVector = if (isFlashOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                    contentDescription = "الفلاش",
                    tint = if (isFlashOn) Color(0xFFFBBF24) else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
