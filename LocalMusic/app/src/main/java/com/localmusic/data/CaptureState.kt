package com.localmusic.data

/** 系统内录（MediaProjection）状态，供界面轮询 */
object CaptureState {

    @Volatile
    var recording: Boolean = false

    @Volatile
    var startedAt: Long = 0L

    @Volatile
    var pendingName: String = ""

    @Volatile
    var savedName: String? = null

    @Volatile
    var error: String? = null

    fun reset() {
        recording = false
        savedName = null
        error = null
    }
}
