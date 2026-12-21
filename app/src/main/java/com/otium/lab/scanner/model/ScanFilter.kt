package com.otium.lab.scanner.model

import com.otium.lab.R

enum class ScanFilter(val labelRes: Int, val labelAr: String, val mode: String) {
    MAGIC_COLOR(R.string.filter_magic_color, "لون سحري", "magic_color"),
    CLEAN_WHITE(R.string.filter_clean_white, "ورقة بيضاء", "clean_white"),
    BLACK_WHITE(R.string.filter_black_white, "أبيض وأسود", "bw"),
    ORIGINAL(R.string.filter_original, "الأصل", "original")
}
