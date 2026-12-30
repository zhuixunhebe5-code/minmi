package com.localmusic.player

import com.localmusic.data.Song

/** 播放状态，供各界面共享 */
object PlaybackHub {

    data class State(
        val song: Song? = null,
        val playing: Boolean = false,
        val position: Int = 0,
        val duration: Int = 0,
        val mode: Int = PlayerService.MODE_SEQUENCE
    )

    interface Listener {
        fun onState(state: State)
    }

    @Volatile
    var state: State = State()
        private set

    private val listeners = mutableListOf<Listener>()

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
        listener.onState(state)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun update(transform: (State) -> State) {
        state = transform(state)
        listeners.toList().forEach { it.onState(state) }
    }

    fun reset() {
        state = State()
        listeners.toList().forEach { it.onState(state) }
    }
}
