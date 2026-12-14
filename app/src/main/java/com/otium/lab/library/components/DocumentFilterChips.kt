package com.otium.lab.library.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.otium.lab.ui.components.ZoetPill

@Composable
fun DocumentFilterChips(
    selectedFilterIndex: Int,
    totalCount: Int,
    onSelectFilter: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabs = listOf("الكل ($totalCount)", "ممسوحة", "PDF")
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(tabs) { index, title ->
            ZoetPill(
                label = title,
                selected = selectedFilterIndex == index,
                onClick = { onSelectFilter(index) }
            )
        }
    }
}
