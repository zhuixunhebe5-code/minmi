package com.localmusic.ui

import com.localmusic.R

object UiUtil {
    fun coverFor(id: Long): Int {
        return when ((id.toInt() and 0x7FFFFFFF) % 5) {
            0 -> R.drawable.bg_cover1
            1 -> R.drawable.bg_cover2
            2 -> R.drawable.bg_cover3
            3 -> R.drawable.bg_cover4
            else -> R.drawable.bg_cover5
        }
    }
}
