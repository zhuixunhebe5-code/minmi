package com.localmusic.player

import android.os.Handler
import android.os.Looper
import com.localmusic.data.Song
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 播放状态的全局中转站：后台 Service 推送，前台界面订阅。
 */
object PlaybackHub {

    data class State(
        val song: Song? = null,
        val playing: Boolean = false,
        val position: Int = 0,
        val duration: Int = 0,
        val mode: Int = PlayerService.MODE_SEQUENCE
    )

    fun interface Listener {
        fun onState(state: State)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    var state: State = State()
        private set

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
        listener.onState(state)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun publish(newState: State) {
        state = newState
        main.post {
            listeners.toList().forEach { it.onState(newState) }
        }
    }

    fun clear() {
        publish(State(mode = state.mode))
    }
}
