package com.localmusic.data

/** 系统内录状态，供录音页轮询 */
object CaptureState {

    @Volatile
    var recording: Boolean = false

    @Volatile
    var startedAt: Long = 0L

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
