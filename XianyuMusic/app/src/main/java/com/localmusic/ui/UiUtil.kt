package com.localmusic.ui

import com.localmusic.R

object UiUtil {

    /** 按歌曲 ID 稳定取一个封面底色，避免同一首歌每次颜色都变 */
    fun coverFor(id: Long): Int {
        val index = ((id.toInt() and 0x7FFFFFFF) % 5)
        return when (index) {
            0 -> R.drawable.bg_cover1
            1 -> R.drawable.bg_cover2
            2 -> R.drawable.bg_cover3
            3 -> R.drawable.bg_cover4
            else -> R.drawable.bg_cover5
        }
    }

    fun tabTint(active: Boolean): Int =
        if (active) R.color.accent else R.color.muted_deep
}
