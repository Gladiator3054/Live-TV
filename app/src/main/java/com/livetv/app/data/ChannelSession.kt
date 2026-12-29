package com.livetv.app.data

object ChannelSession {
    @Volatile
    var playlist: List<Channel> = emptyList()

    @Volatile
    var currentIndex: Int = 0
}
