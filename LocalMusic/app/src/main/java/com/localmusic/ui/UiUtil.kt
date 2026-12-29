package com.localmusic.ui

import com.localmusic.R

object UiUtil {

    private val covers = intArrayOf(
        R.drawable.bg_cover1,
        R.drawable.bg_cover2,
        R.drawable.bg_cover3,
        R.drawable.bg_cover4,
        R.drawable.bg_cover5,
        R.drawable.bg_cover6
    )

    /** 根据歌曲 id 固定分配一个封面渐变，保证同一首歌颜色不变 */
    fun coverFor(id: Long): Int = covers[((id % covers.size) + covers.size).toInt() % covers.size]

    fun sizeText(bytes: Long): String =
        "%.1f MB".format(bytes / 1024.0 / 1024.0)
}
