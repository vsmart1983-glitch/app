package com.spectrolizer.app

import android.net.Uri

data class Track(
    val uri: Uri,
    val title: String,
    val artist: String = "Исполнитель неизвестен",
    val album: String = ""
)
